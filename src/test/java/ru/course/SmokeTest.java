package ru.course;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

public final class SmokeTest {
    private final HttpClient client = HttpClient.newHttpClient();
    private final String url;
    private String manager;
    private String streamer;

    private SmokeTest(String url) { this.url = url; }

    private HttpResponse<String> request(String path, String session, Map<String,String> data, int expected)
        throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url+path));
        if (session != null) request.header("Cookie",session);
        if (data != null) {
            String body = data.entrySet().stream().map(e -> encode(e.getKey())+"="+encode(e.getValue()))
                .collect(Collectors.joining("&"));
            request.header("Content-Type","application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        }
        var result = client.send(request.build(),HttpResponse.BodyHandlers.ofString());
        if (result.statusCode() != expected) throw new AssertionError(path+": "+result.statusCode()+" "+result.body());
        return result;
    }

    private static String encode(String input) { return URLEncoder.encode(input,StandardCharsets.UTF_8); }

    private String login(String user,String password) throws Exception {
        return request("/login",null,Map.of("логин",user,"пароль",password),303)
            .headers().firstValue("Set-Cookie").orElseThrow().split(";",2)[0];
    }

    private void run(Database db) throws Exception {
        request("/",null,null,200);
        request("/profile",null,null,303);
        var registration = Map.of("логин","stream_alice","пароль","StreamDemo2026!","канал","https://example.org/alice");
        request("/register",null,registration,303);
        request("/register",null,registration,400);
        streamer = login("stream_alice","StreamDemo2026!");
        manager = login("demo_manager","DemoManager2026!");
        var campaign = Map.of("название","Тестовая программа","условия","Заказы по коду","процент","12.5");
        request("/programs/create",streamer,campaign,403);
        request("/programs/create",manager,campaign,303);
        String programId = db.read(c -> Database.first(c,"SELECT id FROM programs").get("id").toString());
        request("/programs/change",manager,Map.of("id",programId,"status","active"),303);
        request("/applications/apply",streamer,Map.of("id",programId),303);
        request("/applications/apply",streamer,Map.of("id",programId),400);
        String application = db.read(c -> Database.first(c,"SELECT id FROM applications").get("id").toString());
        request("/applications/review",manager,Map.of("id",application,"status","approved"),303);
        String code = db.read(c -> Database.first(c,"SELECT promo_code FROM applications").get("promo_code").toString());
        var order = Map.of("заказ","ORDER-42","сумма","24900","промокод",code);
        request("/conversions/create",manager,order,303);
        request("/conversions/create",manager,order,303);
        request("/payouts/create",manager,Map.of("id",application),303);
        request("/payouts/create",manager,Map.of("id",application),400);
        String payout = db.read(c -> Database.first(c,"SELECT id FROM payouts").get("id").toString());
        request("/payouts/paid",manager,Map.of("id",payout),303);
        var totals = db.read(c -> Database.first(c,"SELECT amount_kopecks,status FROM payouts"));
        if (Database.id(totals,"amount_kopecks") != 3113 || !"paid".equals(totals.get("status")))
            throw new AssertionError(totals);
        if (!request("/report",streamer,null,200).body().contains("31,13")) throw new AssertionError("Нет суммы в отчёте");
        request("/report/export",null,null,303);
        var export = request("/report/export",streamer,null,200);
        if (!export.headers().firstValue("Content-Disposition").orElse("").contains("partner-report.csv")
                || !export.headers().firstValue("Content-Type").orElse("").startsWith("text/csv")
                || !export.body().startsWith("\uFEFF")
                || !export.body().contains("\"stream_alice\"")
                || !export.body().endsWith("\"31,13\"\r\n"))
            throw new AssertionError("Неверный формат или сумма CSV");
        request("/register",null,Map.of("логин","stream_bob","пароль","StreamDemo2026!",
            "канал","https://example.org/bob"),303);
        String other = login("stream_bob","StreamDemo2026!");
        if (request("/report/export",other,null,200).body().lines().count() != 1)
            throw new AssertionError("В выгрузке стримера обнаружены чужие данные");
        if (!request("/report/export",manager,null,200).body().contains("\"stream_alice\""))
            throw new AssertionError("В выгрузке менеджера пропущены данные");
        request("/logout",streamer,Map.of(),303);
        request("/profile",streamer,null,303);
    }

    public static void main(String[] args) throws Exception {
        Path temp = Files.createTempDirectory("partners-test-");
        Database db = new Database(temp.resolve("partners"));
        Accounts accounts = new Accounts(db);
        accounts.register(Map.of("логин","demo_manager","пароль","DemoManager2026!"),"manager");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",new Controller(accounts,db));
        server.start();
        try {
            new SmokeTest("http://127.0.0.1:"+server.getAddress().getPort()).run(db);
            System.out.println("Проверка пройдена: регистрация, права, заказы, выплата и выход.");
        } finally {
            server.stop(0);
            try (var paths = Files.walk(temp)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}
