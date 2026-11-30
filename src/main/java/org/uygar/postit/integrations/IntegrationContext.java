package org.uygar.postit.integrations;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * What the sources need to talk to the outside world: an HTTP client and the
 * ScrapingBee API key (pasted by the user in the settings).
 */
public class IntegrationContext {

    private static final String USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) PostManager/1.2";
    private static final String SCRAPINGBEE = "https://app.scrapingbee.com/api/v1/";

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15))
            .build();
    private final Supplier<String> scrapingBeeKey;

    public IntegrationContext(Supplier<String> scrapingBeeKey) {
        this.scrapingBeeKey = scrapingBeeKey;
    }

    public String get(String url) throws IOException, InterruptedException {
        return get(url, null);
    }

    public String get(String url, String authorization) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(40))
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "de-CH,de;q=0.9,fr;q=0.8,it;q=0.7,en;q=0.6");
        if (authorization != null && !authorization.isBlank()) request.header("Authorization", authorization.strip());
        HttpResponse<String> response;
        try {
            response = http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (java.net.ConnectException | java.net.http.HttpTimeoutException e) {
            throw new IOException("Sito non raggiungibile (" + URI.create(url).getHost() + "), riprovo al prossimo controllo.");
        }
        if (response.statusCode() >= 400)
            throw new IOException("Il sito ha risposto con l'errore " + response.statusCode());
        return response.body();
    }

    public boolean hasScrapingBeeKey() {
        String key = scrapingBeeKey.get();
        return key != null && !key.isBlank();
    }

    public String getWithScrapingBee(String url, boolean renderJs, int waitMs) throws IOException, InterruptedException {
        return getWithScrapingBee(url, renderJs, waitMs, PROXY_NORMAL);
    }

    public static final String PROXY_NORMAL = "normale", PROXY_PREMIUM = "premium", PROXY_STEALTH = "stealth";

    /**
     * Downloads a page through ScrapingBee: 1 credit, 5 when JavaScript is executed; the premium
     * proxy (residential addresses, in Switzerland) 10 or 25; the stealth proxy, for sites behind
     * Cloudflare and similar protections, 75 (always with JavaScript).
     * Failed requests are not charged by ScrapingBee.
     */
    public String getWithScrapingBee(String url, boolean renderJs, int waitMs, String proxy) throws IOException, InterruptedException {
        boolean stealth = PROXY_STEALTH.equals(proxy);
        renderJs = renderJs || stealth;
        if (!hasScrapingBeeKey())
            throw new IOException("Manca la chiave di ScrapingBee: incollala in File › Impostazioni › Servizi.");
        String request = SCRAPINGBEE + "?api_key=" + encode(scrapingBeeKey.get().strip())
                + "&url=" + encode(url)
                + "&render_js=" + renderJs
                // Lists loaded by JavaScript appear a moment after the page (e.g. Unia needs ~4 s)
                + (renderJs && waitMs > 0 ? "&wait=" + Math.min(waitMs, 35000) : "")
                + (stealth ? "&stealth_proxy=true" : PROXY_PREMIUM.equals(proxy) ? "&premium_proxy=true&country_code=ch" : "")
                // The stealth proxy needs the page as a browser loads it
                + (stealth ? "" : "&block_resources=true");
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(request))
                        .timeout(Duration.ofSeconds(150)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        switch (response.statusCode()) {
            case 200:
                return response.body();
            case 401:
                throw new IOException("ScrapingBee: chiave API non valida (controlla in Impostazioni › Servizi).");
            case 402:
                throw new IOException("ScrapingBee: crediti esauriti.");
            case 429:
                throw new IOException("ScrapingBee: troppe richieste contemporanee, riprovo più tardi.");
            default:
                String body = response.body() == null ? "" : response.body();
                throw new IOException("ScrapingBee ha risposto " + response.statusCode()
                        + (body.isBlank() ? "" : ": " + body.substring(0, Math.min(200, body.length()))));
        }
    }

    /**
     * Checks a key with the free usage endpoint of ScrapingBee (no credits spent).
     * @return e.g. "Chiave valida · 12 di 1000 crediti usati"
     */
    public String checkScrapingBeeKey(String key) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(SCRAPINGBEE + "usage?api_key=" + encode(key.strip())))
                .timeout(Duration.ofSeconds(20)).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() == 401) throw new IOException("Chiave non valida.");
        if (response.statusCode() != 200) throw new IOException("ScrapingBee ha risposto " + response.statusCode() + ".");
        com.google.gson.JsonObject usage = com.google.gson.JsonParser.parseString(response.body()).getAsJsonObject();
        long max = usage.has("max_api_credit") ? usage.get("max_api_credit").getAsLong() : -1;
        long used = usage.has("used_api_credit") ? usage.get("used_api_credit").getAsLong() : -1;
        return max < 0 ? "Chiave valida." : "Chiave valida · " + used + " di " + max + " crediti usati.";
    }

    public static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

}
