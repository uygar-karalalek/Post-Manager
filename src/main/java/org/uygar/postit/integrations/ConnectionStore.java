package org.uygar.postit.integrations;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.uygar.postit.data.database.DataMiner;

import java.lang.reflect.Type;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Connections and what they already imported, in the database.
 */
public final class ConnectionStore {

    private static final Gson GSON = new Gson();
    private static final Type MAP = new TypeToken<Map<String, String>>() {}.getType();

    private ConnectionStore() {
    }

    public static List<Connection> all(DataMiner miner) {
        return load(miner, "SELECT * FROM connection ORDER BY postId, id");
    }

    public static List<Connection> ofPost(DataMiner miner, int postId) {
        return load(miner, "SELECT * FROM connection WHERE postId = ? ORDER BY id", postId);
    }

    public static Connection byId(DataMiner miner, int id) {
        List<Connection> found = load(miner, "SELECT * FROM connection WHERE id = ?", id);
        return found.isEmpty() ? null : found.get(0);
    }

    private static List<Connection> load(DataMiner miner, String sql, Object... parameters) {
        List<Connection> connections = new ArrayList<>();
        for (Map<String, String> row : miner.queryRows(sql, parameters)) {
            Connection connection = new Connection();
            connection.id = Integer.parseInt(row.get("id"));
            connection.postId = Integer.parseInt(row.get("postId"));
            try {
                connection.type = ConnectionType.valueOf(row.get("type"));
            } catch (IllegalArgumentException e) {
                continue; // a type of a newer version
            }
            connection.name = row.get("name");
            Map<String, String> config = GSON.fromJson(row.get("config"), MAP);
            if (config != null) connection.config.putAll(config);
            connection.enabled = Boolean.parseBoolean(row.get("enabled"));
            connection.intervalMinutes = Integer.parseInt(row.get("intervalMinutes"));
            connection.lastRun = row.get("lastRun") == null ? null : LocalDateTime.parse(row.get("lastRun"));
            connection.lastStatus = row.get("lastStatus");
            connection.lastNew = row.get("lastNew") == null ? 0 : Integer.parseInt(row.get("lastNew"));
            connections.add(connection);
        }
        return connections;
    }

    public static void save(DataMiner miner, Connection connection) {
        String config = GSON.toJson(connection.config);
        if (connection.id < 0) {
            miner.tryExecuteUpdate("INSERT INTO connection (postId, type, name, config, enabled, intervalMinutes, createdDate) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?)", connection.postId, connection.type.name(), connection.name, config,
                    Boolean.toString(connection.enabled), connection.intervalMinutes, LocalDateTime.now().toString());
            miner.queryInt("SELECT MAX(id) FROM connection").ifPresent(id -> connection.id = id);
        } else {
            miner.tryExecuteUpdate("UPDATE connection SET name = ?, config = ?, enabled = ?, intervalMinutes = ? WHERE id = ?",
                    connection.name, config, Boolean.toString(connection.enabled), connection.intervalMinutes, connection.id);
        }
    }

    public static void saveRun(DataMiner miner, Connection connection) {
        miner.tryExecuteUpdate("UPDATE connection SET lastRun = ?, lastStatus = ?, lastNew = ? WHERE id = ?",
                connection.lastRun == null ? null : connection.lastRun.toString(), connection.lastStatus,
                connection.lastNew, connection.id);
    }

    /** Removes the connection; the post-its it created stay in the post. */
    public static void delete(DataMiner miner, int connectionId) {
        miner.tryExecuteUpdate("DELETE FROM connection_item WHERE connectionId = ?", connectionId);
        miner.tryExecuteUpdate("DELETE FROM connection WHERE id = ?", connectionId);
    }

    public static void deleteAllOfPost(DataMiner miner, int postId) {
        for (Connection connection : ofPost(miner, postId)) delete(miner, connection.id);
    }

    // ---------------------------------------------------------------- imported items

    public static boolean alreadyImported(DataMiner miner, Connection connection, SourceItem item) {
        return miner.queryInt("SELECT COUNT(*) FROM connection_item WHERE connectionId = ? AND externalId = ?",
                connection.id, item.externalId).orElse(0) > 0;
    }

    /** The same news, already imported by another service of the same post. */
    public static boolean sameTitleInPost(DataMiner miner, Connection connection, SourceItem item) {
        String key = item.titleKey();
        if (key.length() < 8) return false;
        return miner.queryInt("SELECT COUNT(*) FROM connection_item ci JOIN connection c ON ci.connectionId = c.id "
                + "WHERE c.postId = ? AND ci.titleKey = ?", connection.postId, key).orElse(0) > 0;
    }

    public static void remember(DataMiner miner, Connection connection, SourceItem item, String postItCreationDate) {
        miner.tryExecuteUpdate("INSERT OR IGNORE INTO connection_item (connectionId, externalId, titleKey, postItCreationDate, importedAt) "
                        + "VALUES (?, ?, ?, ?, ?)", connection.id, item.externalId, item.titleKey(), postItCreationDate,
                LocalDateTime.now().toString());
    }

}
