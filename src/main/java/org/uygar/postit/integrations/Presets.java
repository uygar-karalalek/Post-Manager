package org.uygar.postit.integrations;

import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.data.query_utils.QueryUtils;
import org.uygar.postit.integrations.ai.StrikeEventStore;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.attachments.ContentStore;
import org.uygar.postit.post.attachments.WebLink;
import org.uygar.postit.post.properties.Colore;
import org.uygar.postit.post.properties.Reminder;
import org.uygar.postit.post.properties.Sort;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Ready made sets of connections. "Scioperi a Berna" watches every source found
 * for strikes in Bern: news searches in four languages, the local newspapers and the
 * press releases of the unions. Every new strike becomes a post-it with a notification.
 */
public final class Presets {

    public static final String BERN_STRIKES = "Scioperi a Berna";

    // Words that make an item a strike (lower case, also inside words: "Klimastreik", "Warnstreik")
    private static final String STRIKE_WORDS = "streik, grève, greve, débrayage, sciopero, scioperi, strike, "
            + "arbeitsniederlegung, arbeitskampf, arbeitsstopp, protestpause";
    // Only strikes in Bern and Biel/Bienne (and nationwide ones, which include them)
    private static final String BERN_WORDS = "bern, bernmobil, bls, biel, bienne";
    private static final String TRANSPORT_WORDS = "bernmobil, bls, sbb, cff, ffs, öv, tram, bus, bahn, zug, "
            + "generalstreik, warnstreik, grève générale";
    // "en berne" is French for "at half-mast", "New Bern" a town in the United States
    // "Bielefeld" is a German city: its strikes are not in Biel
    private static final String NOISE = "new bern, en berne, asteroid, lightning strike, strike price, bowling, bielefeld, bielsko";
    // National left media: the item must concern Bern, or be a nationwide strike (which includes Bern)
    private static final String LEFT_REQUIRED = BERN_WORDS + ", schweizweit, landesweit, ganze schweiz, generalstreik, "
            + "grève générale, grève féministe, frauenstreik, feministischer streik, klimastreik, grève du climat";
    private static final String DEMO_WORDS = "kundgebung, demo, demonstration, protest, manifestation, manifestazione, corteo";

    private Presets() {
    }

