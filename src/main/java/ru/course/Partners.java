package ru.course;

import java.math.BigDecimal;
import java.sql.*;
import java.util.*;

import static ru.course.Database.*;
import static ru.course.Accounts.*;

final class Partners {

    private final Database db;

    Partners(Database db) {
        this.db = db;
    }

    static long number(Map<String, String> data, String key) {
        try {
            long value = Long.parseLong(data.getOrDefault(key, ""));
            need(value > 0, "Введите положительное целое число: " + key);
            return value;
        } catch (NumberFormatException e) {
            throw new Invalid("Некорректное число: " + key);
        }
    }

    List<Map<String, Object>> programs(User user) throws SQLException {
        return db.read(c -> rows(c,
                "SELECT * FROM programs" +
                        (user.role().equals("manager") ? "" : " WHERE status='active'") +
                        " ORDER BY id DESC"
        ));
    }

    void create(Map<String, String> data) throws SQLException {
        String title = field(data, "название", 1, 100);
        String description = field(data, "условия", 1, 1000);
        String percent = field(data, "процент", 1, 6).replace(',', '.');

        need(
                percent.matches("[0-9]{1,3}(\\.[0-9]{1,2})?"),
                "Укажите ставку с точностью до двух знаков"
        );

        int rate = new BigDecimal(percent)
                .movePointRight(2)
                .intValueExact();

        need(
                rate >= 1 && rate <= 10000,
                "Комиссия должна быть от 0,01 до 100%"
        );

        db.write(c -> update(
                c,
                "INSERT INTO programs(title,description,rate_bps) VALUES(?,?,?)",
                title, description, rate
        ));
    }

    void change(Map<String, String> data) throws SQLException {
        long program = number(data, "id");
        String next = data.getOrDefault("status", "");

        need(
                Set.of("active", "closed").contains(next),
                "Неизвестный статус"
        );

        db.write(c -> {
            int changed = update(
                    c,
                    "UPDATE programs SET status=? WHERE id=? AND status=?",
                    next,
                    program,
                    next.equals("active") ? "draft" : "active"
            );

            need(
                    changed == 1,
                    "Программа уже изменила статус или отсутствует"
            );

            if (next.equals("closed")) {
                update(
                        c,
                        "UPDATE applications SET status='rejected' " +
                                "WHERE program_id=? AND status='pending'",
                        program
                );
            }

            return changed;
        });
    }

    List<Map<String, Object>> applications(User user)
            throws SQLException {

        String sql = """
            SELECT a.id,p.title,u.username,a.status,a.promo_code,a.rate_bps
            FROM applications a
            JOIN programs p ON p.id=a.program_id
            JOIN users u ON u.id=a.streamer_id
            """;

        return db.read(c ->
                user.role().equals("manager")
                        ? rows(c, sql + " ORDER BY a.id DESC")
                        : rows(
                        c,
                        sql + " WHERE a.streamer_id=? ORDER BY a.id DESC",
                        user.id()
                )
        );
    }

