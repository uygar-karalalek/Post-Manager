package org.uygar.postit.sync;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import javafx.application.Platform;
import org.uygar.postit.system.AppPaths;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.net.*;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.*;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Sync with another PC running Post Manager on the same network.
 *
 * This PC talks to the other PC's {@link SyncServer} the way the phone does: it pairs once with the code
 * the other PC shows, then every minute it fetches what changed there and sends what changed here.
 *
 * For every document it remembers, per paired PC, the version it last saw there ("remote") and here
 * ("local"), in the table sync_peer. With those it knows which side changed. Nothing is overwritten:
 * a document changed on both PCs is kept twice (the other PC adds "... (da NOME)"), a document deleted
 * on one PC but changed on the other is kept, and a document open in an editor is left alone until it
 * is closed.
 */
public final class PcSync {

    public static final class Peer {
        public final String id;
        public String name, address, token, since = "", lastResult = "";
        /** This PC has given the other PC a way to sync with it too (so both can start a sync). */
        boolean back;

        Peer(String id) {
            this.id = id;
        }
    }

    /** One PC found on the network. */
    public static final class Found {
        public final String address, name, id;

        Found(String address, String name, String id) {
            this.address = address;
            this.name = name;
            this.id = id;
        }

        @Override
        public String toString() {
            return name + " (" + address + ")";
        }
    }

    private static final Gson GSON = new Gson();
    private static PcSync instance;

    private final SyncServer.Listener listener;
    private final Path file = AppPaths.configDir().resolve("pc-collegati.properties");
    private final Map<String, Peer> peers = new LinkedHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    private final Object syncLock = new Object();
    private ScheduledExecutorService timer;

    private PcSync(SyncServer.Listener listener) {
        this.listener = listener;
    }

