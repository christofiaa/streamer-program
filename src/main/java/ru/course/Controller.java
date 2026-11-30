package ru.course;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import static ru.course.Accounts.*;

final class Controller implements HttpHandler {
    private final Accounts accounts;
    private final Partners partners;

    Controller(Accounts accounts, Database db) {
        this.accounts = accounts;
        partners = new Partners(db);
    }

    @Override public void handle(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        User user = null;
        try {
            String host = "127.0.0.1:" + x.getLocalAddress().getPort();
            String origin = x.getRequestHeaders().getFirst("Origin");
            if (!host.equals(x.getRequestHeaders().getFirst("Host")) ||
                (origin != null && !origin.equals("http://" + host))) {
                send(x,403,"text/plain","Недопустимый источник запроса");
                return;
            }
            String method = x.getRequestMethod();
            user = accounts.identify(cookie(x));
            if (method.equals("GET")) {
                if (path.equals("/style.css")) {
                    send(x,200,"text/css",Database.resource("/style.css"));
                } else if (path.equals("/health")) {
                    send(x,200,"text/plain","OK");
                } else {
                    get(x,path,user);
                }
            } else if (method.equals("POST")) {
                post(x,path,user,form(x));
            } else {
                send(x,405,"text/plain","Метод не поддерживается");
            }
        } catch (Invalid e) {
            send(x,400,"text/html",Views.page("Проверьте данные",user,
                "<p class='alert'>"+Views.escape(e.getMessage())+"</p><a href='"+
                Views.escape(returnPath(path))+"'>Вернуться</a>"));
        } catch (SQLException e) {
            e.printStackTrace();
            send(x,500,"text/html",Views.page("Ошибка",user,"<p>Не удалось выполнить операцию.</p>"));
        } finally { x.close(); }
    }

    private void get(HttpExchange x,String path,User user) throws IOException, SQLException {
        String title;
        String content;
        switch (path) {
            case "/" -> {
                title = "Партнёрские программы стримеров";
                content = "<p class='lead'>Кабинет для работы с партнёрскими программами.</p>";
            }
            case "/register" -> { title = "Регистрация стримера"; content = Views.registration(); }
            case "/registered" -> {
                title = "Аккаунт создан";
                content = "<p>Регистрация завершена.</p>";
            }
            case "/login" -> {
                title = "Вход";
                content = Views.form("/login","Войти",
                    Views.input("логин","Логин","text")+Views.input("пароль","Пароль","password"));
            }
            case "/profile" -> {
                if (!authorized(x,user,null)) return;
                title = "Кабинет";
                content = "<p>Вы вошли как <strong>"+Views.escape(user.name())+"</strong>.</p>";
            }
            case "/programs", "/applications" -> {
                if (!authorized(x,user,null)) return;
                boolean manager = user.role().equals("manager");
                if (path.equals("/programs")) {
                    title = "Программы";
                    content = Views.programs(partners.programs(user),manager);
                } else {
                    title = "Заявки";
                    content = Views.applications(partners.applications(user),manager);
                }
            }
            case "/conversions", "/payouts", "/report" -> {
                if (!authorized(x,user,null)) return;
                boolean manager = user.role().equals("manager");
                switch (path) {
                    case "/conversions" -> {
                        title = "Конверсии";
                        content = Views.conversions(partners.conversions(user), manager);
                    }
                    case "/payouts" -> {
                        title = "Выплаты";
                        content = Views.payouts(partners.payouts(user), manager);
                    }
                    default -> {
                        title = "Отчёт";
                        content = Views.report(partners.report(user));
                    }
                }
            }
            case "/report/export" -> {
                if (!authorized(x,user,null)) return;
                String csv = Views.reportCsv(partners.report(user));
                x.getResponseHeaders().set("Content-Disposition","attachment; filename=partner-report.csv");
                send(x,200,"text/csv",csv);
                return;
            }
            default -> {
                send(x,404,"text/html",Views.page("Страница не найдена",user,"<a href='/'>На главную</a>"));
                return;
            }
        }
        send(x,200,"text/html",Views.page(title,user,content));
    }

