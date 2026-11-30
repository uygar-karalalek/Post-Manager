package org.uygar.postit.data.database;

import org.uygar.postit.data.database.queries.Query;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class DataMiner {

    public DatabaseConnection dbConnection;
    public ResultSet response;

    public DataMiner() {
        this.dbConnection = new DatabaseConnection(DatabaseSetup.url());
    }

    public void execute(Query query) throws SQLException {
        final String SQL_QUERY = query.getQuery();
        dbConnection
                .getConnection()
                .createStatement().execute(SQL_QUERY);
        query.clear();
    }

    public void executeQuery(Query query) {
        final String SQL_QUERY = query.getQuery();
        try {
            response = dbConnection
                    .getConnection()
                    .createStatement().executeQuery(SQL_QUERY);
        } catch (SQLException e) {
            e.printStackTrace();
        } finally {
            query.clear();
        }
    }

    public Map<String, List<String>> getMappedListOfResult() {
        Map<String, List<String>> result = new HashMap<>();
        if (response == null)
            throw new UnsupportedOperationException("Devi chiamare una query di selezione!");
        try {
            int cols = response.getMetaData().getColumnCount();
            for (int i = 1; i <= cols; i++)
                result.put(response.getMetaData().getColumnName(i), new ArrayList<>());
            while (response.next())
                for (String column : result.keySet())
                    result.get(column).add(response.getString(column));
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return result;
    }

    /**
     * Runs an INSERT / UPDATE / DELETE with bound parameters, so user text
     * containing quotes or other special characters is stored verbatim.
     */
    public boolean tryExecuteUpdate(String sql, Object... parameters) {
        try (PreparedStatement statement = dbConnection.getConnection().prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++)
                statement.setObject(i + 1, parameters[i]);
            statement.executeUpdate();
            return true;
        } catch (SQLException e) {
            System.err.println("Query fallita: " + sql + " -> " + e.getMessage());
            return false;
        }
    }

    /** Runs a parameterized SELECT and returns each row as column label -> value. */
    public List<Map<String, String>> queryRows(String sql, Object... parameters) {
        List<Map<String, String>> rows = new ArrayList<>();
        try (PreparedStatement statement = dbConnection.getConnection().prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++)
                statement.setObject(i + 1, parameters[i]);
            try (ResultSet resultSet = statement.executeQuery()) {
                int columns = resultSet.getMetaData().getColumnCount();
                while (resultSet.next()) {
                    Map<String, String> row = new HashMap<>();
                    for (int i = 1; i <= columns; i++)
                        row.put(resultSet.getMetaData().getColumnLabel(i), resultSet.getString(i));
                    rows.add(row);
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return rows;
    }

    public Optional<Integer> queryInt(String sql, Object... parameters) {
        try (PreparedStatement statement = dbConnection.getConnection().prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++)
                statement.setObject(i + 1, parameters[i]);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(resultSet.getInt(1)) : Optional.empty();
            }
        } catch (SQLException e) {
            e.printStackTrace();
            return Optional.empty();
        }
    }

    public boolean tryExecute(Query query) {
        try {
            this.execute(query);
            return true;
        } catch (SQLException ignored) {
        }
        return false;
    }

}