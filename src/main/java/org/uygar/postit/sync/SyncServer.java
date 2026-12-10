package org.uygar.postit.sync;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import javafx.application.Platform;
import org.uygar.postit.system.AppPaths;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Sync with the Android app over the local network (home WiFi, the phone's hotspot...).
 *
 * The phone finds the PC with a UDP broadcast ({@link #DISCOVERY_PORT}), pairs once with the 6-digit
 * code shown in "File › Collega il telefono..." and then talks HTTP to {@link #PORT} with its token.
 *
 * What changed is known from postit.modified and sync_deleted, kept up to date by triggers in the
 * database itself, so every way the app writes is covered. Nothing is ever overwritten silently:
 * a document changed on both sides since the last sync is kept twice ("... (dal telefono)"): the
 * original and one copy per device, which a later conflict from the same device updates.
 */
public final class SyncServer {

    public static final int PORT = Integer.getInteger("postmanager.sync.port", 47800),
            DISCOVERY_PORT = Integer.getInteger("postmanager.sync.discovery", 47801), PROTOCOL = 1;
    static final String STAMP = "strftime('%Y-%m-%dT%H:%M:%f','now')";
    private static final Gson GSON = new Gson();
    private static final SecureRandom RANDOM = new SecureRandom();

    public interface Listener {
        /** Documents were changed by the phone: reload the boards. Called on the JavaFX thread. */
        void onChangedByPhone();

        /** Is the document with this key open in an editor right now? Called on the JavaFX thread. */
        boolean isOpenInEditor(String creationDate);
    }

    private static SyncServer instance;

    private final Listener listener;
    private final Path tokensFile = AppPaths.configDir().resolve("telefoni-collegati.properties");
    private final Properties tokens = new Properties();
    private HttpServer http;
    private DatagramSocket discovery;
    private volatile String pairingCode;
    private volatile long pairingUntil;
    private volatile int wrongCodes;
    private volatile String lastContact = "";

    private SyncServer(Listener listener) {
        this.listener = listener;
    }

    public static synchronized void start(Listener listener) {
        if (instance != null) return;
        SyncServer server = new SyncServer(listener);
        try {
            server.prepareDatabase();
            try (Connection connection = server.connect()) {
                connection.setAutoCommit(false);
                int tidied;
                try {
                    tidied = tidyCopies(connection);
                    connection.commit();
                } catch (SQLException | RuntimeException e) {
                    connection.rollback();
                    throw e;
                }
                if (tidied > 0) {
                    System.err.println("Sync: " + tidied + " copie doppie sistemate");
                    server.changedOnFx(true);
                }
            } catch (SQLException | RuntimeException e) {
                System.err.println("Sync: copie non sistemate: " + e); // rolled back: nothing changed
            }
            server.loadTokens();
            server.startHttp();
            server.startDiscovery();
            instance = server;
        } catch (Exception e) {
            System.err.println("Sincronizzazione con il telefono non disponibile: " + e);
            server.stop();
        }
    }

    public static Optional<SyncServer> get() {
        return Optional.ofNullable(instance);
    }

    public static synchronized void stopAll() {
        if (instance != null) instance.stop();
        instance = null;
    }

    private void stop() {
        if (http != null) http.stop(0);
        if (discovery != null) discovery.close();
    }

    // ------------------------------------------------------------------ database

    Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + AppPaths.databaseFile().toAbsolutePath());
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 10000");
        }
        return connection;
    }

    /** Adds what sync needs; nothing existing is changed. Safe to run at every start. */
    void prepareDatabase() throws SQLException {
        try (Connection connection = connect(); Statement s = connection.createStatement()) {
            boolean hasModified = false;
            try (ResultSet columns = s.executeQuery("PRAGMA table_info(postit)")) {
                while (columns.next()) if ("modified".equals(columns.getString("name"))) hasModified = true;
            }
            if (!hasModified) s.execute("ALTER TABLE postit ADD COLUMN modified VARCHAR");
            s.execute("UPDATE postit SET modified = " + STAMP + " WHERE modified IS NULL");
            s.execute("CREATE TABLE IF NOT EXISTS sync_deleted (creationDate VARCHAR PRIMARY KEY NOT NULL, deletedAt VARCHAR NOT NULL)");
            s.execute("CREATE TRIGGER IF NOT EXISTS postit_sync_insert AFTER INSERT ON postit WHEN NEW.modified IS NULL BEGIN "
                    + "UPDATE postit SET modified = " + STAMP + " WHERE id = NEW.id; "
                    + "DELETE FROM sync_deleted WHERE creationDate = NEW.creationDate; END");
            s.execute("CREATE TRIGGER IF NOT EXISTS postit_sync_update AFTER UPDATE ON postit WHEN NEW.modified IS OLD.modified AND ("
                    + "NEW.title IS NOT OLD.title OR NEW.text IS NOT OLD.text OR NEW.document IS NOT OLD.document OR "
                    + "NEW.colore IS NOT OLD.colore OR NEW.endDate IS NOT OLD.endDate OR NEW.done IS NOT OLD.done OR "
                    + "NEW.priority IS NOT OLD.priority OR NEW.postId IS NOT OLD.postId OR NEW.reminder IS NOT OLD.reminder) BEGIN "
                    + "UPDATE postit SET modified = " + STAMP + " WHERE id = NEW.id; END");
            s.execute("CREATE TRIGGER IF NOT EXISTS postit_sync_delete AFTER DELETE ON postit BEGIN "
                    + "INSERT OR REPLACE INTO sync_deleted (creationDate, deletedAt) VALUES (OLD.creationDate, " + STAMP + "); END");
        }
    }

    private static final String[] CONTENT = {"text", "document", "colore", "endDate", "done", "priority", "postId"};

    /**
     * Tidies the copies that older versions made: a copy with exactly the same content as another
     * document with the same title is removed (nothing is lost: the other one has the same text), and
     * "Titolo (da A) (da B)" becomes "Titolo (da B)". Returns how many documents changed.
     */
    static int tidyCopies(Connection connection) throws SQLException {
        List<String[]> rows = new ArrayList<>(); // creationDate, title, content...
        try (Statement s = connection.createStatement(); ResultSet r = s.executeQuery(
                "SELECT creationDate, title, " + String.join(", ", CONTENT) + " FROM postit ORDER BY creationDate")) {
            while (r.next()) {
                String[] row = new String[2 + CONTENT.length];
                for (int i = 0; i < row.length; i++) row[i] = r.getString(i + 1);
                rows.add(row);
            }
        }
        Map<String, List<String[]>> same = new LinkedHashMap<>();
        for (String[] row : rows) {
            StringBuilder key = new StringBuilder(baseTitle(row[1]));
            for (int i = 2; i < row.length; i++) key.append('\u0000').append(row[i] == null ? "\u0001" : row[i]);
            same.computeIfAbsent(key.toString(), k -> new ArrayList<>()).add(row);
        }
        int changed = 0;
        Set<String> titles = new HashSet<>();
        for (String[] row : rows) titles.add(row[1]);
        for (List<String[]> group : same.values()) {
            if (group.size() < 2) continue;
            // kept: the one with the shortest title (the original), the oldest if equal
            String[] keep = group.get(0);
            for (String[] row : group) if (row[1].length() < keep[1].length()) keep = row;
            for (String[] row : group) {
                if (row == keep || baseTitle(row[1]).equals(row[1])) continue; // only copies are removed
                try (PreparedStatement p = connection.prepareStatement("DELETE FROM postit WHERE creationDate = ?")) {
                    p.setString(1, row[0]);
                    p.executeUpdate();
                }
                titles.remove(row[1]);
                row[1] = null;
                changed++;
            }
        }
        for (String[] row : rows) {
            if (row[1] == null) continue;
            String base = baseTitle(row[1]);
            if (!row[1].startsWith(base)) continue;
            String marks = row[1].substring(base.length());
            int last = marks.lastIndexOf(" (da");
            if (last <= 0) continue; // one mark at most
            String shorter = base + marks.substring(last);
            if (titles.contains(shorter)) continue;
            try (PreparedStatement p = connection.prepareStatement("UPDATE postit SET title = ? WHERE creationDate = ?")) {
                p.setString(1, shorter);
                p.setString(2, row[0]);
                p.executeUpdate();
            }
            titles.remove(row[1]);
            titles.add(shorter);
            changed++;
        }
        return changed;
    }

    static String now(Connection connection) throws SQLException {
        try (Statement s = connection.createStatement(); ResultSet r = s.executeQuery("SELECT " + STAMP)) {
            return r.getString(1);
        }
    }

    static final String[] FIELDS = {"creationDate", "postId", "title", "text", "document", "colore", "endDate",
            "done", "priority", "reminder", "modified"};

    static JsonObject row(ResultSet r) throws SQLException {
        JsonObject item = new JsonObject();
        item.addProperty("creationDate", r.getString("creationDate"));
        item.addProperty("postId", r.getInt("postId"));
        item.addProperty("title", r.getString("title"));
        item.addProperty("text", r.getString("text"));
        item.addProperty("document", r.getString("document"));
        item.addProperty("colore", r.getString("colore"));
        item.addProperty("endDate", r.getString("endDate"));
        item.addProperty("done", "true".equals(r.getString("done")));
        item.addProperty("priority", r.getInt("priority"));
        item.addProperty("reminder", r.getInt("reminder"));
        item.addProperty("modified", r.getString("modified"));
        return item;
    }

    /** Everything changed after "since" (all of it when since is empty). */
    JsonObject changes(String since) throws SQLException {
        JsonObject answer = new JsonObject();
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            answer.addProperty("now", now(connection));
            JsonArray posts = new JsonArray();
            try (Statement s = connection.createStatement(); ResultSet r = s.executeQuery("SELECT id, name FROM post ORDER BY name")) {
                while (r.next()) {
                    JsonObject post = new JsonObject();
                    post.addProperty("id", r.getInt("id"));
                    post.addProperty("name", r.getString("name"));
                    posts.add(post);
                }
            }
            answer.add("posts", posts);
            JsonArray items = new JsonArray();
            try (PreparedStatement p = connection.prepareStatement("SELECT " + String.join(", ", FIELDS)
                    + " FROM postit WHERE modified > ? ORDER BY modified")) {
                p.setString(1, since == null ? "" : since);
                try (ResultSet r = p.executeQuery()) {
                    while (r.next()) items.add(row(r));
                }
            }
            answer.add("items", items);
            JsonArray deleted = new JsonArray();
            try (PreparedStatement p = connection.prepareStatement("SELECT creationDate FROM sync_deleted WHERE deletedAt > ?")) {
                p.setString(1, since == null ? "" : since);
                try (ResultSet r = p.executeQuery()) {
                    while (r.next()) deleted.add(r.getString(1));
                }
            }
            answer.add("deleted", deleted);
            connection.commit();
        }
        return answer;
    }

    /**
     * Changes made on the phone. Each item carries "base": the "modified" it had when the phone got
     * it (null for a document created on the phone). If the PC changed it since, or has it open,
     * the phone's version is kept as a copy instead of replacing the PC's.
     */
    JsonObject push(JsonObject body, Predicate<String> openOnPc) throws SQLException {
        int applied = 0, copies = 0, kept = 0;
        JsonArray results = new JsonArray(); // what each pushed document is now on the PC
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            try {
                int fallbackPost = firstPost(connection);
                String from = string(body, "from"); // another PC: its name; the phone sends nothing
                String suffix = from == null || from.isBlank() ? " (dal telefono)" : " (da " + from.strip() + ")";
                for (JsonElement element : array(body, "items")) {
                    JsonObject item = element.getAsJsonObject();
                    String key = string(item, "creationDate");
                    if (key == null || key.isBlank()) continue;
                    String base = string(item, "base");
                    JsonObject current = find(connection, key);
                    // A field the phone did not send is not a change: it keeps the PC's value
                    if (current != null)
                        for (String field : FIELDS)
                            if (!field.equals("modified") && !item.has(field)) item.add(field, current.get(field));
                    if (current == null) {
                        insert(connection, item, key, postFor(connection, item, fallbackPost)); // new, or deleted on the PC meanwhile: kept
                        applied++;
                        result(results, key, "salvato", find(connection, key));
                    } else if (sameContent(current, withPost(connection, item, fallbackPost))) {
                        applied++;
                        result(results, key, "salvato", current);
                    } else if (Objects.equals(string(current, "modified"), base) && !openOnPc.test(key)) {
                        update(connection, item, key, postFor(connection, item, fallbackPost));
                        applied++;
                        result(results, key, "salvato", find(connection, key));
                    } else {
                        // One copy per device: the version of the device that sent it. A later conflict from the
                        // same device updates that copy instead of adding another one.
                        String title = baseTitle(string(item, "title"));
                        JsonObject copy = withPost(connection, item, fallbackPost);
                        copy.addProperty("title", (title + suffix).strip());
                        String copyKey = copyOf(connection, key, string(copy, "title"));
                        if (copyKey != null && openOnPc.test(copyKey)) copyKey = null; // being edited here: never touched
                        JsonObject old = copyKey == null ? null : find(connection, copyKey);
                        if (old != null && !sameContent(old, copy) && !keepReplaced(old)) copyKey = null; // not kept: a new copy
                        boolean changed = old == null || !sameContent(old, copy);
                        if (copyKey == null) {
                            copyKey = LocalDateTime.now().toString();
                            while (find(connection, copyKey) != null) copyKey = LocalDateTime.now().plusNanos(RANDOM.nextInt(1000) * 1000L).toString();
                            insert(connection, copy, copyKey, copy.get("postId").getAsInt());
                        } else if (!sameContent(old, copy)) {
                            update(connection, copy, copyKey, copy.get("postId").getAsInt());
                        }
                        if (changed) copies++;
                        // The phone takes the PC's version of this one, and gets its own text back as the copy
                        result(results, key, "copia", current);
                        result(results, copyKey, "copia", find(connection, copyKey));
                    }
                }
                for (JsonElement element : array(body, "deleted")) {
                    JsonObject item = element.getAsJsonObject();
                    String key = string(item, "creationDate");
                    JsonObject current = key == null ? null : find(connection, key);
                    if (current == null) continue;
                    if (Objects.equals(string(current, "modified"), string(item, "base")) && !openOnPc.test(key)) {
                        try (PreparedStatement p = connection.prepareStatement("DELETE FROM postit WHERE creationDate = ?")) {
                            p.setString(1, key);
                            p.executeUpdate();
                        }
                        applied++;
                        result(results, key, "eliminato", null);
                    } else {
                        kept++; // changed on the PC after the phone saw it: not deleted, it comes back to the phone
                        result(results, key, "tenuto", current);
                    }
                }
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            }
        }
        JsonObject answer = new JsonObject();
        answer.addProperty("applied", applied);
        answer.addProperty("copies", copies);
        answer.addProperty("kept", kept);
        answer.add("results", results);
        return answer;
    }

    /** The title without the " (da PC)" / " (dal telefono)" marks that conflict copies get. */
    static String baseTitle(String title) {
        return title == null ? "" : title.replaceAll("(\\s*\\((da [^()]+|dal telefono)\\))+\\s*$", "").strip();
    }

    /** The existing copy with this title (another document than the original), or null. */
    private static String copyOf(Connection connection, String originalKey, String copyTitle) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement(
                "SELECT creationDate FROM postit WHERE title = ? AND creationDate <> ? ORDER BY creationDate LIMIT 1")) {
            p.setString(1, copyTitle);
            p.setString(2, originalKey);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? r.getString(1) : null;
            }
        }
    }

    /** The item with this PC's id for its post (another PC sends the post's name, its ids differ). */
    private static JsonObject withPost(Connection connection, JsonObject item, int fallback) throws SQLException {
        JsonObject copy = item.deepCopy();
        copy.addProperty("postId", postFor(connection, item, fallback));
        return copy;
    }

    /** Before a copy is replaced by a newer version from the same device, its text is kept in a file. */
    static boolean keepReplaced(JsonObject old) {
        try {
            Path dir = AppPaths.dataDir().resolve("sync-versioni-sostituite");
            Files.createDirectories(dir);
            String name = LocalDateTime.now().toString().replace(':', '-') + ".json";
            Files.writeString(dir.resolve(name), GSON.toJson(old), StandardCharsets.UTF_8);
            return true;
        } catch (IOException | RuntimeException e) {
            System.err.println("Sync: versione sostituita non salvata: " + e);
            return false;
        }
    }

    private static void result(JsonArray results, String key, String status, JsonObject item) {
        JsonObject result = new JsonObject();
        result.addProperty("creationDate", key);
        result.addProperty("status", status);
        if (item != null) result.add("item", item);
        results.add(result);
    }

    static Iterable<JsonElement> array(JsonObject body, String name) {
        return body.has(name) && body.get(name).isJsonArray() ? body.getAsJsonArray(name) : new JsonArray();
    }

    static String string(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    static boolean sameContent(JsonObject a, JsonObject b) {
        for (String field : new String[]{"title", "text", "document", "colore", "endDate", "done", "priority", "postId"})
            if (!Objects.equals(string(a, field), string(b, field))) return false;
        return true;
    }

    static JsonObject find(Connection connection, String key) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("SELECT " + String.join(", ", FIELDS) + " FROM postit WHERE creationDate = ?")) {
            p.setString(1, key);
            JsonObject item;
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) return null;
                item = row(r);
            }
            // the post's name too: another PC has different ids for the same post
            item.addProperty("postName", postName(connection, item.get("postId").getAsInt()));
            return item;
        }
    }

    static int firstPost(Connection connection) throws SQLException {
        try (Statement s = connection.createStatement(); ResultSet r = s.executeQuery("SELECT min(id) FROM post")) {
            return r.next() ? r.getInt(1) : 1;
        }
    }

    /** A PC sends the post's name (ids differ between PCs): found, or created with that name. */
    private static int postFor(Connection connection, JsonObject item, int fallback) throws SQLException {
        String name = string(item, "postName");
        if (name == null || name.isBlank()) return validPost(connection, item, fallback);
        return postByName(connection, name.strip());
    }

    /** The post with this name, created if missing. */
    static int postByName(Connection connection, String name) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("SELECT id FROM post WHERE name = ?")) {
            p.setString(1, name);
            try (ResultSet r = p.executeQuery()) {
                if (r.next()) return r.getInt(1);
            }
        }
        String created = LocalDateTime.now().toString();
        try (PreparedStatement p = connection.prepareStatement(
                "INSERT INTO post (name, sort, creationDate, lastModifiedDate) VALUES (?, 'DATE_AND_UNDONE', ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            p.setString(1, name);
            p.setString(2, created);
            p.setString(3, created);
            p.executeUpdate();
        }
        try (PreparedStatement p = connection.prepareStatement("SELECT id FROM post WHERE name = ?")) {
            p.setString(1, name);
            try (ResultSet r = p.executeQuery()) {
                r.next();
                return r.getInt(1);
            }
        }
    }

    static String postName(Connection connection, int id) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("SELECT name FROM post WHERE id = ?")) {
            p.setInt(1, id);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? r.getString(1) : null;
            }
        }
    }

    private static int validPost(Connection connection, JsonObject item, int fallback) throws SQLException {
        String id = string(item, "postId");
        if (id == null) return fallback;
        try (PreparedStatement p = connection.prepareStatement("SELECT id FROM post WHERE id = ?")) {
            p.setInt(1, Integer.parseInt(id));
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? r.getInt(1) : fallback;
            }
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String or(String value, String fallback) {
        return value == null ? fallback : value;
    }

    private static int intOr(JsonObject item, String name, int fallback) {
        try {
            return item.has(name) && !item.get(name).isJsonNull() ? item.get(name).getAsInt() : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    static void insert(Connection connection, JsonObject item, String key, int postId) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("INSERT INTO postit (priority, colore, postId, creationDate, text, "
                + "endDate, title, done, reminder, reminderSent, document) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?)")) {
            p.setInt(1, intOr(item, "priority", 0));
            p.setString(2, or(string(item, "colore"), "GIALLO"));
            p.setInt(3, postId);
            p.setString(4, key);
            p.setString(5, or(string(item, "text"), ""));
            p.setString(6, or(string(item, "endDate"), "2999-12-31T23:59"));
            p.setString(7, or(string(item, "title"), ""));
            p.setString(8, Boolean.toString("true".equals(string(item, "done"))));
            p.setInt(9, intOr(item, "reminder", -1));
            p.setString(10, string(item, "document"));
            p.executeUpdate();
        }
    }

    static void update(Connection connection, JsonObject item, String key, int postId) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("UPDATE postit SET priority = ?, colore = ?, postId = ?, text = ?, "
                + "endDate = ?, title = ?, done = ?, document = ?, modified = " + STAMP + " WHERE creationDate = ?")) {
            p.setInt(1, intOr(item, "priority", 0));
            p.setString(2, or(string(item, "colore"), "GIALLO"));
            p.setInt(3, postId);
            p.setString(4, or(string(item, "text"), ""));
            p.setString(5, or(string(item, "endDate"), "2999-12-31T23:59"));
            p.setString(6, or(string(item, "title"), ""));
            p.setString(7, Boolean.toString("true".equals(string(item, "done"))));
            p.setString(8, string(item, "document"));
            p.setString(9, key);
            p.executeUpdate();
        }
    }

    // ------------------------------------------------------------------ pairing

    private void loadTokens() {
        try (Reader reader = Files.newBufferedReader(tokensFile, StandardCharsets.UTF_8)) {
            tokens.load(reader);
        } catch (IOException ignored) {
            // no phone yet
        }
    }

    private synchronized void storeTokens() throws IOException {
        Path temp = tokensFile.resolveSibling(tokensFile.getFileName() + ".tmp");
        try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
            tokens.store(writer, "Telefoni collegati a Post Manager (token -> nome)");
        }
        Files.move(temp, tokensFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** A new 6-digit code, valid for 10 minutes. */
    public String newPairingCode() {
        pairingCode = String.format("%06d", RANDOM.nextInt(1_000_000));
        pairingUntil = System.currentTimeMillis() + 10 * 60_000;
        wrongCodes = 0;
        return pairingCode;
    }

    /** A token for another PC (given to it when this PC pairs with it, see PcSync.offerBack). */
    public String issueToken(String device) throws IOException {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        synchronized (this) {
            tokens.setProperty(token, device);
            storeTokens();
        }
        return token;
    }

    public List<String> pairedPhones() {
        List<String> names = new ArrayList<>();
        tokens.values().forEach(v -> names.add(String.valueOf(v)));
        Collections.sort(names);
        return names;
    }

    public synchronized void forgetPhones() throws IOException {
        tokens.clear();
        storeTokens();
    }

    public String lastContact() {
        return lastContact;
    }

    /** The addresses the phone can reach this PC on (shown when pairing, in case discovery fails). */
    public static List<String> addresses() {
        List<String> found = new ArrayList<>();
        try {
            for (NetworkInterface net : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!net.isUp() || net.isLoopback() || net.getName().startsWith("docker") || net.getName().startsWith("br-")
                        || net.getName().startsWith("veth")) continue;
                for (InterfaceAddress address : net.getInterfaceAddresses())
                    if (address.getAddress() instanceof Inet4Address) found.add(address.getAddress().getHostAddress());
            }
        } catch (SocketException ignored) {
            // none
        }
        return found;
    }

    static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            return "PC";
        }
    }

    /** A random id of this installation, so another PC recognises it when its address changes. */
    static synchronized String instanceId() {
        Path file = AppPaths.configDir().resolve("id-pc.txt");
        try {
            if (Files.exists(file)) {
                String id = Files.readString(file, StandardCharsets.UTF_8).strip();
                if (!id.isEmpty()) return id;
            }
            String id = UUID.randomUUID().toString();
            Files.createDirectories(file.getParent());
            Files.writeString(file, id, StandardCharsets.UTF_8);
            return id;
        } catch (IOException e) {
            return hostName();
        }
    }

    // ------------------------------------------------------------------ network

    private void startHttp() throws IOException {
        http = HttpServer.create(new InetSocketAddress(PORT), 16);
        http.setExecutor(Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "sync-telefono");
            thread.setDaemon(true);
            return thread;
        }));
        http.createContext("/api/", exchange -> {
            try {
                handle(exchange);
            } catch (Exception e) {
                System.err.println("Sync: " + e);
                send(exchange, 500, error(e.getMessage()));
            } finally {
                exchange.close();
            }
        });
        // The marxist.com assistant for the phone: answers can take minutes, so each one runs on a thread of its
        // own and the documents keep syncing meanwhile
        http.createContext("/api/ai/", exchange -> {
            String phone = phoneOf(exchange);
            var service = org.uygar.postit.Main.current().map(org.uygar.postit.Main::getIntegrationService);
            if (phone == null || service.isEmpty()) {
                try {
                    send(exchange, phone == null ? 401 : 503, error(phone == null ? "Telefono non collegato" : "Assistente non disponibile"));
                } finally {
                    exchange.close();
                }
                return;
            }
            lastContact = phone + " · " + LocalDateTime.now().withNano(0).toString().replace('T', ' ');
            var api = new org.uygar.postit.assistant.PhoneAssistantApi(service.get().getOllama());
            Thread thread = new Thread(() -> api.handle(exchange), "assistente-telefono");
            thread.setDaemon(true);
            thread.start();
        });
        http.start();
    }

    /** The name of the paired phone (or PC) whose token the request carries, null if none. */
    private String phoneOf(HttpExchange exchange) {
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        String token = auth != null && auth.startsWith("Bearer ") ? auth.substring(7).strip() : null;
        synchronized (this) {
            return token == null ? null : tokens.getProperty(token);
        }
    }

    private static JsonObject error(String message) {
        JsonObject error = new JsonObject();
        error.addProperty("error", message == null ? "errore" : message);
        return error;
    }

    private void handle(HttpExchange exchange) throws Exception {
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/api/hello")) {
            JsonObject hello = new JsonObject();
            hello.addProperty("app", "post-manager");
            hello.addProperty("protocol", PROTOCOL);
            hello.addProperty("name", hostName());
            hello.addProperty("id", instanceId());
            send(exchange, 200, hello);
            return;
        }
        if (path.equals("/api/pair") && exchange.getRequestMethod().equals("POST")) {
            JsonObject body = readBody(exchange);
            String code = string(body, "code"), device = string(body, "device");
            if (pairingCode == null || System.currentTimeMillis() > pairingUntil || wrongCodes >= 5) {
                send(exchange, 403, error("Apri \"Collega il telefono\" sul PC per avere un codice nuovo"));
                return;
            }
            if (!pairingCode.equals(code)) {
                wrongCodes++;
                send(exchange, 403, error("Codice sbagliato"));
                return;
            }
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            String token = HexFormat.of().formatHex(bytes);
            synchronized (this) {
                tokens.setProperty(token, device == null || device.isBlank() ? "Telefono" : device);
                storeTokens();
            }
            pairingCode = null;
            JsonObject answer = new JsonObject();
            answer.addProperty("token", token);
            answer.addProperty("name", hostName());
            send(exchange, 200, answer);
            changedOnFx(false);
            return;
        }
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        String token = auth != null && auth.startsWith("Bearer ") ? auth.substring(7).strip() : null;
        String phone = token == null ? null : tokens.getProperty(token);
        if (phone == null) {
            send(exchange, 401, error("Telefono non collegato"));
            return;
        }
        lastContact = phone + " · " + LocalDateTime.now().withNano(0).toString().replace('T', ' ');
        if (path.equals("/api/changes")) {
            String query = exchange.getRequestURI().getRawQuery();
            String since = "";
            if (query != null)
                for (String part : query.split("&"))
                    if (part.startsWith("since=")) since = URLDecoder.decode(part.substring(6), StandardCharsets.UTF_8);
            send(exchange, 200, changes(since));
        } else if (path.equals("/api/back") && exchange.getRequestMethod().equals("POST")) {
            // a paired PC lets this PC sync with it too
            JsonObject body = readBody(exchange);
            InetAddress from = exchange.getRemoteAddress().getAddress();
            String host = from.getHostAddress().replaceAll("%.*$", "");
            if (from instanceof Inet6Address) host = "[" + host + "]";
            int port = intOr(body, "port", PORT);
            String address = host + ":" + port;
            PcSync.get().ifPresent(sync -> {
                try {
                    sync.addFromBack(string(body, "id"), string(body, "name"), address, string(body, "token"));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            send(exchange, 200, new JsonObject());
        } else if (path.equals("/api/push") && exchange.getRequestMethod().equals("POST")) {
            JsonObject body = readBody(exchange);
            Set<String> open = openKeys(body);
            JsonObject answer = push(body, open::contains);
            send(exchange, 200, answer);
            if (answer.get("applied").getAsInt() + answer.get("copies").getAsInt() > 0) changedOnFx(true);
        } else {
            send(exchange, 404, error("?"));
        }
    }

    /** Which of the pushed documents are open in an editor on the PC (asked on the JavaFX thread). */
    private Set<String> openKeys(JsonObject body) throws InterruptedException {
        List<String> keys = new ArrayList<>();
        for (String name : new String[]{"items", "deleted"})
            for (JsonElement element : array(body, name)) {
                String key = string(element.getAsJsonObject(), "creationDate");
                if (key != null) keys.add(key);
            }
        Set<String> open = Collections.synchronizedSet(new HashSet<>());
        if (keys.isEmpty() || listener == null) return open;
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                for (String key : keys) if (listener.isOpenInEditor(key)) open.add(key);
            } finally {
                done.countDown();
            }
        });
        if (!done.await(10, TimeUnit.SECONDS)) open.addAll(keys); // the window does not answer: never overwrite
        return open;
    }

    private void changedOnFx(boolean data) {
        if (listener != null && data) Platform.runLater(listener::onChangedByPhone);
    }

    private static JsonObject readBody(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            byte[] bytes = in.readNBytes(200 * 1024 * 1024);
            JsonElement parsed = com.google.gson.JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
        }
    }

    private static void send(HttpExchange exchange, int status, JsonObject body) throws IOException {
        byte[] bytes = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private void startDiscovery() throws SocketException {
        discovery = new DatagramSocket(null);
        discovery.setReuseAddress(true);
        discovery.bind(new InetSocketAddress(DISCOVERY_PORT));
        Thread thread = new Thread(() -> {
            byte[] buffer = new byte[256];
            while (!discovery.isClosed()) {
                try {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    discovery.receive(packet);
                    String message = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                    if (!message.startsWith("POSTMANAGER?")) continue;
                    byte[] reply = ("POSTMANAGER " + PORT + " " + hostName()).getBytes(StandardCharsets.UTF_8);
                    discovery.send(new DatagramPacket(reply, reply.length, packet.getAddress(), packet.getPort()));
                } catch (IOException e) {
                    if (discovery.isClosed()) return;
                }
            }
        }, "sync-scoperta");
        thread.setDaemon(true);
        thread.start();
    }
}