    /** @return the post of the preset (created if it did not exist yet) */
    public static Post createBernStrikes(DataMiner miner) {
        Post post = findPost(miner, BERN_STRIKES).orElseGet(() -> {
            QueryUtils.tryCreateNewPostOnDB(miner, new Post(null, BERN_STRIKES, LocalDateTime.now(), Sort.DATE_AND_UNDONE));
            return findPost(miner, BERN_STRIKES).orElseThrow();
        });
        seedKnownStrikes(miner, post);
        // Idempotent: on an existing post only the sources added in newer versions are created

        // News searches (Google News, 4 languages)
        news(miner, post, "Notizie: scioperi a Berna (DE)", "de",
                "(Streik OR Warnstreik OR Bahnstreik OR Generalstreik OR Arbeitsniederlegung OR Arbeitskampf) Bern", BERN_WORDS);
        news(miner, post, "Notizie: sciopero per il clima e delle donne (DE)", "de",
                "(Klimastreik OR Frauenstreik OR \"feministischer Streik\") Bern", BERN_WORDS);
        news(miner, post, "Notizie: trasporti Bernmobil, BLS, SBB (DE)", "de",
                "Streik (Bernmobil OR BLS OR SBB)", BERN_WORDS + ", sbb, schweiz, cff");
        news(miner, post, "Notizie: grèves à Berne (FR)", "fr", "(grève OR débrayage) (Berne OR Bern)", BERN_WORDS);
        news(miner, post, "Notizie: scioperi a Berna (IT)", "it", "(sciopero OR scioperi) Berna", BERN_WORDS);
        news(miner, post, "Notizie: strikes in Bern (EN)", "en", "strike Bern Switzerland", BERN_WORDS);

        // Local newspapers
        feed(miner, post, "Berner Zeitung", "https://www.bernerzeitung.ch/rss.html", BERN_WORDS);
        feed(miner, post, "Berner Zeitung · Regione Berna", "https://www.bernerzeitung.ch/region/bern/rss.html", "");
        feed(miner, post, "Der Bund", "https://www.derbund.ch/rss.html", BERN_WORDS);
        feed(miner, post, "watson.ch", "https://www.watson.ch/api/1.0/rss/index.xml", BERN_WORDS);

        // Unions: national strikes also concern Bern, so no place is required
        page(miner, post, "SEV · sindacato dei trasporti", "https://sev-online.ch/de/medien/medienmitteilung/", false, false);
        page(miner, post, "USS/SGB · comunicati", "https://www.sgb.ch/publikationen/medienmitteilungen", false, false);
        feed(miner, post, "work · giornale di Unia", "https://www.workzeitung.ch/feed/", "");
        page(miner, post, "VPOD Berna · servizio pubblico", "https://bern.vpod.ch/news/", false, false);
        // Open disputes that may lead to strikes: cantonal staff pay 2027, Inselspital, care
        page(miner, post, "VPOD Berna · calendario", "https://bern.vpod.ch/kalender/", false, false);
        page(miner, post, "VPOD Berna · comunicati", "https://bern.vpod.ch/medien/", false, false);
        page(miner, post, "BSPV · personale del Cantone", "https://www.bspv.ch/rund-um-den-bspv/news/", false, false);
        page(miner, post, "Femstreik Bern", "https://www.feministischer-streik-bern.ch/", false, true);
        page(miner, post, "Unia · Care-Streik 2027", "https://www.unia.ch/de/berufe-branchen/pflege-und-betreuung/care-streik-2027", false, true);

        // Feminist strike (a page full of the word "Streik": only link titles count).
        // The climate strike is covered by the news searches: climatestrike.ch has no readable titles.
        page(miner, post, "Feministischer Streik 14. Juni", "https://www.14juni.ch/", false, true);

        // Left and independent press: strikes are often announced here first
        feed(miner, post, "Barrikade.info", "https://barrikade.info/spip.php?page=backend", LEFT_REQUIRED);
        feed(miner, post, "Renversé (Romandia)", "https://renverse.co/spip.php?page=backend", LEFT_REQUIRED);
        feed(miner, post, "Revolutionärer Aufbau", "https://aufbau.org/feed/", LEFT_REQUIRED);
        feed(miner, post, "revolutionaer.ch", "https://www.revolutionaer.ch/feed/", LEFT_REQUIRED);
        feed(miner, post, "sozialismus.ch", "https://sozialismus.ch/feed/", LEFT_REQUIRED);
        feed(miner, post, "Das Lamm", "https://daslamm.ch/feed/", LEFT_REQUIRED);
        feed(miner, post, "Journal B (Berna)", "https://journal-b.ch/feed/", "");
        page(miner, post, "Hauptstadt (Berna)", "https://www.hauptstadt.be/", false, false);
        page(miner, post, "Megafon · giornale della Reitschule", "https://www.megafon.ch/", false, false);

        // Other local news: Blick blocks normal downloads, so it goes through ScrapingBee (1 credit per check)
        page(miner, post, "Nau.ch · Berna", "https://www.nau.ch/ort/bern", false, false);
        if (!exists(miner, post, "Blick · Berna (ScrapingBee)")) {
        Connection blick = base(post, ConnectionType.WEB_PAGE, "Blick · Berna (ScrapingBee)", 60);
        blick.config.put("url", "https://www.blick.ch/schweiz/bern/");
        blick.config.put("scrapingBee", "true");
        blick.config.put("renderJs", "false");
        ConnectionStore.save(miner, blick);
        }

        // Added on the 27th of October 2026, each address checked by hand
        news(miner, post, "Notizie: scioperi a Bienne (DE)", "de",
                "(Streik OR Warnstreik OR Arbeitsniederlegung OR Arbeitskampf OR Protestpause) (Biel OR Bienne)", BERN_WORDS);
        news(miner, post, "Notizie: grèves à Bienne (FR)", "fr", "(grève OR débrayage) (Bienne OR Biel)", BERN_WORDS);
        news(miner, post, "Notizie: ospedali e cura (DE)", "de",
                "(Streik OR Warnstreik OR Protestpause OR Arbeitskampf) (Inselspital OR \"Insel Gruppe\" OR Spital OR Pflege OR Spitex OR VSAO) (Bern OR Biel)", BERN_WORDS);
        news(miner, post, "Notizie: scuole e università (DE)", "de",
                "(Streik OR Bildungsstreik OR Schulstreik OR Besetzung) (\"Uni Bern\" OR PHBern OR Schule OR Lehrpersonen OR \"Bildung Bern\" OR Biel)", BERN_WORDS);
        news(miner, post, "Notizie: edilizia, commercio, posta (DE)", "de",
                "(Streik OR Arbeitsniederlegung OR Warnstreik) (Bau OR Baustelle OR Detailhandel OR Post OR Kurier OR Logistik) (Bern OR Biel)", BERN_WORDS);
        news(miner, post, "Notizie: personale pubblico (DE)", "de",
                "(Streik OR Warnstreik OR Protestpause OR Lohnkampf) (\"Kanton Bern\" OR \"Stadt Bern\" OR \"Stadt Biel\" OR Bundespersonal OR Bundesplatz)", BERN_WORDS);

        // Unions: national ones only when the item names Bern or Biel
        page(miner, post, "Unia · comunicati", "https://unia.ch/de/medien/medienmitteilungen", false, false, BERN_WORDS);
        page(miner, post, "Syna · media", "https://syna.ch/medien", false, false, BERN_WORDS);
        page(miner, post, "Travail.Suisse · comunicati", "https://www.travailsuisse.ch/de/medien/medienmitteilungen", false, false, BERN_WORDS);
        page(miner, post, "transfair · notizie", "https://www.transfair.ch/de/aktuelles", false, false, BERN_WORDS);
        page(miner, post, "syndicom · posta e logistica", "https://syndicom.ch/medienstelle/", false, false, BERN_WORDS);
        page(miner, post, "VPOD Svizzera · notizie", "https://vpod.ch/news/", false, false, BERN_WORDS);
        page(miner, post, "SSM · sindacato dei media", "https://www.ssm-site.ch/news?category=politik", false, false, BERN_WORDS);
        page(miner, post, "VSLF · macchinisti", "https://www.vslf.com/news", false, false, BERN_WORDS);
        feed(miner, post, "garaNto · dogane", "https://www.garanto.ch/de/medienmitteilungen?format=feed&type=rss", BERN_WORDS);
        feed(miner, post, "PVB · personale federale", "https://pvb.ch/feed/", BERN_WORDS);
        page(miner, post, "Bildung Bern · insegnanti", "https://www.bildungbern.ch/medien/medienmitteilungen", false, false, "");
        page(miner, post, "Gewerkschaftsbund Kanton Bern", "https://gewerkschaftenbern.ch/", false, false, "");

        // Transport
        page(miner, post, "RBS · comunicati", "https://www.rbs.ch/medien/medienmitteilungen", false, false, "");
        page(miner, post, "Aeroporto di Berna · notizie", "https://www.bernairport.ch/de/unternehmen/flughafen-bern-ag/medien-aktuelles", false, false, "");
        if (!exists(miner, post, "SBB · perturbazioni (dati aperti)")) {
            Connection sbb = base(post, ConnectionType.JSON, "SBB · perturbazioni (dati aperti)", 30);
            sbb.config.put("url", "https://data.sbb.ch/api/explore/v2.1/catalog/datasets/rail-traffic-information/records"
                    + "?limit=50&order_by=published%20desc");
            sbb.config.put("itemsPath", "results");
            sbb.config.put(Connection.REQUIRED, BERN_WORDS);
            ConnectionStore.save(miner, sbb);
        }

        // Media of Bern and Biel, and national feeds filtered on Bern and Biel
        feed(miner, post, "SRF Regionaljournal Bern Freiburg Wallis", "https://www.srf.ch/feed/podcast/sd/29bf2f8b-87e1-4656-9041-d69827923487.xml", BERN_WORDS);
        feed(miner, post, "SRF News", "https://www.srf.ch/news/bnf/rss/1646", BERN_WORDS);
        feed(miner, post, "TeleBärn", "https://www.telebaern.tv/news/rss.xml", BERN_WORDS);
        feed(miner, post, "Radio Bern1", "https://www.radiobern1.ch/news/rss.xml", BERN_WORDS);
        page(miner, post, "Radio RaBe (Berna)", "https://www.rabe.ch/beitraege", false, false, "");
        feed(miner, post, "RTS Info", "https://www.rts.ch/info/toute-info/?format=rss/news", BERN_WORDS);
        feed(miner, post, "20 Minuten", "https://partner-feeds.beta.20min.ch/rss/20minuten", BERN_WORDS);
        feed(miner, post, "Infosperber", "https://www.infosperber.ch/shoutemfeed", BERN_WORDS);
        page(miner, post, "Journal du Jura · Bienne-Seeland", "https://www.lejdj.ch/region/bienne-seeland/", false, false, "");
        page(miner, post, "Città di Bienne · notizie", "https://www.biel-bienne.ch/de/news.html/28", false, false, "");

        // Movements
        feed(miner, post, "Klimastreik Bern", "https://bern.climatestrike.ch/feed/", "");
        page(miner, post, "JUSO Kanton Bern · comunicati", "https://be.juso.ch/aktuelles/medienmitteilungen/", false, false, "");
        feed(miner, post, "Grünes Bündnis Bern", "https://gbbern.ch/blog/category/news/feed/", "");

        // Official
        feed(miner, post, "Città di Berna · comunicati", "https://www.bern.ch/mediencenter/medienmitteilungen/news_listing_rss", "");
        page(miner, post, "Insel Gruppe · comunicati", "https://inselgruppe.ch/de/die-insel-gruppe/organisation/direktion-insel-gruppe/stabsbereiche/kommunikation/medienmitteilungen", false, false, "");

        // Sites that need JavaScript or block normal downloads: through ScrapingBee
        bee(miner, post, "BLS · comunicati (ScrapingBee)", "https://www.bls.ch/de/unternehmen/medien/medienmitteilungen",
                IntegrationContext.PROXY_NORMAL, "");
        bee(miner, post, "SBK Svizzera · infermieri (ScrapingBee)", "https://sbk-asi.ch/de/aktuell", IntegrationContext.PROXY_NORMAL, BERN_WORDS);
        bee(miner, post, "SP Città di Berna (ScrapingBee)", "https://spbern.ch/aktuelles/", IntegrationContext.PROXY_NORMAL, "");
        bee(miner, post, "ajour · Bieler Tagblatt (ScrapingBee)", "https://ajour.ch/de", IntegrationContext.PROXY_NORMAL, "");
        bee(miner, post, "Polizia cantonale di Berna (ScrapingBee)", "https://www.police.be.ch/de/start/themen/news/medienmitteilungen.html",
                IntegrationContext.PROXY_NORMAL, BERN_WORDS);
        bee(miner, post, "Governo del Cantone di Berna (ScrapingBee)",
                "https://www.rr.be.ch/de/start/ueber-den-regierungsrat/medien/medienmitteilungen.html", IntegrationContext.PROXY_NORMAL, "");
        // Behind Cloudflare: only the stealth proxy gets through (75 credits, 4 checks a day)
        bee(miner, post, "SBB · comunicati (ScrapingBee stealth)", "https://news.sbb.ch/de/medienmitteilungen", IntegrationContext.PROXY_STEALTH, BERN_WORDS);

        filterOnBernAndBiel(miner, post);

        // Demonstrations: related but not strikes, off until the user enables them
        if (exists(miner, post, "Manifestazioni e cortei a Berna (DE/FR)")) return post;
        Connection demos = base(post, ConnectionType.GOOGLE_NEWS, "Manifestazioni e cortei a Berna (DE/FR)", 60);
        demos.config.put("language", "de");
        demos.config.put("query", "(Kundgebung OR Demo OR Demonstration OR manifestation) (Bern OR Berne)");
        demos.config.put(Connection.KEYWORDS, DEMO_WORDS);
        demos.config.put(Connection.REQUIRED, BERN_WORDS);
        demos.config.put(Connection.COLOR, "ARANCIONE");
        demos.config.put(Connection.PRIORITY, "4");
        demos.enabled = false;
        ConnectionStore.save(miner, demos);
        return post;
    }

