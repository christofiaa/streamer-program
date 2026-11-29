package ru.course;

import java.net.URI;
import java.security.*;
import java.sql.SQLException;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import static ru.course.Database.*;

final class Accounts {
    record User(long id, String name, String role) {}
    static final class Invalid extends RuntimeException {
        Invalid(String message) { super(message); }
    }

    static void need(boolean condition, String message) {
        if (!condition) throw new Invalid(message);
    }

    static String field(Map<String,String> data, String name, int min, int max) {
        String value = data.getOrDefault(name, "").strip();
        need(value.length() >= min && value.length() <= max, "Проверьте поле «" + name + "»");
        return value;
    }

    private static final SecureRandom random = new SecureRandom();
    static String secret(int size) {
        byte[] bytes = new byte[size];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static String hash(String password, String salt) {
        try {
            PBEKeySpec key = new PBEKeySpec(password.toCharArray(), HexFormat.of().parseHex(salt), 600000, 256);
            try {
                return HexFormat.of().formatHex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(key).getEncoded());
            } finally { key.clearPassword(); }
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    private final Database db;
    Accounts(Database db) { this.db = db; }

    void register(Map<String,String> data, String role) throws SQLException {
        String username = field(data, "логин", 3, 32).toLowerCase(Locale.ROOT);
        need(username.matches("[a-z0-9_]+"), "Для логина используйте латиницу, цифры и подчёркивание");
        String password = data.getOrDefault("пароль", "");
        need(password.length() >= 10 && password.length() <= 128, "Длина пароля — от 10 до 128 символов");
        String channel = null;
        if (role.equals("streamer")) {
            channel = field(data, "канал", 1, 250);
            try {
                URI url = URI.create(channel);
                need("https".equalsIgnoreCase(url.getScheme()) && url.getHost() != null &&
                    url.getUserInfo() == null && url.getPath() != null && url.getPath().length() > 1,
                    "Укажите HTTPS-ссылку на канал");
            } catch (IllegalArgumentException e) { throw new Invalid("Укажите HTTPS-ссылку на канал"); }
        }
        String savedChannel = channel;
        String salt = secret(16);
        String passwordHash = salt + ":" + hash(password, salt);
        try {
            db.write(c -> update(c, "INSERT INTO users(username,password_hash,role,channel_url) VALUES(?,?,?,?)",
                username, passwordHash, role, savedChannel));
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState())) throw new Invalid("Логин уже занят");
            throw e;
        }
    }

    private static String tokenHash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    String login(Map<String,String> form) throws SQLException {
        String name = field(form, "логин", 3, 32).toLowerCase(Locale.ROOT);
        String password = form.getOrDefault("пароль", "");
        need(password.length() <= 128, "Неверный логин или пароль");
        var user = db.read(c -> first(c, "SELECT * FROM users WHERE username=?", name));
        String[] saved = user == null ? new String[]{"00".repeat(16), "00".repeat(32)}
            : user.get("password_hash").toString().split(":");
        boolean matches = MessageDigest.isEqual(HexFormat.of().parseHex(hash(password,saved[0])),
            HexFormat.of().parseHex(saved[1]));
        need(user != null && matches, "Неверный логин или пароль");
        String token = secret(32);
        long now = System.currentTimeMillis();
        db.write(c -> {
            update(c, "DELETE FROM sessions WHERE expires_at<=?", now);
            return update(c, "INSERT INTO sessions VALUES(?,?,?)", tokenHash(token), id(user,"id"), now+28800000L);
        });
        return token;
    }

    User identify(String token) throws SQLException {
        if (!token.matches("[0-9a-f]{64}")) return null;
        var row = db.read(c -> first(c, """
            SELECT u.id,u.username,u.role FROM users u JOIN sessions s ON u.id=s.user_id
            WHERE s.token_hash=? AND s.expires_at>?""", tokenHash(token), System.currentTimeMillis()));
        return row == null ? null : new User(id(row,"id"), row.get("username").toString(), row.get("role").toString());
    }

    void logout(String token) throws SQLException {
        if (token.matches("[0-9a-f]{64}")) db.write(c -> update(c,"DELETE FROM sessions WHERE token_hash=?",tokenHash(token)));
    }
}
