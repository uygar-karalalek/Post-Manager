package org.uygar.postit.controllers.post.connections;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.uygar.postit.Main;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.controllers.post.PostController;
import org.uygar.postit.integrations.*;

import org.uygar.postit.system.DesktopIntegration;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The "Fonti" tab of a post: the services connected to it. Every service creates
 * post-its in this post by itself; here they are added, tested, paused or removed.
 */
public class ConnectionsTab {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    private final PostController controller;
    private final VBox list = new VBox(10);
    private final Tab tab = new Tab("Fonti");
    private final Consumer<Connection> refreshOnRun = connection -> {
        if (connection.postId == postId()) refresh();
    };

    public ConnectionsTab(PostController controller) {
        this.controller = controller;
        tab.setId("connectionsTab");
        tab.setContent(build());
        Main.current().ifPresent(main -> main.addConnectionListener(refreshOnRun));
        refresh();
    }

    /** The post was deleted: stop following its services. */
    public void dispose() {
        Main.current().ifPresent(main -> main.removeConnectionListener(refreshOnRun));
    }

    public Tab getTab() {
        return tab;
    }

    private int postId() {
        return controller.loadedPost.getId();
    }

    private Node build() {
        Label title = new Label("Fonti collegate");
        title.getStyleClass().add("page-title");
        Label subtitle = new Label("Servizi che creano post-it in questo post da soli, con una notifica per ogni novità.");
        subtitle.getStyleClass().add("muted");
        subtitle.setWrapText(true);

        Button add = new Button("+ Collega un servizio");
        add.getStyleClass().add("accent");
        add.setOnAction(e -> ConnectionDialog.create(controller.getStage(), postId(), controller.dataMiner, this::refresh));
        Button runAll = new Button("Aggiorna tutte ora");
        runAll.setOnAction(e -> {
            Main.current().map(Main::getIntegrationService).ifPresent(service -> service.runPost(postId()));
            runAll.setText("Aggiornamento in corso...");
            runAll.setDisable(true);
            javafx.animation.PauseTransition reset = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(8));
            reset.setOnFinished(ev -> {
                runAll.setText("Aggiorna tutte ora");
                runAll.setDisable(false);
            });
            reset.play();
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox actions = new HBox(10, add, runAll, spacer);
        actions.setAlignment(Pos.CENTER_LEFT);

        VBox content = new VBox(14, new VBox(2, title, subtitle), actions, list);
        content.setPadding(new Insets(20, 24, 24, 24));
        content.setMaxWidth(860);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("plain-scroll");
        return scroll;
    }

    public void refresh() {
        List<Connection> connections = ConnectionStore.ofPost(controller.dataMiner, postId());
        list.getChildren().clear();
        if (connections.isEmpty()) {
            Label empty = new Label("Nessun servizio collegato.\nCon \"Collega un servizio\" puoi ricevere qui notizie, feed, pagine web o post-it inviati da altri programmi.");
            empty.getStyleClass().add("empty-state");
            empty.setWrapText(true);
            list.getChildren().add(empty);
        }
        connections.forEach(connection -> list.getChildren().add(card(connection)));
        tab.setText(connections.isEmpty() ? "Fonti" : "Fonti (" + connections.stream().filter(c -> c.enabled).count() + ")");
    }

    private Node card(Connection connection) {
        Label type = new Label(badge(connection.type));
        type.getStyleClass().addAll("source-badge", "source-" + connection.type.name().toLowerCase());
        Label name = new Label(connection.name);
        name.getStyleClass().add("source-name");
        Label status = new Label(statusOf(connection));
        status.getStyleClass().add("source-status");
        if (connection.lastStatus != null && connection.lastStatus.startsWith("Errore")) status.getStyleClass().add("error");
        if (IntegrationService.WAITING_FOR_KEY.equals(connection.lastStatus)) status.getStyleClass().add("waiting");
        status.setWrapText(true);
        VBox texts = new VBox(3, name, status);
        HBox.setHgrow(texts, Priority.ALWAYS);

        CheckBox enabled = new CheckBox("Attiva");
        enabled.setSelected(connection.enabled);
        enabled.selectedProperty().addListener((obs, oldVal, on) -> {
            connection.enabled = on;
            ConnectionStore.save(controller.dataMiner, connection);
            Main.current().map(Main::getIntegrationService).ifPresent(IntegrationService::refreshWebhook);
            refresh();
        });

        HBox header = new HBox(12, type, texts, enabled);
        header.setAlignment(Pos.CENTER_LEFT);

        Button open = new Button("Apri ↗");
        open.setTooltip(new Tooltip("Apri la fonte nel browser"));
        open.setDisable(connection.type == ConnectionType.WEBHOOK);
        open.setOnAction(e -> openInBrowser(connection));
        Button preview = new Button("Anteprima");
        preview.setTooltip(new Tooltip("Mostra cosa troverebbe adesso, senza creare post-it"));
        preview.setOnAction(e -> ConnectionDialog.showPreview(controller.getStage(), connection));
        preview.setDisable(!connection.type.isPulled());
        Button run = new Button("Aggiorna ora");
        run.setDisable(!connection.type.isPulled() || !connection.enabled);
        run.setOnAction(e -> {
            Main.current().map(Main::getIntegrationService).ifPresent(service -> service.runNow(connection.id));
            status.setText("Aggiornamento in corso...");
        });
        Button edit = new Button("Modifica");
        edit.setOnAction(e -> ConnectionDialog.edit(controller.getStage(), connection, controller.dataMiner, this::refresh));
        Button delete = new Button("Elimina");
        delete.getStyleClass().add("danger-outline");
        delete.setOnAction(e -> {
            if (Dialogs.confirmDanger(controller.getStage(), "Scollegare \"" + connection.name + "\"?",
                    "Il servizio non creerà più post-it. I post-it già creati restano nel post.", "Scollega")) {
                ConnectionStore.delete(controller.dataMiner, connection.id);
                Main.current().map(Main::getIntegrationService).ifPresent(IntegrationService::refreshWebhook);
                refresh();
            }
        });
        HBox buttons = new HBox(8, open, preview, run, edit, delete);
        buttons.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(10, header);
        if (connection.type == ConnectionType.WEBHOOK) card.getChildren().add(webhookDetails(connection));
        else card.getChildren().add(detailsOf(connection));
        card.getChildren().add(buttons);
        card.getStyleClass().addAll("card", "source-card");
        if (!connection.enabled) card.getStyleClass().add("disabled-source");
        return card;
    }

    /**
     * The page to show to a person: a feed or an API would open as raw XML/JSON, so their
     * site is opened instead; a news search opens the same search on Google News.
     */
    static String webAddressOf(Connection connection) {
        String url = connection.get("url");
        switch (connection.type) {
            case GOOGLE_NEWS:
                String language = connection.get("language", "de");
                // Only this year's news, like the app (Google News shows every year otherwise)
                String query = connection.get("query") + " after:" + LocalDate.now().getYear() + "-01-01";
                return "https://news.google.com/search?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
                        + "&hl=" + language + "&gl=CH&ceid=CH:" + language;
            case RSS:
                return siteOfFeed(url);
            case JSON:
                // Open data portals (e.g. SBB): the table of the dataset instead of the API
                Matcher dataset = Pattern.compile("^(https?://[^/]+)/api/explore/v[0-9.]+/catalog/datasets/([^/?]+)").matcher(url);
                return dataset.find() ? dataset.group(1) + "/explore/dataset/" + dataset.group(2) + "/table/" : root(url);
            default:
                return url;
        }
    }

    private static void openInBrowser(Connection connection) {
        if (connection.type != ConnectionType.RSS) {
            DesktopIntegration.openUrl(webAddressOf(connection));
            return;
        }
        // A feed says which site it belongs to: ask it, in the background (the site may be slow)
        Thread thread = new Thread(() -> {
            String guessed = webAddressOf(connection);
            String site = declaredSiteOf(connection.get("url"))
                    // A feed of a section (e.g. Region Bern) may declare only the home page of the newspaper
                    .filter(declared -> !(isHomePage(declared) && guessed.startsWith(declared.replaceAll("/+$", "") + "/")
                            && !isHomePage(guessed)))
                    .orElse(guessed);
            DesktopIntegration.openUrl(site);
        }, "open-source");
        thread.setDaemon(true);
        thread.start();
    }

    /** The <link> of an RSS channel, or the alternate link of an Atom feed. */
    static Optional<String> declaredSiteOf(String feedUrl) {
        try {
            HttpResponse<String> response = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                    .connectTimeout(Duration.ofSeconds(6)).build()
                    .send(HttpRequest.newBuilder(URI.create(feedUrl)).timeout(Duration.ofSeconds(8))
                                    .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) PostManager/1.2").GET().build(),
                            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) return Optional.empty();
            Document feed = Jsoup.parse(response.body(), feedUrl, Parser.xmlParser());
            Element rss = feed.selectFirst("channel > link");
            String site = rss != null ? rss.text().strip() : "";
            if (site.isEmpty()) {
                for (Element link : feed.select("feed > link"))
                    if (link.attr("rel").isEmpty() || link.attr("rel").equals("alternate")) site = link.attr("href").strip();
            }
            return site.matches("(?i)^https?://.+") ? Optional.of(site) : Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static boolean isHomePage(String url) {
        return url.matches("(?i)^https?://[^/?#]+/?$");
    }

    private static String siteOfFeed(String url) {
        String site = url.replaceFirst("(?i)(/feed/?|/rss\\.xml|/rss\\.html|/news_listing_rss|/shoutemfeed"
                + "|/spip\\.php\\?page=backend|/api/[0-9.]+/rss/index\\.xml|/rss/[^/]+)$", "/");
        site = site.replaceFirst("(?i)[?&]format=(feed|rss)[^#]*$", "");
        // Podcast feeds and other addresses with nothing to strip: the home page of the site
        return site.equals(url) ? root(url) : site;
    }

    private static String root(String url) {
        Matcher host = Pattern.compile("^(https?://[^/?#]+)").matcher(url == null ? "" : url);
        return host.find() ? host.group(1) + "/" : url;
    }

    private Node detailsOf(Connection connection) {
        String what;
        switch (connection.type) {
            case GOOGLE_NEWS:
                what = "Cerca «" + connection.get("query") + "» (" + connection.get("language", "de") + ")";
                break;
            default:
                what = connection.get("url") + (connection.isOn("scrapingBee", false) ? "  ·  tramite ScrapingBee" : "");
        }
        String filters = (connection.get(Connection.KEYWORDS).isBlank() ? "" : "Parole: " + abbreviate(connection.get(Connection.KEYWORDS), 70))
                + (connection.get(Connection.REQUIRED).isBlank() ? "" : "  ·  Deve citare: " + abbreviate(connection.get(Connection.REQUIRED), 40))
                + "  ·  ogni " + interval(connection.intervalMinutes);
        Label details = new Label(what + "\n" + filters);
        details.getStyleClass().add("muted");
        details.setWrapText(true);
        return details;
    }

    private Node webhookDetails(Connection connection) {
        IntegrationService service = Main.current().map(Main::getIntegrationService).orElse(null);
        String url = service == null ? "" : service.webhookUrl(connection);
        TextField urlField = new TextField(url);
        urlField.setEditable(false);
        HBox.setHgrow(urlField, Priority.ALWAYS);
        Button copy = new Button("Copia");
        copy.setOnAction(e -> copy(url));
        String example = "curl -X POST " + url + " -H 'Content-Type: application/json' "
                + "-d '{\"title\":\"Sciopero BERNMOBIL\",\"text\":\"Lunedì dalle 4 alle 8\",\"url\":\"https://...\"}'";
        Button copyExample = new Button("Copia esempio curl");
        copyExample.setOnAction(e -> copy(example));
        Label help = new Label("Invia una richiesta POST con JSON {title, text, url, id} (anche una lista) o testo semplice "
                + "(prima riga = titolo). Raggiungibile solo da questo computer.");
        help.getStyleClass().add("muted");
        help.setWrapText(true);
        return new VBox(6, new HBox(8, urlField, copy, copyExample), help);
    }

    private static void copy(String text) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private static String statusOf(Connection connection) {
        if (!connection.enabled) return "In pausa";
        if (connection.lastRun == null) return connection.type.isPulled() ? "In attesa del primo controllo..." : "In attesa di dati";
        String when = connection.lastRun.toLocalDate().equals(LocalDate.now())
                ? "oggi alle " + connection.lastRun.format(TIME) : connection.lastRun.format(DAY_TIME);
        return "Ultimo controllo " + when + " · " + (connection.lastStatus == null ? "" : connection.lastStatus);
    }

    private static String badge(ConnectionType type) {
        switch (type) {
            case GOOGLE_NEWS: return "NEWS";
            case RSS: return "RSS";
            case WEB_PAGE: return "WEB";
            case JSON: return "API";
            default: return "HOOK";
        }
    }

    static String interval(int minutes) {
        if (minutes < 60) return minutes + " min";
        if (minutes % 60 == 0) return minutes / 60 + (minutes == 60 ? " ora" : " ore");
        return minutes + " min";
    }

    private static String abbreviate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

}
