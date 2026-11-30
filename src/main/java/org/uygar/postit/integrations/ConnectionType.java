package org.uygar.postit.integrations;

import org.uygar.postit.integrations.sources.GoogleNewsSource;
import org.uygar.postit.integrations.sources.JsonSource;
import org.uygar.postit.integrations.sources.RssSource;
import org.uygar.postit.integrations.sources.WebPageSource;

import java.util.List;

/**
 * The services that can be connected to a post. Each one describes the fields it
 * needs, so the dialog to connect it is built automatically (plug and play).
 */
public enum ConnectionType {

    GOOGLE_NEWS("Ricerca notizie", "Cerca su Google News: ogni notizia nuova diventa un post-it. Gratis, senza chiavi.",
            List.of(Field.text("query", "Cerca", "es. Streik Bern", true),
                    Field.choice("language", "Lingua", List.of("de", "fr", "it", "en"), "de"))),

    RSS("Feed RSS / Atom", "Un feed di un sito, di un blog o di un canale YouTube.",
            List.of(Field.text("url", "Indirizzo del feed", "https://...", true))),

    WEB_PAGE("Pagina web", "Legge una pagina (anche senza feed) e prende i link che contengono le parole chiave. "
            + "Con ScrapingBee funziona anche con i siti che bloccano le richieste o che usano JavaScript.",
            List.of(Field.text("url", "Pagina", "https://...", true),
                    Field.text("selector", "Selettore CSS (facoltativo)", "es. article a, .news-list a", false),
                    Field.check("scrapingBee", "Scarica tramite ScrapingBee", false),
                    Field.check("renderJs", "Esegui JavaScript (ScrapingBee, 5 crediti invece di 1)", false),
                    Field.choice("proxy", "Proxy di ScrapingBee (premium 10-25 crediti, stealth 75: siti protetti da Cloudflare)",
                            List.of(IntegrationContext.PROXY_NORMAL, IntegrationContext.PROXY_PREMIUM, IntegrationContext.PROXY_STEALTH),
                            IntegrationContext.PROXY_NORMAL))),

    JSON("API JSON", "Un indirizzo che restituisce una lista JSON: titolo, testo e link vengono riconosciuti da soli.",
            List.of(Field.text("url", "Indirizzo", "https://...", true),
                    Field.text("itemsPath", "Percorso della lista (facoltativo)", "es. data.items", false),
                    Field.text("authorization", "Header Authorization (facoltativo)", "es. Bearer ...", false))),

    WEBHOOK("Webhook", "Post Manager riceve i post-it da script e servizi (curl, n8n, Home Assistant...) "
            + "con una richiesta HTTP POST a un indirizzo segreto su questo computer.",
            List.of());

    public final String label;
    public final String description;
    public final List<Field> fields;

    ConnectionType(String label, String description, List<Field> fields) {
        this.label = label;
        this.description = description;
        this.fields = fields;
    }

    /** Pulled services are asked periodically; the webhook is pushed instead. */
    public boolean isPulled() {
        return this != WEBHOOK;
    }

    public Source source() {
        switch (this) {
            case GOOGLE_NEWS:
                return new GoogleNewsSource();
            case RSS:
                return new RssSource();
            case WEB_PAGE:
                return new WebPageSource();
            case JSON:
                return new JsonSource();
            default:
                return null;
        }
    }

    @Override
    public String toString() {
        return label;
    }

    /** A field of the form used to configure a connection. */
    public static class Field {
        public enum Kind {TEXT, CHECK, CHOICE}

        public final String key, label, prompt, defaultValue;
        public final Kind kind;
        public final boolean required;
        public final List<String> choices;

        private Field(String key, String label, String prompt, Kind kind, boolean required, List<String> choices, String defaultValue) {
            this.key = key;
            this.label = label;
            this.prompt = prompt;
            this.kind = kind;
            this.required = required;
            this.choices = choices;
            this.defaultValue = defaultValue;
        }

        static Field text(String key, String label, String prompt, boolean required) {
            return new Field(key, label, prompt, Kind.TEXT, required, List.of(), "");
        }

        static Field check(String key, String label, boolean defaultValue) {
            return new Field(key, label, "", Kind.CHECK, false, List.of(), Boolean.toString(defaultValue));
        }

        static Field choice(String key, String label, List<String> choices, String defaultValue) {
            return new Field(key, label, "", Kind.CHOICE, true, choices, defaultValue);
        }
    }

}