    private void post(HttpExchange x,String path,User user,Map<String,String> data) throws IOException, SQLException {
        String target;
        switch (path) {
            case "/register" -> {
                accounts.register(data,"streamer");
                target = "/registered";
                target = "/login";
            }
            case "/login" -> {
                String token = accounts.login(data);
                x.getResponseHeaders().add("Set-Cookie","sid="+token+"; Path=/; HttpOnly; SameSite=Strict; Max-Age=28800");
                target = "/profile";
            }
            case "/logout" -> {
                accounts.logout(cookie(x));
                x.getResponseHeaders().add("Set-Cookie","sid=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0");
                target = "/login";
            }
            case "/programs/create", "/programs/change", "/applications/review" -> {
                if (!authorized(x,user,"manager")) return;
                if (path.endsWith("/create")) partners.create(data);
                else if (path.endsWith("/change")) partners.change(data);
                else partners.review(data);
                target = returnPath(path);
            }
            case "/applications/apply" -> {
                if (!authorized(x,user,"streamer")) return;
                partners.apply(user,data);
                target = "/applications";
            }
            case "/conversions/create", "/payouts/create", "/payouts/paid" -> {
                if (!authorized(x,user,"manager")) return;
                switch (path) {
                    case "/conversions/create" -> partners.convert(data);
                    case "/payouts/create" -> partners.payout(data);
                    default -> partners.paid(data);
                }
                target = returnPath(path);
            }
            default -> { send(x,404,"text/plain","Маршрут не найден"); return; }
        }
        redirect(x,target);
    }

    private static String returnPath(String path) {
        int slash = path.indexOf('/',1);
        return slash < 0 ? path : path.substring(0,slash);
    }

    private static boolean authorized(HttpExchange x,User user,String role) throws IOException {
        if (user == null) {
            redirect(x,"/login");
            return false;
        }
        if (role != null && !role.equals(user.role())) {
            send(x,403,"text/html",Views.page("Доступ ограничен",user,"<p>Операция недоступна для вашей роли.</p>"));
            return false;
        }
        return true;
    }

    private static String cookie(HttpExchange x) {
        for (String part : x.getRequestHeaders().getFirst("Cookie") == null ? new String[0]
                : x.getRequestHeaders().getFirst("Cookie").split(";")) {
            String value = part.strip();
            if (value.startsWith("sid=")) return value.substring(4);
        }
        return "";
    }

    private static Map<String,String> form(HttpExchange x) throws IOException {
        String type = x.getRequestHeaders().getFirst("Content-Type");
        need(type != null && type.split(";",2)[0].equalsIgnoreCase("application/x-www-form-urlencoded"),
            "Ожидается отправка HTML-формы");
        byte[] bytes = x.getRequestBody().readNBytes(16385);
        need(bytes.length <= 16384,"Форма слишком велика");
        Map<String,String> form = new HashMap<>();
        try {
            for (String item : new String(bytes,StandardCharsets.UTF_8).split("&")) {
                String[] fields = item.split("=",2);
                if (fields.length == 2) form.put(URLDecoder.decode(fields[0],StandardCharsets.UTF_8),
                    URLDecoder.decode(fields[1],StandardCharsets.UTF_8));
            }
        } catch (IllegalArgumentException e) { throw new Invalid("Некорректная форма"); }
        return form;
    }

    private static void redirect(HttpExchange x,String target) throws IOException {
        x.getResponseHeaders().set("Location",target);
        x.getResponseHeaders().set("Cache-Control","no-store");
        x.sendResponseHeaders(303,-1);
    }

    private static void send(HttpExchange x,int status,String type,String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        var headers = x.getResponseHeaders();
        headers.set("Content-Type",type+"; charset=utf-8");
        headers.set("Cache-Control","no-store");
        headers.set("X-Content-Type-Options","nosniff");
        headers.set("Content-Security-Policy","default-src 'none'; style-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'");
        x.sendResponseHeaders(status,bytes.length);
        x.getResponseBody().write(bytes);
    }
}
