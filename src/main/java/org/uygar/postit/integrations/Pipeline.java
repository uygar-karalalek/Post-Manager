package org.uygar.postit.integrations;

import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.integrations.ai.Judge;
import org.uygar.postit.integrations.ai.StrikeEventStore;
import org.uygar.postit.integrations.ai.Verdict;

import java.time.LocalDate;
import org.uygar.postit.data.query_utils.QueryUtils;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.attachments.ContentStore;
import org.uygar.postit.post.attachments.WebLink;
import org.uygar.postit.post.properties.Colore;
import org.uygar.postit.post.properties.Reminder;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The same steps for every connected service:
 *   1. fetch     - the service returns its items
 *   2. filter    - keywords, places, excluded words, too old
 *   3. dedupe    - already imported, or the same news from another source of the post
 *   4. create    - one post-it per item, with its link, in the connected post
 */
public class Pipeline {

    public static class Result {
        public final List<PostIt> created = new ArrayList<>();
        public final List<SourceItem> accepted = new ArrayList<>();
        public int fetched, filteredOut, duplicates, rejectedByAi, past, merged;
        public String judgeError;
        /** What the AI said about each candidate (null values: not judged). */
        public final Map<SourceItem, Verdict> verdicts = new LinkedHashMap<>();
        /** Items recognized as a strike already known: the title of that event. */
        public final Map<SourceItem, String> mergedInto = new LinkedHashMap<>();
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ITALIAN);
    private static final DateTimeFormatter DAY_ONLY = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ITALIAN);
    private static final int MAX_TITLE = org.uygar.postit.controllers.post.postit.PostItUtils.MAX_TITLE_LENGTH;

    /** Configuration key: let Claude decide whether items are real strikes. */
    public static final String AI_JUDGE = "aiJudge";

    private final DataMiner miner;
    private java.util.function.Supplier<Judge> judge;
    private StrikeEventStore events;
    private LocalDateTime lastCreation = LocalDateTime.MIN;

    public Pipeline(DataMiner miner) {
        this.miner = miner;
    }

    public Pipeline(DataMiner miner, java.util.function.Supplier<Judge> judge, StrikeEventStore events) {
        this.miner = miner;
        this.judge = judge;
        this.events = events;
    }

    /** Fetches and imports. */
    public Result run(Connection connection, IntegrationContext context) throws Exception {
        List<SourceItem> items = connection.type.source().fetch(connection, context);
        return importItems(connection, items, false);
    }

    /** Shows what would be imported, without importing anything. */
    public Result preview(Connection connection, IntegrationContext context) throws Exception {
        List<SourceItem> items = connection.type.source().fetch(connection, context);
        return importItems(connection, items, true);
    }

    public Result importItems(Connection connection, List<SourceItem> items, boolean dryRun) {
        Result result = new Result();
        result.fetched = items.size();
        Set<String> seenInThisRun = new HashSet<>();
        int maxPerRun = connection.getInt("maxPerRun", 20);
        List<SourceItem> candidates = new ArrayList<>();
        for (SourceItem item : items) {
            if (candidates.size() >= maxPerRun) break;   // never flood the post
            if (item.title.isBlank() || !passesFilters(connection, item)) {
                result.filteredOut++;
                continue;
            }
            boolean duplicate = !seenInThisRun.add(item.titleKey())
                    || (connection.id >= 0 && (ConnectionStore.alreadyImported(miner, connection, item)
                    || ConnectionStore.sameTitleInPost(miner, connection, item)));
            if (duplicate) {
                result.duplicates++;
                continue;
            }
            candidates.add(item);
        }

        // The AI reads the candidates, with the most similar known strikes (a small local RAG)
        Judge activeJudge = judge == null ? null : judge.get();
        List<Verdict> verdicts = null;
        List<List<Judge.KnownEvent>> known = List.of();
        if (!candidates.isEmpty() && connection.isOn(AI_JUDGE, false) && activeJudge != null && activeJudge.isConfigured()) {
            try {
                known = events.similar(connection.postId, candidates.stream()
                        .map(item -> item.title + ". " + item.text).collect(Collectors.toList()));
                verdicts = activeJudge.judge(candidates, known);
            } catch (Exception e) {
                // AI not reachable: nothing is lost, the items are created without a verdict
                result.judgeError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        }

        LocalDate today = LocalDate.now();
        for (int i = 0; i < candidates.size(); i++) {
            SourceItem item = candidates.get(i);
            Verdict verdict = verdicts == null ? null : verdicts.get(i);
            result.verdicts.put(item, verdict);
            if (verdicts != null && verdict != null) {
                boolean notAStrike = !verdict.isStrike() || (connection.isOn("requireBern", true) && !verdict.concernsBern());
                // Only today and what is coming: a strike of the past is not interesting any more
                Optional<LocalDate> day = verdict.day(item.published == null ? null : item.published.toLocalDate());
                boolean past = day.map(d -> d.isBefore(today)).orElse(
                        // no date: only if the news is from today or yesterday (it is happening now)
                        item.published != null && item.published.toLocalDate().isBefore(today.minusDays(1)));
                if (notAStrike || past) {
                    if (notAStrike) result.rejectedByAi++;
                    else result.past++;
                    if (!dryRun) ConnectionStore.remember(miner, connection, item, null);   // never judged again
                    continue;
                }
                // The same strike as a known event: its source is added, no second post-it
                Optional<StrikeEventStore.Event> same = verdict.sameAsEvent() > 0
                        ? events.byId(connection.postId, verdict.sameAsEvent()) : Optional.empty();
                if (same.isPresent()) {
                    result.merged++;
                    result.mergedInto.put(item, same.get().title);
                    if (!dryRun) {
                        events.addSource(same.get(), item.url);
                        addLinkToPostIt(same.get().postItCreationDate, item);
                        ConnectionStore.remember(miner, connection, item, same.get().postItCreationDate);
                    }
                    continue;
                }
            }
            result.accepted.add(item);
            if (dryRun) continue;
            PostIt postIt = create(connection, item, verdict, verdicts != null || result.judgeError == null);
            if (postIt != null) {
                ConnectionStore.remember(miner, connection, item, postIt.getDataCreazione().toString());
                if (verdict != null) rememberEvent(connection, item, verdict, postIt);
                result.created.add(postIt);
            }
        }
        return result;
    }

    // A new strike enters the knowledge base, so the next reports of it are recognized
    private void rememberEvent(Connection connection, SourceItem item, Verdict verdict, PostIt postIt) {
        StrikeEventStore.Event event = new StrikeEventStore.Event();
        event.postId = connection.postId;
        event.title = postIt.getTitolo();
        event.date = dayOf(verdict, item).orElse(LocalDate.now());
        event.scale = verdict.scale() == null ? null : verdict.scale().name();
        event.sector = verdict.sector();
        event.organizer = verdict.organizer();
        event.summary = verdict.summary();
        if (item.url != null) event.sources.add(item.url);
        event.postItCreationDate = postIt.getDataCreazione().toString();
        events.add(event);
    }

    private static Optional<LocalDate> dayOf(Verdict verdict, SourceItem item) {
        return verdict.day(item.published == null ? null : item.published.toLocalDate());
    }

    private void addLinkToPostIt(String postItCreationDate, SourceItem item) {
        if (postItCreationDate == null || item.url == null || !WebLink.isValid(item.url)) return;
        ContentStore.mergeLinks(miner, postItCreationDate, List.of(new WebLink(-1, item.url, publisherOf(item))));
    }

    // ---------------------------------------------------------------- filter

    public static boolean passesFilters(Connection connection, SourceItem item) {
        // On pages of strike organisations every link talks about strikes: there only the title counts
        String text = connection.isOn("titleOnly", false) ? item.title.toLowerCase(Locale.ROOT) : item.searchableText();
        List<String> keywords = words(connection.get(Connection.KEYWORDS));
        List<String> required = words(connection.get(Connection.REQUIRED));
        List<String> excluded = words(connection.get(Connection.EXCLUDE));
        if (!keywords.isEmpty() && keywords.stream().noneMatch(term -> mentions(text, term))) return false;
        if (!required.isEmpty() && required.stream().noneMatch(term -> mentions(text, term))) return false;
        if (excluded.stream().anyMatch(term -> mentions(text, term))) return false;
        if (onlyPastYears(item.title)) return false;
        int maxAge = connection.getInt(Connection.MAX_AGE_DAYS, 0);
        return maxAge <= 0 || item.published == null || item.published.isAfter(LocalDateTime.now().minusDays(maxAge));
    }

    /**
     * "Frauenstreik 2022": a title naming only years before this one is about the past
     * (pages without dates keep old articles too).
     */
    static boolean onlyPastYears(String title) {
        if (title == null) return false;
        int thisYear = LocalDate.now().getYear();
        java.util.regex.Matcher year = java.util.regex.Pattern.compile("(?<![\\d.])(19[5-9]\\d|20\\d\\d)(?![\\d.])").matcher(title);
        boolean past = false;
        while (year.find()) {
            if (Integer.parseInt(year.group(1)) >= thisYear) return false;
            past = true;
        }
        return past;
    }

    /**
     * A single word also matches inside longer words ("streik" in "Klimastreik", "bern" in
     * "Bernmobil"); a phrase only as whole words ("en berne" not in "den Berner").
     */
    public static boolean mentions(String text, String term) {
        if (!term.contains(" ")) return text.contains(term);
        return java.util.regex.Pattern.compile("(?U)(?<![\\w])" + java.util.regex.Pattern.quote(term) + "(?![\\w])")
                .matcher(text).find();
    }

    public static List<String> words(String commaSeparated) {
        if (commaSeparated == null || commaSeparated.isBlank()) return List.of();
        return Arrays.stream(commaSeparated.split(","))
                .map(word -> word.strip().toLowerCase(Locale.ROOT))
                .filter(word -> !word.isEmpty())
                .collect(Collectors.toList());
    }

    // ---------------------------------------------------------------- create

    private PostIt create(Connection connection, SourceItem item, Verdict verdict, boolean judgeWorked) {
        String fullTitle = item.title.replaceAll("\\s+[-–|]\\s+[^-–|]{2,40}$", "").strip();
        String title = fullTitle.length() > MAX_TITLE ? fullTitle.substring(0, MAX_TITLE - 1).strip() + "…" : fullTitle;

        StringBuilder text = new StringBuilder();
        if (verdict != null) {
            // "Sciopero grande · trasporti · SEV · lunedì 4-8" and the summary written by Claude
            StringBuilder header = new StringBuilder("Sciopero ").append(Verdict.scaleLabel(verdict.scale()));
            Verdict.nonBlank(verdict.sector()).ifPresent(sector -> header.append(" · ").append(sector));
            Verdict.nonBlank(verdict.organizer()).ifPresent(organizer -> header.append(" · ").append(organizer));
            dayOf(verdict, item).ifPresent(day -> header.append(" · ").append(day.format(DAY_ONLY)));
            text.append(header).append("\n");
            Verdict.nonBlank(verdict.summary()).ifPresent(summary -> text.append(summary).append("\n"));
            text.append("\n");
        } else if (connection.isOn(AI_JUDGE, false) && !judgeWorked) {
            text.append("(non verificato dall'IA)\n\n");
        }
        if (!title.equals(fullTitle)) text.append(fullTitle).append("\n\n");
        // Feeds often repeat the title (and the newspaper) in the description: keep only what is new
        String description = item.text;
        if (description.toLowerCase(Locale.ROOT).startsWith(fullTitle.toLowerCase(Locale.ROOT)))
            description = description.substring(fullTitle.length()).strip();
        if (description.equalsIgnoreCase(publisherOf(item)) || item.title.contains(description)) description = "";
        if (!description.isBlank())
            text.append(description.length() > 700 ? description.substring(0, 697) + "..." : description).append("\n\n");
        String publisher = publisherOf(item);
        text.append("Fonte: ").append(publisher);
        if (item.published != null) text.append(" · ").append(item.published.format(DAY));

        Colore colore;
        try {
            colore = Colore.valueOf(connection.get(Connection.COLOR, "GIALLO"));
        } catch (IllegalArgumentException e) {
            colore = Colore.GIALLO;
        }
        // Strikes that stop public transport (or other "important" words) are always high priority
        int priority = verdict == null ? priorityOf(connection, item) : Math.max(priorityOf(verdict), priorityOf(connection, item));

        // Deadline: when the post-it should be looked at again (news are not tasks with a due date)
        // With a verdict, the deadline is the day of the strike (morning), with a reminder the day before
        LocalDateTime deadline = verdict != null && dayOf(verdict, item).isPresent()
                ? dayOf(verdict, item).get().atTime(7, 0)
                : LocalDateTime.now().plusDays(connection.getInt("followUpDays", 7)).withSecond(0).withNano(0);
        PostIt postIt = new PostIt(-1, connection.postId, false, title, text.toString(), uniqueCreationDate(),
                deadline, colore, priority);
        postIt.setReminder(verdict != null && deadline.isAfter(LocalDateTime.now().plusDays(1))
                ? Reminder.ONE_DAY.minutesBefore : Reminder.NONE.minutesBefore);
        if (!QueryUtils.tryCreateNewPostItOnDB(miner, postIt)) return null;

        if (item.url != null && WebLink.isValid(item.url)) {
            List<WebLink> links = ContentStore.saveLinks(miner, postIt.getDataCreazione().toString(),
                    List.of(new WebLink(-1, item.url, publisher)));
            postIt.getLinks().setAll(links);
        }
        return postIt;
    }

    /** "Streik bei Bernmobil - Der Bund": the newspaper is the part after the last dash. */
    private static String publisherOf(SourceItem item) {
        String[] parts = item.title.split("\\s+[-–]\\s+");
        if (parts.length > 1 && parts[parts.length - 1].length() <= 40 && "Google News".equals(item.sourceName))
            return parts[parts.length - 1].strip();
        return item.sourceName == null ? "servizio collegato" : item.sourceName;
    }

    /** The bigger the strike, the higher the priority. */
    private static int priorityOf(Verdict verdict) {
        switch (verdict.scale() == null ? Verdict.Scale.MEDIUM : verdict.scale()) {
            case GENERAL: return 10;
            case LARGE: return 9;
            case MEDIUM: return 7;
            default: return 5;
        }
    }

    /** Items containing one of the "important" words get the high priority. */
    private static int priorityOf(Connection connection, SourceItem item) {
        int normal = connection.getInt(Connection.PRIORITY, 5);
        List<String> important = words(connection.get("importantKeywords"));
        String text = item.searchableText();
        return important.stream().anyMatch(term -> mentions(text, term)) ? connection.getInt("importantPriority", 9) : normal;
    }

    // Post-its are identified by their creation date: two can never have the same one
    private LocalDateTime uniqueCreationDate() {
        LocalDateTime now = LocalDateTime.now();
        if (!now.isAfter(lastCreation)) now = lastCreation.plusNanos(1000);
        lastCreation = now;
        return now;
    }

}
