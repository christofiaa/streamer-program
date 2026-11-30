package ru.course;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Executors;

public final class Main {
    public static void main(String[] args) throws Exception {
        String path = System.getProperty("partners.db","data/partners");
        Database db = new Database(Path.of(path));
        Accounts accounts = new Accounts(db);
        if (args.length == 2 && args[0].equals("--manager")) {
            String password = System.getenv("PARTNERS_MANAGER_PASSWORD");
            Accounts.need(password != null,"Задайте переменную PARTNERS_MANAGER_PASSWORD");
            accounts.register(Map.of("логин",args[1],"пароль",password),"manager");
            System.out.println("Менеджер создан.");
            return;
        }
        boolean demo = args.length > 0 && args[0].equals("--demo");
        int portIndex = demo ? 1 : 0;
        if (args.length > portIndex + 1) {
            throw new IllegalArgumentException("Использование: [--demo] [порт] или --manager логин");
        }
        int port = args.length == portIndex ? 0 : Integer.parseInt(args[portIndex]);
        if (demo) prepareDemoManager(db, accounts);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1",port),0);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.createContext("/",new Controller(accounts,db));
        server.start();
        System.out.println("http://127.0.0.1:"+server.getAddress().getPort()+"/");
    }

    static void prepareDemoManager(Database db, Accounts accounts) throws java.sql.SQLException {
        var user = db.read(c -> Database.first(c, "SELECT role FROM users WHERE username=?", "demo_manager"));
        if (user == null) {
            accounts.register(Map.of("логин", "demo_manager", "пароль", "DemoManager2026!"), "manager");
            System.out.println("Демо-менеджер создан: demo_manager");
        } else if (!"manager".equals(user.get("role"))) {
            System.err.println("Логин demo_manager занят стримером. Для менеджера выберите другой логин.");
        } else {
            System.out.println("Демо-менеджер уже существует. Используйте его текущий пароль.");
        }
    }
}