    /**
     * The big strikes already announced (verified on the 29th of September 2026), so they are
     * known from the first minute: each gets its post-it and is recognized when the news report it.
     */
    private static void seedKnownStrikes(DataMiner miner, Post post) {
        StrikeEventStore store = new StrikeEventStore(miner, null);
        LocalDate careStrike = LocalDate.of(2027, 6, 14);
        boolean known = store.upcoming(post.getId()).stream().anyMatch(event -> event.date.equals(careStrike));
        if (known || careStrike.isBefore(LocalDate.now())) return;

        String title = "Care-Streik · sciopero femminista nazionale";
        String text = "Sciopero generale · cura · collettivi dello sciopero femminista, Unia, VPOD · lunedì 14 giugno 2027\n"
                + "Sciopero femminista e del lavoro di cura in tutta la Svizzera, anche a Berna, con oltre 100 organizzazioni. "
                + "Motto «Do you care?»: rispetto, salari più alti, più tempo.\n\n"
                + "Evento noto, inserito all'avvio del monitoraggio.";
        PostIt postIt = new PostIt(-1, post.getId(), false, title, text, LocalDateTime.now(),
                careStrike.atTime(7, 0), Colore.ROSSO, 10);
        postIt.setReminder(Reminder.ONE_DAY.minutesBefore);
        if (!QueryUtils.tryCreateNewPostItOnDB(miner, postIt)) return;
        // Confirmed by several independent sources (checked on the 29th of September 2026)
        List<WebLink> links = List.of(
                new WebLink(-1, "https://unia.ch/de/aktuell/artikel/a/24274", "Unia"),
                new WebLink(-1, "https://vpod.ch/news/2026/14-juni-startschuss-fuer-den-care-streik-2027/", "VPOD"),
                new WebLink(-1, "https://www.feministischer-streik-bern.ch/", "Femstreik Bern"),
                new WebLink(-1, "https://www.tagesanzeiger.ch/carestreik-2027-ueber-100-organisationen-planen-grossen-streik-701295915082", "Tages-Anzeiger"),
                new WebLink(-1, "https://www.bernerzeitung.ch/frauenstreik-2026-tausende-protestieren-im-kanton-bern-365025869102", "Berner Zeitung"),
                new WebLink(-1, "https://www.vorwaerts.ch/inland/care-streik-2027/", "vorwärts"),
                new WebLink(-1, "https://bern.vpod.ch/kalender/2026/kick-off-care-streik-2027/", "VPOD Bern"));
        ContentStore.saveLinks(miner, postIt.getDataCreazione().toString(), links);

        StrikeEventStore.Event event = new StrikeEventStore.Event();
        event.postId = post.getId();
        event.title = "Care-Streik 2027: sciopero femminista e della cura (Feministischer Streik, grève féministe)";
        event.date = careStrike;
        event.scale = "GENERAL";
        event.sector = "cura";
        event.organizer = "collettivi dello sciopero femminista, Unia, VPOD";
        event.summary = "Sciopero femminista nazionale del 14 giugno 2027, anche a Berna";
        links.forEach(link -> event.sources.add(link.getUrl()));
        event.postItCreationDate = postIt.getDataCreazione().toString();
        store.add(event);
    }

