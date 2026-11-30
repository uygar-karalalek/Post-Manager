package org.uygar.postit.integrations;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.integrations.ai.*;
import org.uygar.postit.integrations.sources.JsonSource;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.system.notification.Notification;
import org.uygar.postit.system.notification.NotificationCenter;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Runs the connected services in the background: every minute the due ones are
 * asked for news; the webhook receives post-its pushed by other programs. Everything
 * goes through the same {@link Pipeline} on a single thread, with its own database
 * connection, so it never blocks the interface.
 */
public class IntegrationService {

    public interface Listener {
        /** Called on a background thread: post-its created in a post. */
        void onPostItsCreated(int postId, List<PostIt> postIts);

        /** Called on a background thread: a connection ran (status, counters changed). */
        void onConnectionChanged(Connection connection);

        void onOpenPost(int postId);
    }

    public static final int DEFAULT_WEBHOOK_PORT = 8765;
    private static final int NOTIFY_ONE_BY_ONE_UP_TO = 4;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final Listener listener;
    private final IntegrationContext context;
    private final IntSupplier webhookPort;
    private ScheduledExecutorService executor;
    private DataMiner miner;
    private Pipeline pipeline;
    private HttpServer webhookServer;
    private int webhookServerPort = -1;

    // Settings keys of the AI
    public static final String AI_ENGINE = "ai_engine";          // local | claude | off
    public static final String OLLAMA_URL = "ollama_url";
    public static final String OLLAMA_MODEL = "ollama_model";

    private final java.util.function.Function<String, String> settings;
    private final OllamaClient ollama;
    private final LocalJudge localJudge;
    private final StrikeJudge claudeJudge;
    private StrikeEventStore events;

    /**
     * @param settings reads a setting of the application (keys, engine, port...)
     */
    public IntegrationService(Listener listener, java.util.function.Function<String, String> settings,
                              String scrapingBeeKeySetting, String claudeKeySetting, String webhookPortSetting) {
        this.listener = listener;
        this.settings = settings;
        this.context = new IntegrationContext(() -> settings.apply(scrapingBeeKeySetting));
        this.webhookPort = () -> {
            try {
                return Integer.parseInt(settings.apply(webhookPortSetting).strip());
            } catch (Exception e) {
                return DEFAULT_WEBHOOK_PORT;
            }
        };
        this.ollama = new OllamaClient(() -> settings.apply(OLLAMA_URL), () -> settings.apply(OLLAMA_MODEL));
        this.localJudge = new LocalJudge(ollama);
        this.claudeJudge = new StrikeJudge(() -> settings.apply(claudeKeySetting));
    }

    /** The judge chosen in the settings (the local model unless told otherwise). */
    public Judge judge() {
        String engine = settings.apply(AI_ENGINE);
        if ("off".equals(engine)) return null;
        return "claude".equals(engine) ? claudeJudge : localJudge;
    }

    public OllamaClient getOllama() {
        return ollama;
    }

