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

}