    private static Optional<Post> findPost(DataMiner miner, String name) {
        return miner.queryRows("SELECT * FROM post WHERE name = ?", name).stream().findFirst()
                .map(row -> new Post(Integer.parseInt(row.get("id")), name,
                        LocalDateTime.parse(row.get("creationDate")),
                        row.get("lastModifiedDate") == null ? LocalDateTime.parse(row.get("creationDate")) : LocalDateTime.parse(row.get("lastModifiedDate")),
                        Sort.valueOf(row.get("sort"))));
    }

    private static Connection base(Post post, ConnectionType type, String name, int interval) {
        Connection connection = new Connection();
        connection.postId = post.getId();
        connection.type = type;
        connection.name = name;
        connection.intervalMinutes = interval;
        connection.config.putAll(Map.of(
                Connection.KEYWORDS, STRIKE_WORDS,
                Connection.EXCLUDE, NOISE,
                Connection.MAX_AGE_DAYS, "14",
                Connection.COLOR, "ROSSO",
                Connection.PRIORITY, "6",
                "importantKeywords", TRANSPORT_WORDS,
                "importantPriority", "9",
                Connection.NOTIFY, "true",
                "followUpDays", "7",
                // Claude checks that each item is a real strike in Bern, and how big (when a key is set)
                Pipeline.AI_JUDGE, "true"));
        return connection;
    }

