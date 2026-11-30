package org.uygar.postit.data.database;

import org.uygar.postit.data.structures.PostContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public class DatabaseConnection {

    private Connection connection;

    public DatabaseConnection(String databasePath) {
        this.loadSQLiteClass();
        this.initConnection(databasePath);
    }

    private void initConnection(String databasePath) {
        try {
            this.connection = DriverManager.getConnection(databasePath);
            // Windows and background services (reminders, connected services) share the database:
            // wait for a moment instead of failing when another connection is writing
            try (java.sql.Statement statement = this.connection.createStatement()) {
                statement.execute("PRAGMA busy_timeout = 8000");
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    private void loadSQLiteClass() {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            e.printStackTrace();
        }
    }

    public Connection getConnection() {
        return this.connection;
    }

}