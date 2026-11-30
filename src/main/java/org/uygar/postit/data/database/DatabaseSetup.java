package org.uygar.postit.data.database;

import org.uygar.postit.system.AppPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

/**
 * Makes sure a usable database exists before anything reads from it.
 *
 * The database lives in the per-user data folder (see {@link AppPaths}), so the
 * application works no matter which directory it is launched from (e.g. as a JAR
 * or from the desktop launcher). A legacy "post.db" found in the working directory
 * is copied over the first time.
 */
public final class DatabaseSetup {

    private static String url;

    private DatabaseSetup() {
    }

    public static synchronized String url() {
        if (url == null) {
            String override = System.getProperty("postmanager.db");
            Path dbFile = override != null ? Paths.get(override) : AppPaths.databaseFile();
            migrateLegacyDatabase(dbFile);
            url = "jdbc:sqlite:" + dbFile.toAbsolutePath();
            createOrUpgradeSchema(url);
        }
        return url;
    }

    private static void migrateLegacyDatabase(Path dbFile) {
        Path legacy = Paths.get("post.db").toAbsolutePath();
        if (Files.exists(dbFile) || !Files.exists(legacy) || legacy.equals(dbFile.toAbsolutePath())) return;
        try {
            Files.copy(legacy, dbFile);
            System.out.println("Copied existing database " + legacy + " -> " + dbFile);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static void createOrUpgradeSchema(String url) {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            e.printStackTrace();
        }
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {

            statement.execute("CREATE TABLE IF NOT EXISTS post (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "name VARCHAR NOT NULL UNIQUE, " +
                    "sort VARCHAR NOT NULL, " +
                    "creationDate VARCHAR NOT NULL, " +
                    "lastModifiedDate VARCHAR)");

            statement.execute("CREATE TABLE IF NOT EXISTS postit (" +
                    "id INTEGER PRIMARY KEY NOT NULL, " +
                    "priority INTEGER, " +
                    "colore VARCHAR NOT NULL, " +
                    "postId INTEGER REFERENCES post (id) NOT NULL, " +
                    "creationDate VARCHAR UNIQUE NOT NULL, " +
                    "text VARCHAR (8000) NOT NULL, " +
                    "endDate VARCHAR NOT NULL, " +
                    "title VARCHAR (45) NOT NULL, " +
                    "done BOOLEAN (128), " +
                    "reminder INTEGER NOT NULL DEFAULT 0, " +
                    "reminderSent VARCHAR)");

            // Files (e.g. PDFs) attached to a post-it, copied in the data folder
            statement.execute("CREATE TABLE IF NOT EXISTS attachment (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "postItCreationDate VARCHAR NOT NULL, " +
                    "name VARCHAR NOT NULL, " +
                    "path VARCHAR NOT NULL, " +
                    "addedDate VARCHAR NOT NULL)");
            statement.execute("CREATE INDEX IF NOT EXISTS attachment_postit ON attachment (postItCreationDate)");

            // Web links saved in a post-it, shown as clickable icons
            statement.execute("CREATE TABLE IF NOT EXISTS link (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "postItCreationDate VARCHAR NOT NULL, " +
                    "url VARCHAR NOT NULL, " +
                    "title VARCHAR)");
            statement.execute("CREATE INDEX IF NOT EXISTS link_postit ON link (postItCreationDate)");

            Set<String> columns = columnsOf(connection, "postit");
            // Services connected to a post: they create post-its automatically
            statement.execute("CREATE TABLE IF NOT EXISTS connection (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "postId INTEGER NOT NULL, " +
                    "type VARCHAR NOT NULL, " +
                    "name VARCHAR NOT NULL, " +
                    "config TEXT NOT NULL, " +
                    "enabled VARCHAR NOT NULL DEFAULT 'true', " +
                    "intervalMinutes INTEGER NOT NULL DEFAULT 30, " +
                    "lastRun VARCHAR, " +
                    "lastStatus VARCHAR, " +
                    "lastNew INTEGER NOT NULL DEFAULT 0, " +
                    "createdDate VARCHAR NOT NULL)");
            // Known strikes (knowledge base searched before asking the AI): one row per real event
            statement.execute("CREATE TABLE IF NOT EXISTS strike_event (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "postId INTEGER NOT NULL, " +
                    "title VARCHAR NOT NULL, " +
                    "eventDate VARCHAR NOT NULL, " +
                    "scale VARCHAR, " +
                    "sector VARCHAR, " +
                    "organizer VARCHAR, " +
                    "summary VARCHAR, " +
                    "sources TEXT, " +
                    "embedding TEXT, " +
                    "postItCreationDate VARCHAR, " +
                    "createdAt VARCHAR NOT NULL)");

            // What each connection already imported, so nothing is imported twice
            statement.execute("CREATE TABLE IF NOT EXISTS connection_item (" +
                    "connectionId INTEGER NOT NULL, " +
                    "externalId VARCHAR NOT NULL, " +
                    "titleKey VARCHAR, " +
                    "postItCreationDate VARCHAR, " +
                    "importedAt VARCHAR NOT NULL, " +
                    "PRIMARY KEY (connectionId, externalId))");
            statement.execute("CREATE INDEX IF NOT EXISTS connection_item_title ON connection_item (titleKey)");

            // How many annotations (highlights, notes...) each attached PDF has: the badge on the post-it
            statement.execute("CREATE TABLE IF NOT EXISTS pdf_markup (" +
                    "path VARCHAR PRIMARY KEY NOT NULL, " +
                    "count INTEGER NOT NULL, " +
                    "updated VARCHAR NOT NULL)");

            // The post-it written as a rich document (HTML), edited like in a word processor
            if (!columns.contains("document")) {
                statement.execute("ALTER TABLE postit ADD COLUMN document TEXT");
            }
            if (!columns.contains("reminder")) {
                statement.execute("ALTER TABLE postit ADD COLUMN reminder INTEGER NOT NULL DEFAULT 0");
            }
            if (!columns.contains("reminderSent")) {
                statement.execute("ALTER TABLE postit ADD COLUMN reminderSent VARCHAR");
                // Post-its that already expired before reminders existed must not
                // flood the desktop with notifications on the first start.
                statement.execute("UPDATE postit SET reminderSent = endDate WHERE endDate < '"
                        + java.time.LocalDateTime.now() + "'");
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    private static Set<String> columnsOf(Connection connection, String table) throws SQLException {
        Set<String> columns = new HashSet<>();
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (resultSet.next()) columns.add(resultSet.getString("name"));
        }
        return columns;
    }

}