    private static boolean exists(DataMiner miner, Post post, String name) {
        return ConnectionStore.ofPost(miner, post.getId()).stream().anyMatch(connection -> connection.name.equals(name));
    }

    /** Adds what newer versions bring (sources, known strikes) to an existing "Scioperi a Berna" post. */
    public static void upgradeIfPresent(DataMiner miner) {
        if (findPost(miner, BERN_STRIKES).isPresent()) createBernStrikes(miner);
    }

    private static void news(DataMiner miner, Post post, String name, String language, String query, String required) {
        if (exists(miner, post, name)) return;
        Connection connection = base(post, ConnectionType.GOOGLE_NEWS, name, 30);
        connection.config.put("language", language);
        connection.config.put("query", query);
        connection.config.put(Connection.REQUIRED, required);
        ConnectionStore.save(miner, connection);
    }

    private static void feed(DataMiner miner, Post post, String name, String url, String required) {
        if (exists(miner, post, name)) return;
        Connection connection = base(post, ConnectionType.RSS, name, 30);
        connection.config.put("url", url);
        connection.config.put(Connection.REQUIRED, required);
        ConnectionStore.save(miner, connection);
    }

    private static void page(DataMiner miner, Post post, String name, String url, boolean javaScript, boolean titleOnly) {
        page(miner, post, name, url, javaScript, titleOnly, null);
    }

