package ru.course;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;

final class Views {
    static String escape(Object value) {
        return value == null ? "—" : value.toString().replace("&","&amp;").replace("<","&lt;")
            .replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");
    }

    static String page(String title,Accounts.User user,String content) {
        String nav = "<a href='/'>Главная</a><a href='/register'>Регистрация</a>";
        if (user == null) nav += "<a href='/login'>Вход</a>";
        else {
            nav = "<a href='/'>Главная</a><a href='/profile'>Кабинет</a>";
            nav += "<a href='/programs'>Программы</a><a href='/applications'>Заявки</a>";
            nav += "<a href='/conversions'>Конверсии</a><a href='/payouts'>Выплаты</a><a href='/report'>Отчёт</a>";
            nav += form("/logout","Выйти","");
        }
        return """
            <!doctype html>
            <html lang="ru"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>%s · Партнёрские программы</title>
            <link rel="stylesheet" href="/style.css"></head>
            <body><header><nav aria-label="Основная навигация">%s</nav></header>
            <main><h1>%s</h1>%s</main></body></html>
            """.formatted(escape(title),nav,escape(title),content);
    }

    static String input(String name,String label,String type) {
        return "<label>"+escape(label)+"<input required name='"+escape(name)+"' type='"+type+"'></label>";
    }

    static String form(String path,String button,String fields) {
        return "<form method='post' action='"+path+"'>"+fields+"<button>"+escape(button)+"</button></form>";
    }

    static String registration() {
        return form("/register","Зарегистрироваться",input("логин","Логин","text")
            +input("пароль","Пароль (от 10 символов)","password")+input("канал","HTTPS-ссылка на канал","url"));
    }

    static String hidden(String name,Object value) {
        return "<input type='hidden' name='"+escape(name)+"' value='"+escape(value)+"'>";
    }

    static String action(String path,String label,Object id,String status) {
        return form(path,label,hidden("id",id)+(status == null ? "" : hidden("status",status)));
    }

    static String programs(List<Map<String,Object>> rows,boolean manager) {
        String create = manager ? form("/programs/create","Создать программу",
            input("название","Название","text")+input("условия","Условия","text")+input("процент","Комиссия, %","text")) : "";
        return create+table(rows,row -> {
            Object id = row.get("id");
            if (!manager) return action("/applications/apply","Подать заявку",id,null);
            return switch (row.get("status").toString()) {
                case "draft" -> action("/programs/change","Активировать",id,"active");
                case "active" -> action("/programs/change","Закрыть",id,"closed");
                default -> "";
            };
        });
    }

    static String applications(List<Map<String,Object>> rows,boolean manager) {
        return table(rows,manager ? row -> row.get("status").equals("pending")
            ? action("/applications/review","Одобрить",row.get("id"),"approved")
            + action("/applications/review","Отклонить",row.get("id"),"rejected") : "" : null);
    }

    private static final List<String> REPORT_COLUMNS = List.of("id", "title", "username", "orders",
        "revenue_kopecks", "commission_kopecks", "open_kopecks", "pending_kopecks", "paid_kopecks");

    static String report(List<Map<String,Object>> rows) {
        return "<p><a href='/report/export'>Скачать CSV</a></p>" + table(rows,null);
    }

    static String reportCsv(List<Map<String,Object>> rows) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append(String.join(";", REPORT_COLUMNS.stream().map(Views::label).map(Views::csvCell).toList()));
        csv.append("\r\n");
        for (var row : rows) {
            StringJoiner line = new StringJoiner(";");
            for (String key : REPORT_COLUMNS) {
                Object value = row.get(key);
                String text = value == null ? "" : value.toString();
                if (key.endsWith("_kopecks") && value instanceof Number number) {
                    text = BigDecimal.valueOf(number.longValue(),2).toPlainString().replace('.',',');
                } else if (value instanceof String && !text.isEmpty()
                        && (text.stripLeading().matches("(?s)^[=+@-].*")
                            || "\t\r\n".indexOf(text.charAt(0)) >= 0)) {
                    // Keep user-supplied values as text in spreadsheet applications.
                    text = "'" + text;
                }
                line.add(csvCell(text));
            }
            csv.append(line).append("\r\n");
        }
        return csv.toString();
    }

    private static String csvCell(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    static String table(List<Map<String,Object>> rows,Function<Map<String,Object>,String> operations) {
        if (rows.isEmpty()) return "<p>Записей пока нет.</p>";
        var keys = rows.get(0).keySet();
        StringBuilder html = new StringBuilder("<div class='table-wrap'><table><thead><tr>");
        for (String key : keys) html.append("<th scope='col'>").append(label(key)).append("</th>");
        if (operations != null) html.append("<th scope='col'>Действия</th>");
        html.append("</tr></thead><tbody>");
        for (var row : rows) {
            html.append("<tr>");
            for (String key : keys) html.append("<td>").append(display(key,row.get(key))).append("</td>");
            if (operations != null) html.append("<td class='actions'>").append(operations.apply(row)).append("</td>");
            html.append("</tr>");
        }
        return html.append("</tbody></table></div>").toString();
    }

    private static String label(String key) {
        return switch (key) {
            case "id" -> "ID"; case "title" -> "Название"; case "description" -> "Условия";
            case "rate_bps" -> "Комиссия, %"; case "status" -> "Статус";
            case "username" -> "Стример"; case "promo_code" -> "Промокод";
            case "application_id" -> "ID заявки"; case "order_ref" -> "Номер заказа";
            case "payout_id" -> "ID выплаты"; case "paid_at" -> "Оплачено";
            case "amount_kopecks" -> "Сумма, ₽"; case "orders" -> "Заказы";
            case "revenue_kopecks" -> "Выручка, ₽"; case "commission_kopecks" -> "Начислено, ₽";
            case "open_kopecks" -> "К выплате, ₽"; case "pending_kopecks" -> "В обработке, ₽";
            case "paid_kopecks" -> "Выплачено, ₽";
            default -> escape(key);
        };
    }

    private static String display(String key,Object value) {
        if (value == null) return "—";
        if (key.equals("rate_bps") || key.endsWith("_kopecks")) {
            return BigDecimal.valueOf(((Number)value).longValue(),2).toPlainString().replace('.',',');
        }
        if (key.equals("status")) return switch (value.toString()) {
            case "draft" -> "Черновик"; case "active" -> "Активна"; case "closed" -> "Закрыта";
            case "pending" -> "Ожидает"; case "approved" -> "Одобрена"; case "rejected" -> "Отклонена";
            case "paid" -> "Выплачено"; default -> escape(value);
        };
        return escape(value);
    }

    static String conversions(List<Map<String,Object>> rows,boolean manager) {
        return (manager ? form("/conversions/create","Записать заказ",
            input("промокод","Промокод","text")+input("заказ","Номер заказа","text")
            +input("сумма","Сумма, копейки","number")) : "")+table(rows,null);
    }

    static String payouts(List<Map<String,Object>> rows,boolean manager) {
        return (manager ? form("/payouts/create","Сформировать выплату",input("id","ID заявки","number")) : "")
            +table(rows,manager ? row -> row.get("status").equals("pending")
                ? action("/payouts/paid","Отметить оплаченной",row.get("id"),null) : "" : null);
    }
}
