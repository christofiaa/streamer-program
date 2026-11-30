package ru.course;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

final class Database {
    @FunctionalInterface interface Work<T> { T run(Connection db) throws SQLException; }
    private final String url;

    Database(Path path) throws IOException, SQLException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        url = "jdbc:h2:file:" + path.toAbsolutePath().normalize();
        try (Connection db = open(); Statement statement = db.createStatement()) {
            for (String sql : resource("/schema.sql").split(";")) {
                if (!sql.isBlank()) statement.execute(sql);
            }
        }
    }

    static String resource(String path) throws IOException {
        try (InputStream input = Database.class.getResourceAsStream(path)) {
            if (input == null) throw new FileNotFoundException(path);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url, "sa", "");
    }

    <T> T read(Work<T> work) throws SQLException {
        try (Connection db = open()) { return work.run(db); }
    }

    <T> T write(Work<T> work) throws SQLException {
        try (Connection db = open()) {
            db.setAutoCommit(false);
            try {
                T value = work.run(db);
                db.commit();
                return value;
            } catch (RuntimeException | SQLException e) {
                db.rollback();
                throw e;
            }
        }
    }

    private static PreparedStatement prepare(Connection db, String sql, Object... values) throws SQLException {
        PreparedStatement statement = db.prepareStatement(sql);
        for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
        return statement;
    }

    static int update(Connection db, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = prepare(db, sql, values)) { return statement.executeUpdate(); }
    }

    static List<Map<String,Object>> rows(Connection db, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = prepare(db, sql, values); ResultSet result = statement.executeQuery()) {
            List<Map<String,Object>> rows = new ArrayList<>();
            ResultSetMetaData columns = result.getMetaData();
            while (result.next()) {
                Map<String,Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= columns.getColumnCount(); i++) {
                    row.put(columns.getColumnLabel(i).toLowerCase(Locale.ROOT), result.getObject(i));
                }
                rows.add(row);
            }
            return rows;
        }
    }

    static Map<String,Object> first(Connection db, String sql, Object... values) throws SQLException {
        var rows = rows(db, sql, values);
        return rows.isEmpty() ? null : rows.get(0);
    }

    static long id(Map<String,Object> row, String field) {
        return ((Number) row.get(field)).longValue();
    }

    static long insert(Connection db, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (keys.next()) return keys.getLong(1);
                throw new SQLException("Не получен идентификатор записи");
            }
        }
    }
}