    /** A page read through ScrapingBee with JavaScript: 5 credits (75 with the stealth proxy). */
    private static void bee(DataMiner miner, Post post, String name, String url, String proxy, String required) {
        if (exists(miner, post, name)) return;
        boolean stealth = IntegrationContext.PROXY_STEALTH.equals(proxy);
        Connection connection = base(post, ConnectionType.WEB_PAGE, name, stealth ? 360 : 180);
        connection.config.put("url", url);
        connection.config.put("scrapingBee", "true");
        connection.config.put("renderJs", "true");
        connection.config.put("proxy", proxy);
        // Lists loaded by JavaScript (and the Cloudflare check) need a few seconds
        connection.config.put("waitMs", "8000");
        connection.config.put("titleOnly", "false");
        connection.config.put(Connection.REQUIRED, required);
        ConnectionStore.save(miner, connection);
    }

    /**
     * Sources that only looked at Bern also take Biel/Bienne, and leave out Bielefeld.
     * Idempotent: a source that already has them is not changed.
     */
    private static void filterOnBernAndBiel(DataMiner miner, Post post) {
        for (Connection connection : ConnectionStore.ofPost(miner, post.getId())) {
            boolean changed = false;
            List<String> required = Pipeline.words(connection.get(Connection.REQUIRED));
            if (required.contains("bern") && !required.contains("biel")) {
                connection.config.put(Connection.REQUIRED, connection.get(Connection.REQUIRED) + ", biel, bienne");
                changed = true;
            }
            List<String> excluded = Pipeline.words(connection.get(Connection.EXCLUDE));
            if (!excluded.contains("bielefeld")) {
                String old = connection.get(Connection.EXCLUDE);
                connection.config.put(Connection.EXCLUDE, (old == null || old.isBlank() ? "" : old + ", ") + "bielefeld, bielsko");
                changed = true;
            }
            if (changed) ConnectionStore.save(miner, connection);
        }
    }

    /** @param required words of which the item must contain one (null: none) */
    private static void page(DataMiner miner, Post post, String name, String url, boolean javaScript, boolean titleOnly, String required) {
        if (exists(miner, post, name)) return;
        // JavaScript pages cost 5 ScrapingBee credits per check: 4 checks a day are enough for press releases
        Connection connection = base(post, ConnectionType.WEB_PAGE, name, javaScript ? 360 : 120);
        connection.config.put("url", url);
        connection.config.put("scrapingBee", Boolean.toString(javaScript));
        connection.config.put("renderJs", Boolean.toString(javaScript));
        connection.config.put("titleOnly", Boolean.toString(titleOnly));
        if (required != null) connection.config.put(Connection.REQUIRED, required);
        ConnectionStore.save(miner, connection);
    }

    /** Names of the presets, for the menu. */
    public static List<String> names() {
        return List.of(BERN_STRIKES);
    }

}