    public synchronized void start() {
        if (executor != null) return;
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "integrations");
            thread.setDaemon(true);
            return thread;
        });
        executor.execute(() -> {
            miner = new DataMiner();
            // Sources and known strikes added by newer versions reach the existing post
            Presets.upgradeIfPresent(miner);
            events = new StrikeEventStore(miner, ollama);
            pipeline = new Pipeline(miner, this::judge, events);
        });
        executor.scheduleWithFixedDelay(this::runDueConnections, 20, 60, TimeUnit.SECONDS);
        executor.execute(this::refreshWebhookServer);
    }

    public synchronized void stop() {
        if (webhookServer != null) webhookServer.stop(0);
        webhookServer = null;
        if (executor != null) executor.shutdownNow();
        executor = null;
    }

    // ---------------------------------------------------------------- pulled services

    private void runDueConnections() {
        try {
            LocalDateTime now = LocalDateTime.now();
            for (Connection connection : ConnectionStore.all(miner))
                if (connection.isDue(now)) runConnection(connection);
            refreshWebhookServer();
        } catch (Exception e) {
            System.err.println("Servizi collegati: " + e.getMessage());
        }
    }

    /** Runs a connection right away (e.g. "Aggiorna ora"). */
    public Future<?> runNow(int connectionId) {
        return executor.submit(() -> {
            Connection connection = ConnectionStore.byId(miner, connectionId);
            if (connection != null && connection.type.isPulled()) runConnection(connection);
        });
    }

    /** Runs every connection of a post right away. */
    public void runPost(int postId) {
        executor.submit(() -> ConnectionStore.ofPost(miner, postId).stream()
                .filter(connection -> connection.enabled && connection.type.isPulled())
                .forEach(this::runConnection));
    }

    /** What the connection would import now, without importing it. */
    public Future<Pipeline.Result> preview(Connection connection) {
        return executor.submit(() -> pipeline.preview(connection, context));
    }

    public void refreshWebhook() {
        if (executor != null) executor.execute(this::refreshWebhookServer);
    }

    public static final String WAITING_FOR_KEY = "In attesa della chiave ScrapingBee (File › Impostazioni › Servizi)";

    /** The ScrapingBee key has just been saved: run the sources that were waiting for it. */
    public void onScrapingBeeKeyChanged() {
        if (executor == null) return;
        executor.submit(() -> ConnectionStore.all(miner).stream()
                .filter(connection -> connection.enabled && WAITING_FOR_KEY.equals(connection.lastStatus))
                .forEach(this::runConnection));
    }

    private void runConnection(Connection connection) {
        boolean firstRun = connection.lastRun == null || WAITING_FOR_KEY.equals(connection.lastStatus);
        if (connection.isOn("scrapingBee", false) && !context.hasScrapingBeeKey()) {
            connection.lastStatus = WAITING_FOR_KEY;
            connection.lastRun = LocalDateTime.now();
            ConnectionStore.saveRun(miner, connection);
            listener.onConnectionChanged(connection);
            return;
        }
        try {
            Pipeline.Result result = pipeline.run(connection, context);
            connection.lastNew = result.created.size();
            connection.lastStatus = "OK · " + result.fetched + " trovati, " + result.created.size() + " nuovi"
                    + (result.rejectedByAi > 0 ? ", " + result.rejectedByAi + " non erano scioperi" : "")
                    + (result.past > 0 ? ", " + result.past + " già passati" : "")
                    + (result.merged > 0 ? ", " + result.merged + " già noti" : "")
                    + (result.judgeError != null ? " · IA non raggiungibile: " + result.judgeError : "");
            deliver(connection, result.created, firstRun);
        } catch (Exception e) {
            connection.lastNew = 0;
            connection.lastStatus = "Errore: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        connection.lastRun = LocalDateTime.now();
        ConnectionStore.saveRun(miner, connection);
        listener.onConnectionChanged(connection);
    }

    private void deliver(Connection connection, List<PostIt> created, boolean firstRun) {
        if (created.isEmpty()) return;
        listener.onPostItsCreated(connection.postId, created);
        if (!connection.isOn(Connection.NOTIFY, true)) return;

        if (firstRun || created.size() > NOTIFY_ONE_BY_ONE_UP_TO) {
            // One summary instead of a burst of notifications
            NotificationCenter.show(new Notification(connection.name + ": " + created.size() + " nuovi post-it",
                    created.stream().limit(5).map(p -> "• " + p.getTitolo()).reduce((a, b) -> a + "\n" + b).orElse("")
                            + (created.size() > 5 ? "\n…" : ""))
                    .onClick(() -> listener.onOpenPost(connection.postId)));
            return;
        }
        for (PostIt postIt : created) {
            String firstLine = postIt.getTesto().split("\n")[0];
            NotificationCenter.show(new Notification("🔔 " + postIt.getTitolo(),
                    connection.name + " · " + LocalDateTime.now().format(TIME)
                            + (firstLine.isBlank() || firstLine.startsWith("Fonte:") ? "" : "\n" + firstLine))
                    .urgent(postIt.getPriority() >= 8)
                    .onClick(() -> listener.onOpenPost(connection.postId)));
        }
    }

    // ---------------------------------------------------------------- webhook

    public String webhookUrl(Connection connection) {
        return "http://127.0.0.1:" + webhookPort.getAsInt() + "/hook/" + connection.get("token");
    }

    public boolean isWebhookRunning() {
        return webhookServer != null;
    }

    // Started only while at least one webhook is enabled; restarted if the port changes
    private synchronized void refreshWebhookServer() {
        boolean needed = ConnectionStore.all(miner).stream()
                .anyMatch(connection -> connection.enabled && connection.type == ConnectionType.WEBHOOK);
        int port = webhookPort.getAsInt();
        if (webhookServer != null && (!needed || port != webhookServerPort)) {
            webhookServer.stop(0);
            webhookServer = null;
        }
        if (!needed || webhookServer != null) return;
        try {
            // Only this computer can reach it: other programs on the same machine (scripts, n8n...)
            webhookServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
            webhookServer.createContext("/hook/", this::handleWebhook);
            webhookServer.setExecutor(Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "webhook");
                thread.setDaemon(true);
                return thread;
            }));
            webhookServer.start();
            webhookServerPort = port;
            System.out.println("Webhook in ascolto su http://127.0.0.1:" + port + "/hook/");
        } catch (IOException e) {
            webhookServer = null;
            System.err.println("Impossibile avviare il webhook sulla porta " + port + ": " + e.getMessage());
        }
    }

    private void handleWebhook(HttpExchange exchange) throws IOException {
        try {
            String token = exchange.getRequestURI().getPath().substring("/hook/".length()).replace("/", "");
            Connection connection;
            try {
                connection = executor.submit(() -> ConnectionStore.all(miner).stream()
                        .filter(c -> c.type == ConnectionType.WEBHOOK && c.enabled && token.equals(c.get("token")))
                        .findFirst().orElse(null)).get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                connection = null;
            }
            if (connection == null) {
                respond(exchange, 404, "{\"error\":\"webhook sconosciuto o disattivato\"}");
                return;
            }
            if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                respond(exchange, 200, "{\"ok\":true,\"post\":" + connection.postId + ",\"uso\":"
                        + "\"POST JSON {title, text, url, id} (o una lista) oppure testo semplice: prima riga = titolo\"}");
                return;
            }
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                respond(exchange, 405, "{\"error\":\"usa POST\"}");
                return;
            }
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            List<SourceItem> items = parseWebhookBody(body, connection.name);
            Connection target = connection;
            Pipeline.Result result = executor.submit(() -> {
                Pipeline.Result imported = pipeline.importItems(target, items, false);
                target.lastRun = LocalDateTime.now();
                target.lastNew = imported.created.size();
                target.lastStatus = "Ricevuti " + items.size() + ", " + imported.created.size() + " nuovi";
                ConnectionStore.saveRun(miner, target);
                deliver(target, imported.created, false);
                listener.onConnectionChanged(target);
                return imported;
            }).get(30, TimeUnit.SECONDS);
            respond(exchange, 201, "{\"created\":" + result.created.size() + ",\"duplicates\":" + result.duplicates
                    + ",\"filtered\":" + result.filteredOut + "}");
        } catch (Exception e) {
            respond(exchange, 400, "{\"error\":\"" + String.valueOf(e.getMessage()).replace("\"", "'") + "\"}");
        }
    }

    static List<SourceItem> parseWebhookBody(String body, String sourceName) {
        String trimmed = body.strip();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            JsonElement json = JsonParser.parseString(trimmed);
            return JsonSource.parse(json, null, sourceName);
        }
        // Plain text: the first line is the title, the rest the text
        List<SourceItem> items = new ArrayList<>();
        if (trimmed.isEmpty()) return items;
        String[] lines = trimmed.split("\\R", 2);
        items.add(new SourceItem(null, lines[0], lines.length > 1 ? lines[1] : "", null, LocalDateTime.now(), sourceName));
        return items;
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

}