    void apply(User user, Map<String, String> data)
            throws SQLException {

        long program = number(data, "id");

        try {
            db.write(c -> {
                var campaign = first(
                        c,
                        "SELECT status FROM programs WHERE id=? FOR UPDATE",
                        program
                );

                need(
                        campaign != null &&
                                campaign.get("status").equals("active"),
                        "Программа не принимает заявки"
                );

                return update(
                        c,
                        "INSERT INTO applications(program_id,streamer_id) VALUES(?,?)",
                        program,
                        user.id()
                );
            });
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState())) {
                throw new Invalid("Заявка уже подана");
            }
            throw e;
        }
    }

    void review(Map<String, String> data) throws SQLException {
        long application = number(data, "id");
        String status = data.getOrDefault("status", "");

        need(
                Set.of("approved", "rejected").contains(status),
                "Неизвестный статус заявки"
        );

        db.write(c -> {
            var request = first(
                    c,
                    "SELECT program_id FROM applications WHERE id=?",
                    application
            );

            need(request != null, "Заявка не найдена");

            var program = first(
                    c,
                    "SELECT status,rate_bps FROM programs WHERE id=? FOR UPDATE",
                    id(request, "program_id")
            );

            need(
                    program.get("status").equals("active"),
                    "Программа закрыта"
            );

            boolean approved = status.equals("approved");

            need(
                    update(
                            c,
                            "UPDATE applications SET status=?,promo_code=?,rate_bps=? " +
                                    "WHERE id=? AND status='pending'",
                            status,
                            approved
                                    ? "STR-" + secret(8).toUpperCase(Locale.ROOT)
                                    : null,
                            approved ? program.get("rate_bps") : null,
                            application
                    ) == 1,
                    "Заявка уже рассмотрена"
            );

            return null;
        });
    }

    void convert(Map<String, String> data) throws SQLException {
        String code = field(data, "промокод", 1, 36)
                .toUpperCase(Locale.ROOT);

        String order = field(data, "заказ", 1, 100);
        long amount = number(data, "сумма");

        need(amount <= 1000000000L, "Сумма слишком велика");

        try {
            db.write(c -> {
                var application = first(
                        c,
                        "SELECT * FROM applications WHERE promo_code=?",
                        code
                );

                need(application != null, "Промокод не найден");

                long applicationId = id(application, "id");

                var program = first(
                        c,
                        "SELECT status FROM programs WHERE id=? FOR UPDATE",
                        id(application, "program_id")
                );

                first(
                        c,
                        "SELECT id FROM applications WHERE id=? FOR UPDATE",
                        applicationId
                );

                // Проверяем, существует ли заказ с таким номером.
                var existing = first(
                        c,
                        "SELECT * FROM conversions WHERE order_ref=?",
                        order
                );

                // Точный повтор не создаёт дубликат.
                // Он допускается даже после закрытия программы.
                if (existing != null) {
                    need(
                            id(existing, "application_id") == applicationId &&
                                    id(existing, "amount_kopecks") == amount,
                            "Номер заказа уже используется"
                    );

                    return null;
                }

                // Для нового заказа программа должна быть активна.
                need(
                        program != null &&
                                program.get("status").equals("active"),
                        "Программа закрыта"
                );

                long commission =
                        (amount * id(application, "rate_bps") + 5000) / 10000;

                return update(
                        c,
                        "INSERT INTO conversions(" +
                                "application_id,order_ref,amount_kopecks,commission_kopecks" +
                                ") VALUES(?,?,?,?)",
                        applicationId,
                        order,
                        amount,
                        commission
                );
            });
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState())) {
                throw new Invalid("Номер заказа уже используется");
            }
            throw e;
        }
    }

    List<Map<String, Object>> conversions(User user)
            throws SQLException {

        return scoped(
                user,
                "SELECT x.id,x.order_ref,x.application_id," +
                        "x.amount_kopecks,x.commission_kopecks,x.payout_id " +
                        "FROM conversions x JOIN applications a ON a.id=x.application_id"
        );
    }

    List<Map<String, Object>> payouts(User user)
            throws SQLException {

        return scoped(
                user,
                "SELECT x.id,x.application_id,x.amount_kopecks," +
                        "x.status,x.paid_at " +
                        "FROM payouts x JOIN applications a ON a.id=x.application_id"
        );
    }

    private List<Map<String, Object>> scoped(
            User user,
            String sql
    ) throws SQLException {

        return db.read(c ->
                user.role().equals("manager")
                        ? rows(c, sql + " ORDER BY x.id DESC")
                        : rows(
                        c,
                        sql + " WHERE a.streamer_id=? ORDER BY x.id DESC",
                        user.id()
                )
        );
    }

    void payout(Map<String, String> data) throws SQLException {
        long application = number(data, "id");

        db.write(c -> {
            var partner = first(
                    c,
                    "SELECT status FROM applications WHERE id=? FOR UPDATE",
                    application
            );

            need(
                    partner != null &&
                            partner.get("status").equals("approved"),
                    "Укажите ID одобренной заявки"
            );

            long amount = id(
                    first(
                            c,
                            "SELECT COALESCE(SUM(commission_kopecks),0) total " +
                                    "FROM conversions " +
                                    "WHERE application_id=? AND payout_id IS NULL",
                            application
                    ),
                    "total"
            );

            need(amount > 0, "Нет начислений для выплаты");

            long payout = insert(
                    c,
                    "INSERT INTO payouts(application_id,amount_kopecks) VALUES(?,?)",
                    application,
                    amount
            );

            return update(
                    c,
                    "UPDATE conversions SET payout_id=? " +
                            "WHERE application_id=? AND payout_id IS NULL",
                    payout,
                    application
            );
        });
    }

    void paid(Map<String, String> data) throws SQLException {
        long payout = number(data, "id");

        db.write(c -> {
            need(
                    first(c, "SELECT id FROM payouts WHERE id=?", payout) != null,
                    "Выплата не найдена"
            );

            return update(
                    c,
                    "UPDATE payouts SET status='paid',paid_at=CURRENT_TIMESTAMP " +
                            "WHERE id=? AND status='pending'",
                    payout
            );
        });
    }

    List<Map<String, Object>> report(User user)
            throws SQLException {

        String sql = """
            SELECT a.id, p.title, u.username,
                (SELECT COUNT(*) FROM conversions c
                    WHERE c.application_id=a.id) orders,
                (SELECT COALESCE(SUM(c.amount_kopecks),0)
                    FROM conversions c
                    WHERE c.application_id=a.id) revenue_kopecks,
                (SELECT COALESCE(SUM(c.commission_kopecks),0)
                    FROM conversions c
                    WHERE c.application_id=a.id) commission_kopecks,
                (SELECT COALESCE(SUM(c.commission_kopecks),0)
                    FROM conversions c
                    WHERE c.application_id=a.id AND c.payout_id IS NULL) open_kopecks,
                (SELECT COALESCE(SUM(y.amount_kopecks),0)
                    FROM payouts y
                    WHERE y.application_id=a.id AND y.status='pending') pending_kopecks,
                (SELECT COALESCE(SUM(y.amount_kopecks),0)
                    FROM payouts y
                    WHERE y.application_id=a.id AND y.status='paid') paid_kopecks
            FROM applications a
            JOIN programs p ON p.id=a.program_id
            JOIN users u ON u.id=a.streamer_id
            WHERE a.status='approved'
            """;

        return db.read(c ->
                user.role().equals("manager")
                        ? rows(c, sql + " ORDER BY a.id")
                        : rows(
                        c,
                        sql + " AND a.streamer_id=? ORDER BY a.id",
                        user.id()
                )
        );
    }
}
