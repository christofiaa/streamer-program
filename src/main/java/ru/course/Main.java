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
        int port = args.length == 0 ? 0 : Integer.parseInt(args[0]);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1",port),0);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.createContext("/",new Controller(accounts,db));
        server.start();
        System.out.println("http://127.0.0.1:"+server.getAddress().getPort()+"/");
    }
}
