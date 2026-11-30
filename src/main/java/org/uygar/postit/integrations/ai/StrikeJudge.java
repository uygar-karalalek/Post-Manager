package org.uygar.postit.integrations.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.StructuredMessageCreateParams;
import org.uygar.postit.integrations.SourceItem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Asks Claude whether the items found by the keyword filter are real strikes, whether
 * they concern Bern and how big they are. The answer is constrained to a JSON schema
 * (structured outputs), so it is always a list of verdicts that the pipeline can use.
 */
public class StrikeJudge implements Judge {

    public static final String MODEL = "claude-opus-5-5";
    private static final int BATCH_SIZE = 12;

    public record Verdicts(List<Verdict> verdicts) {
    }

    private final Supplier<String> apiKey;
    private AnthropicClient client;
    private String clientKey;

    public StrikeJudge(Supplier<String> apiKey) {
        this.apiKey = apiKey;
    }

    @Override
    public String describe() {
        return "Claude (" + MODEL + ")";
    }

    /** A key in the settings, or the ANTHROPIC_API_KEY of the environment. */
    @Override
    public boolean isConfigured() {
        String key = apiKey.get();
        return (key != null && !key.isBlank()) || System.getenv("ANTHROPIC_API_KEY") != null;
    }

    private synchronized AnthropicClient client() {
        String key = apiKey.get() == null ? "" : apiKey.get().strip();
        if (client == null || !key.equals(clientKey)) {
            // fromEnv() also reads ANTHROPIC_BASE_URL (proxies); the key of the settings wins over the environment
            client = key.isEmpty() ? AnthropicOkHttpClient.fromEnv() : AnthropicOkHttpClient.builder().fromEnv().apiKey(key).build();
            clientKey = key;
        }
        return client;
    }

    @Override
    public List<Verdict> judge(List<SourceItem> items, List<List<KnownEvent>> known) {
        List<Verdict> all = new ArrayList<>();
        for (int start = 0; start < items.size(); start += BATCH_SIZE) {
            int end = Math.min(items.size(), start + BATCH_SIZE);
            List<SourceItem> batch = items.subList(start, end);
            Map<Integer, Verdict> byIndex = new HashMap<>();
            judgeBatch(batch, known.subList(Math.min(start, known.size()), Math.min(end, known.size())))
                    .forEach(verdict -> byIndex.put(verdict.index(), verdict));
            for (int i = 0; i < batch.size(); i++)
                all.add(byIndex.get(i + 1));   // null when Claude skipped an item
        }
        return all;
    }

    private List<Verdict> judgeBatch(List<SourceItem> batch, List<List<KnownEvent>> known) {
        StructuredMessageCreateParams<Verdicts> params = MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(8000L)
                .system(Judge.instructions())
                .addUserMessage(Judge.prompt(batch, known))
                // If the request is declined, Anthropic retries it on a suitable model instead of failing
                .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                .outputConfig(Verdicts.class)
                .build();

        var response = client().messages().create(params);
        if (response.stopReason().map(reason -> reason.equals(StopReason.REFUSAL)).orElse(false))
            throw new IllegalStateException("Claude ha rifiutato di valutare questi elementi.");
        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .findFirst()
                .map(typed -> typed.text().verdicts())
                .orElse(List.of());
    }

    /** Checks the judge with one sample item: @return a message for the settings. */
    public static String check(Judge judge) throws Exception {
        Verdict verdict = judge.judge(List.of(new SourceItem("test", "Bernmobil: Warnstreik am Montag, Trams und Busse stehen still",
                "Die Gewerkschaft SEV ruft das Personal von Bernmobil zu einem Warnstreik von 4 bis 8 Uhr auf.",
                null, null, "Test")), List.of(List.of())).get(0);
        return verdict == null ? judge.describe() + " ha risposto, ma senza valutazione."
                : judge.describe() + " funziona · esempio: " + Verdict.describe(verdict);
    }

}