    public static synchronized void start(SyncServer.Listener listener) {
        if (instance != null) return;
        PcSync sync = new PcSync(listener);
        try {
            sync.prepareDatabase();
        } catch (SQLException e) {
            System.err.println("Sincronizzazione tra PC non disponibile: " + e);
            return;
        }
        sync.load();
        sync.timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "sync-pc");
            thread.setDaemon(true);
            return thread;
        });
        sync.timer.scheduleWithFixedDelay(sync::syncAllQuietly, 10, 20, TimeUnit.SECONDS);
        instance = sync;
    }

    public static Optional<PcSync> get() {
        return Optional.ofNullable(instance);
    }

    public static synchronized void stopAll() {
        if (instance != null && instance.timer != null) instance.timer.shutdownNow();
        instance = null;
    }

    // ------------------------------------------------------------------ paired PCs

    private synchronized void load() {
        Properties p = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(reader);
        } catch (IOException ignored) {
            return; // no PC yet
        }
        for (String key : p.stringPropertyNames()) {
            int dot = key.lastIndexOf('.');
            if (!key.startsWith("pc.") || dot <= 3) continue;
            String id = key.substring(3, dot);
            Peer peer = peers.computeIfAbsent(id, Peer::new);
            String value = p.getProperty(key);
            switch (key.substring(dot + 1)) {
                case "name": peer.name = value; break;
                case "address": peer.address = value; break;
                case "token": peer.token = value; break;
                case "since": peer.since = value; break;
                case "back": peer.back = "true".equals(value); break;
                default:
            }
        }
        peers.values().removeIf(peer -> peer.token == null || peer.address == null);
    }

    private synchronized void store() throws IOException {
        Properties p = new Properties();
        for (Peer peer : peers.values()) {
            p.setProperty("pc." + peer.id + ".name", peer.name == null ? "PC" : peer.name);
            p.setProperty("pc." + peer.id + ".address", peer.address);
            p.setProperty("pc." + peer.id + ".token", peer.token);
            p.setProperty("pc." + peer.id + ".since", peer.since == null ? "" : peer.since);
            p.setProperty("pc." + peer.id + ".back", Boolean.toString(peer.back));
        }
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
            p.store(writer, "Altri PC collegati a Post Manager");
        }
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    public synchronized List<Peer> peers() {
        return new ArrayList<>(peers.values());
    }

    public void forget(Peer peer) throws IOException, SQLException {
        synchronized (syncLock) {
            synchronized (this) {
                peers.remove(peer.id);
                store();
            }
            try (Connection c = connect(); PreparedStatement p = c.prepareStatement("DELETE FROM sync_peer WHERE peer = ?")) {
                p.setString(1, peer.id);
                p.executeUpdate();
            }
        }
    }

    /** Pairs with the PC at this address, using the code it shows in "File › Collega il telefono...". */
    public Peer pair(String address, String code) throws IOException, InterruptedException {
        address = address.strip();
        JsonObject hello = get(address, "/api/hello", null, 5);
        String id = SyncServer.string(hello, "id");
        if (!"post-manager".equals(SyncServer.string(hello, "app")))
            throw new IOException("A quell'indirizzo non c'è Post Manager");
        if (id == null)
            throw new IOException("Sull'altro PC c'è una versione vecchia di Post Manager: aggiornala prima");
        if (id.equals(SyncServer.instanceId())) throw new IOException("Questo è questo stesso PC");
        JsonObject body = new JsonObject();
        body.addProperty("code", code.replaceAll("\\s", ""));
        body.addProperty("device", SyncServer.hostName() + " (PC)");
        JsonObject answer = post(address, "/api/pair", null, body, 10);
        Peer peer;
        synchronized (this) {
            peer = peers.computeIfAbsent(id, Peer::new);
            peer.name = SyncServer.string(answer, "name");
            peer.address = address;
            peer.token = SyncServer.string(answer, "token");
            peer.since = "";
            store();
        }
        new Thread(this::syncAllQuietly, "sync-pc-primo").start();
        return peer;
    }

    /**
     * The other PC paired with this one and gave it a token for its own sync server ({@code /api/back}):
     * from now on this PC syncs with it too, so a sync can start from either PC.
     */
    public void addFromBack(String id, String name, String address, String token) throws IOException {
        if (id == null || token == null || address == null || id.equals(SyncServer.instanceId())) return;
        synchronized (this) {
            Peer peer = peers.computeIfAbsent(id, Peer::new);
            peer.name = name == null || name.isBlank() ? "PC" : name;
            peer.address = address;
            peer.token = token;
            peer.back = true; // it already syncs with us: nothing to send back
            store();
        }
        if (timer != null) timer.execute(this::syncAllQuietly);
    }

    /** Gives the other PC a token for this PC's server, once, so it can start syncs too. */
    private void offerBack(Peer peer) {
        if (peer.back) return;
        Optional<SyncServer> server = SyncServer.get();
        if (server.isEmpty()) return;
        try {
            JsonObject body = new JsonObject();
            body.addProperty("id", SyncServer.instanceId());
            body.addProperty("name", SyncServer.hostName());
            body.addProperty("port", SyncServer.PORT);
            body.addProperty("token", server.get().issueToken(peer.name + " (PC)"));
            post(peer.address, "/api/back", peer.token, body, 10);
            synchronized (this) {
                peer.back = true;
                store();
            }
        } catch (Exception e) {
            if (e.getMessage() != null && e.getMessage().contains("?")) // older version without /api/back
                synchronized (this) {
                    peer.back = true;
                }
        }
    }

    /** "Sincronizza" buttons: syncs now off the JavaFX thread, then tells how it went (on the JavaFX thread). */
    public static void syncNow(java.util.function.BiConsumer<Boolean, String> done) {
        Optional<PcSync> sync = get();
        if (sync.isEmpty() || sync.get().peers().isEmpty()) {
            done.accept(false, "Questo PC non è collegato a un altro PC: scegli File › Collega un altro PC...");
            return;
        }
        Thread thread = new Thread(() -> {
            List<String> lines = sync.get().syncAll();
            boolean ok = lines.stream().noneMatch(l -> l.contains("non raggiungibile"));
            Platform.runLater(() -> done.accept(ok, String.join("\n", lines)));
        }, "sync-pc-ora");
        thread.setDaemon(true);
        thread.start();
    }

    // ------------------------------------------------------------------ discovery

    /** PCs with Post Manager on this network (about 2 seconds). */
    public static List<Found> discover() {
        Map<String, Found> found = new LinkedHashMap<>();
        Set<String> mine = new HashSet<>(SyncServer.addresses());
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.setSoTimeout(300);
            byte[] question = "POSTMANAGER?".getBytes(StandardCharsets.UTF_8);
            Set<InetAddress> targets = new LinkedHashSet<>();
            targets.add(InetAddress.getByName("255.255.255.255"));
            for (NetworkInterface net : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!net.isUp() || net.isLoopback() || net.getName().startsWith("docker") || net.getName().startsWith("br-")
                        || net.getName().startsWith("veth")) continue;
                for (InterfaceAddress a : net.getInterfaceAddresses())
                    if (a.getBroadcast() != null) targets.add(a.getBroadcast());
            }
            long until = System.currentTimeMillis() + 2000;
            int round = 0;
            byte[] buffer = new byte[512];
            while (System.currentTimeMillis() < until) {
                if (round++ % 3 == 0)
                    for (InetAddress target : targets)
                        try {
                            socket.send(new DatagramPacket(question, question.length, target, SyncServer.DISCOVERY_PORT));
                        } catch (IOException ignored) {
                            // that network does not allow it
                        }
                try {
                    DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
                    socket.receive(reply);
                    String text = new String(reply.getData(), 0, reply.getLength(), StandardCharsets.UTF_8);
                    String address = reply.getAddress().getHostAddress();
                    if (!text.startsWith("POSTMANAGER ") || mine.contains(address) || found.containsKey(address)) continue;
                    String[] parts = text.split(" ", 3);
                    found.put(address, new Found(address, parts.length > 2 ? parts[2] : address, null));
                } catch (SocketTimeoutException ignored) {
                    // keep asking
                }
            }
        } catch (IOException ignored) {
            // no network
        }
        return new ArrayList<>(found.values());
    }

    // ------------------------------------------------------------------ sync

    public void syncAllQuietly() {
        try {
            syncAll();
        } catch (RuntimeException e) {
            System.err.println("Sync PC: " + e);
        }
    }

    /** Syncs with every paired PC; returns a line per PC. */
    public List<String> syncAll() {
        List<String> lines = new ArrayList<>();
        for (Peer peer : peers()) {
            String line;
            try {
                line = sync(peer);
            } catch (Exception e) {
                line = "non raggiungibile (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")";
            }
            String stamp = LocalDateTime.now().withNano(0).toString().replace('T', ' ');
            synchronized (this) {
                peer.lastResult = stamp + " · " + line;
            }
            lines.add((peer.name == null ? "PC" : peer.name) + ": " + line);
        }
        return lines;
    }

    private String sync(Peer peer) throws Exception {
        synchronized (syncLock) {
            JsonObject remote;
            try {
                remote = get(peer.address, "/api/changes?since=" + URLEncoder.encode(peer.since, StandardCharsets.UTF_8), peer.token, 120);
            } catch (IOException e) {
                if (e.getMessage() != null && e.getMessage().startsWith("401")) throw e;
                if (!relocate(peer)) throw e; // its address changed? look for it on the network
                remote = get(peer.address, "/api/changes?since=" + URLEncoder.encode(peer.since, StandardCharsets.UTF_8), peer.token, 120);
            }
            offerBack(peer);
            Map<Integer, String> remotePosts = new HashMap<>();
            for (JsonElement e : SyncServer.array(remote, "posts")) {
                JsonObject p = e.getAsJsonObject();
                remotePosts.put(p.get("id").getAsInt(), SyncServer.string(p, "name"));
            }

            int received = 0, sentCount = 0, copies = 0;
            boolean skipped = false;
            Map<String, String> sent = new HashMap<>(); // key -> local "modified" it had when sent
            JsonArray pushItems = new JsonArray(), pushDeleted = new JsonArray();
            Set<String> open;

            try (Connection c = connect()) {
                c.setAutoCommit(false);
                Map<String, String[]> state = state(c, peer.id);
                Map<String, JsonObject> local = allLocal(c);

                // documents open in an editor here are left alone this time
                Set<String> candidates = new HashSet<>();
                for (JsonElement e : SyncServer.array(remote, "items")) candidates.add(SyncServer.string(e.getAsJsonObject(), "creationDate"));
                for (JsonElement e : SyncServer.array(remote, "deleted")) candidates.add(e.getAsString());
                candidates.addAll(local.keySet());
                open = openHere(candidates);

                try {
                    // 1. what changed on the other PC
                    for (JsonElement e : SyncServer.array(remote, "items")) {
                        JsonObject r = e.getAsJsonObject();
                        String key = SyncServer.string(r, "creationDate");
                        if (key == null) continue;
                        String[] s = state.get(key);
                        String rMod = SyncServer.string(r, "modified");
                        if (s != null && Objects.equals(s[0], rMod)) continue; // already known
                        if (open.contains(key)) {
                            skipped = true;
                            continue;
                        }
                        JsonObject l = local.get(key);
                        if (l == null) {
                            // new there (or deleted here but changed there since: kept)
                            SyncServer.insert(c, r, key, localPost(c, r, remotePosts));
                            received++;
                        } else {
                            boolean dirtyHere = s == null || !Objects.equals(s[1], SyncServer.string(l, "modified"));
                            if (SyncServer.sameContent(l, withLocalPost(c, r, remotePosts))) {
                                remember(c, peer.id, key, rMod, SyncServer.string(l, "modified"), state);
                                continue;
                            }
                            if (dirtyHere) continue; // changed on both PCs: the other PC keeps both, see push
                            SyncServer.update(c, r, key, localPost(c, r, remotePosts));
                            received++;
                        }
                        JsonObject now = SyncServer.find(c, key);
                        remember(c, peer.id, key, rMod, SyncServer.string(now, "modified"), state);
                        local.put(key, now);
                    }
                    // 2. what was deleted on the other PC
                    for (JsonElement e : SyncServer.array(remote, "deleted")) {
                        String key = e.getAsString();
                        JsonObject l = local.get(key);
                        String[] s = state.get(key);
                        if (l == null) {
                            forget(c, peer.id, key, state);
                            continue;
                        }
                        if (open.contains(key)) {
                            skipped = true;
                            continue;
                        }
                        if (s != null && Objects.equals(s[1], SyncServer.string(l, "modified"))) {
                            try (PreparedStatement p = c.prepareStatement("DELETE FROM postit WHERE creationDate = ?")) {
                                p.setString(1, key);
                                p.executeUpdate();
                            }
                            local.remove(key);
                            forget(c, peer.id, key, state);
                            received++;
                        }
                        // changed here since (or never synced): kept, and sent back below
                    }
                    c.commit();
                } catch (SQLException | RuntimeException e) {
                    c.rollback();
                    throw e;
                }

                // 3. what changed here
                for (Map.Entry<String, JsonObject> entry : local.entrySet()) {
                    String key = entry.getKey();
                    JsonObject l = entry.getValue();
                    String[] s = state.get(key);
                    String lMod = SyncServer.string(l, "modified");
                    if (s != null && Objects.equals(s[1], lMod)) continue;
                    // sent even if open here: what is sent is what was saved; only receiving into an open document waits
                    JsonObject item = l.deepCopy();
                    item.remove("modified");
                    item.addProperty("base", s == null ? null : s[0]);
                    item.addProperty("postName", SyncServer.postName(c, l.get("postId").getAsInt()));
                    pushItems.add(item);
                    sent.put(key, lMod);
                }
                for (Map.Entry<String, String[]> entry : new ArrayList<>(state.entrySet())) {
                    String key = entry.getKey();
                    if (local.containsKey(key) || open.contains(key)) continue;
                    JsonObject d = new JsonObject();
                    d.addProperty("creationDate", key);
                    d.addProperty("base", entry.getValue()[0]);
                    pushDeleted.add(d);
                    sent.put(key, null);
                }
            }

            if (pushItems.size() + pushDeleted.size() > 0) {
                JsonObject body = new JsonObject();
                body.addProperty("from", SyncServer.hostName());
                body.add("items", pushItems);
                body.add("deleted", pushDeleted);
                JsonObject answer = post(peer.address, "/api/push", peer.token, body, 120);
                sentCount = pushItems.size() + pushDeleted.size();
                copies = answer.has("copies") ? answer.get("copies").getAsInt() : 0;

                // 4. what each sent document is now on the other PC
                try (Connection c = connect()) {
                    c.setAutoCommit(false);
                    try {
                        Map<String, String[]> state = state(c, peer.id);
                        for (JsonElement e : SyncServer.array(answer, "results")) {
                            JsonObject result = e.getAsJsonObject();
                            String key = SyncServer.string(result, "creationDate");
                            String status = SyncServer.string(result, "status");
                            JsonObject item = result.has("item") && result.get("item").isJsonObject() ? result.getAsJsonObject("item") : null;
                            if (key == null) continue;
                            if ("eliminato".equals(status)) {
                                forget(c, peer.id, key, state);
                                continue;
                            }
                            if (item == null) continue;
                            JsonObject l = SyncServer.find(c, key);
                            if (sent.containsKey(key) && l != null && !Objects.equals(sent.get(key), SyncServer.string(l, "modified")))
                                continue; // edited here again meanwhile: sorted out next time, nothing overwritten
                            boolean differs = l != null && !SyncServer.sameContent(l, withLocalPost(c, item, remotePosts));
                            if (differs && open.contains(key)) {
                                skipped = true; // open here: its new version comes in once it is closed
                                continue;
                            }
                            if (l == null) {
                                SyncServer.insert(c, item, key, localPost(c, item, remotePosts));
                                received++;
                            } else if (differs) {
                                // the other PC kept its version; ours came back as a copy with another key
                                SyncServer.update(c, item, key, localPost(c, item, remotePosts));
                                received++;
                            }
                            remember(c, peer.id, key, SyncServer.string(item, "modified"),
                                    SyncServer.string(SyncServer.find(c, key), "modified"), state);
                        }
                        c.commit();
                    } catch (SQLException | RuntimeException e) {
                        c.rollback();
                        throw e;
                    }
                }
            }

            if (!skipped) {
                synchronized (this) {
                    peer.since = SyncServer.string(remote, "now");
                    store();
                }
            }
            if (received > 0 && listener != null) Platform.runLater(listener::onChangedByPhone);
            if (received + sentCount == 0) return "tutto uguale" + (skipped ? " (documenti aperti: dopo)" : "");
            return "ricevuti " + received + ", inviati " + sentCount + (copies > 0 ? ", " + copies + " copie per modifiche su entrambi" : "")
                    + (skipped ? " (documenti aperti: dopo)" : "");
        }
    }

    /** The other PC is not at its address any more: find it again by its id. */
    private boolean relocate(Peer peer) {
        for (Found f : discover()) {
            try {
                JsonObject hello = get(f.address, "/api/hello", null, 3);
                if (peer.id.equals(SyncServer.string(hello, "id"))) {
                    synchronized (this) {
                        peer.address = f.address;
                        store();
                    }
                    return true;
                }
            } catch (Exception ignored) {
                // not that one
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ database

    private Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + AppPaths.databaseFile().toAbsolutePath());
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 10000");
        }
        return connection;
    }

    private void prepareDatabase() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS sync_peer (peer VARCHAR NOT NULL, creationDate VARCHAR NOT NULL, "
                    + "remote VARCHAR, local VARCHAR, PRIMARY KEY (peer, creationDate))");
        }
    }

    private static Map<String, String[]> state(Connection c, String peer) throws SQLException {
        Map<String, String[]> state = new HashMap<>();
        try (PreparedStatement p = c.prepareStatement("SELECT creationDate, remote, local FROM sync_peer WHERE peer = ?")) {
            p.setString(1, peer);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) state.put(r.getString(1), new String[]{r.getString(2), r.getString(3)});
            }
        }
        return state;
    }

    private static void remember(Connection c, String peer, String key, String remote, String local,
                                 Map<String, String[]> state) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("INSERT OR REPLACE INTO sync_peer (peer, creationDate, remote, local) VALUES (?, ?, ?, ?)")) {
            p.setString(1, peer);
            p.setString(2, key);
            p.setString(3, remote);
            p.setString(4, local);
            p.executeUpdate();
        }
        state.put(key, new String[]{remote, local});
    }

    private static void forget(Connection c, String peer, String key, Map<String, String[]> state) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("DELETE FROM sync_peer WHERE peer = ? AND creationDate = ?")) {
            p.setString(1, peer);
            p.setString(2, key);
            p.executeUpdate();
        }
        state.remove(key);
    }

    private static Map<String, JsonObject> allLocal(Connection c) throws SQLException {
        Map<String, JsonObject> local = new HashMap<>();
        try (Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT " + String.join(", ", SyncServer.FIELDS) + " FROM postit")) {
            while (r.next()) {
                JsonObject row = SyncServer.row(r);
                local.put(SyncServer.string(row, "creationDate"), row);
            }
        }
        return local;
    }

    /** The post here with the same name as the document's post on the other PC (created if missing). */
    private static int localPost(Connection c, JsonObject item, Map<Integer, String> remotePosts) throws SQLException {
        String name = SyncServer.string(item, "postName");
        if (name == null) {
            try {
                name = remotePosts.get(item.get("postId").getAsInt());
            } catch (RuntimeException ignored) {
                name = null;
            }
        }
        return name == null || name.isBlank() ? SyncServer.firstPost(c) : SyncServer.postByName(c, name.strip());
    }

    private static JsonObject withLocalPost(Connection c, JsonObject item, Map<Integer, String> remotePosts) throws SQLException {
        JsonObject copy = item.deepCopy();
        copy.addProperty("postId", localPost(c, item, remotePosts));
        return copy;
    }

    private Set<String> openHere(Set<String> keys) throws InterruptedException {
        Set<String> open = Collections.synchronizedSet(new HashSet<>());
        if (keys.isEmpty() || listener == null) return open;
        if (Platform.isFxApplicationThread()) {
            for (String key : keys) if (listener.isOpenInEditor(key)) open.add(key);
            return open;
        }
        CountDownLatch done = new CountDownLatch(1);
        try {
            Platform.runLater(() -> {
                try {
                    for (String key : keys) if (listener.isOpenInEditor(key)) open.add(key);
                } finally {
                    done.countDown();
                }
            });
        } catch (IllegalStateException toolkitNotRunning) {
            return open;
        }
        if (!done.await(10, TimeUnit.SECONDS)) open.addAll(keys); // the window does not answer: touch nothing
        return open;
    }

    // ------------------------------------------------------------------ HTTP

    private static URI uri(String address, String path) {
        String host = address.matches(".*:\\d+$") ? address : address + ":" + SyncServer.PORT;
        return URI.create("http://" + host + path);
    }

    private JsonObject get(String address, String path, String token, int seconds) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(address, path)).timeout(Duration.ofSeconds(seconds)).GET();
        if (token != null) b.header("Authorization", "Bearer " + token);
        return send(b.build());
    }

    private JsonObject post(String address, String path, String token, JsonObject body, int seconds) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(address, path)).timeout(Duration.ofSeconds(seconds))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body), StandardCharsets.UTF_8));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return send(b.build());
    }

    private JsonObject send(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        JsonObject body;
        try {
            JsonElement parsed = JsonParser.parseString(response.body());
            body = parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
        } catch (RuntimeException e) {
            body = new JsonObject();
        }
        if (response.statusCode() == 401) throw new IOException("401: l'altro PC non riconosce più questo PC, collegalo di nuovo");
        if (response.statusCode() != 200) {
            String error = SyncServer.string(body, "error");
            throw new IOException(error == null ? "errore " + response.statusCode() : error);
        }
        return body;
    }
}
