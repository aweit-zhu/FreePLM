package com.freeplm.integration;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** 測試用的外部程式。每個路徑可以設定不同的回應，並保留收到的請求。 */
public final class ProgramServer {

    /** 傳回要回覆的內容；number 為這個路徑收到的第幾個請求。 */
    public interface Handler {
        Reply reply(int number) throws Exception;
    }

    public record Reply(int status, String body, Map<String, String> headers) {
        public static Reply ok(String body) {
            return new Reply(200, body, Map.of());
        }
    }

    public record Received(byte[] body, String timestamp, String signature) {
        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private static final Map<String, Handler> HANDLERS = new ConcurrentHashMap<>();
    private static final Map<String, List<Received>> RECEIVED = new ConcurrentHashMap<>();
    private static final HttpServer SERVER = start();

    private ProgramServer() {
    }

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            server.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r);
                t.setDaemon(true);
                return t;
            }));
            server.createContext("/", x -> {
                String path = x.getRequestURI().getPath();
                List<Received> received = received(path);
                Reply reply;
                try {
                    byte[] body = x.getRequestBody().readAllBytes();
                    synchronized (received) {
                        received.add(new Received(body, x.getRequestHeaders().getFirst(Signatures.TIMESTAMP),
                                x.getRequestHeaders().getFirst(Signatures.SIGNATURE)));
                    }
                    reply = HANDLERS.get(path).reply(received.size());
                } catch (Exception e) {
                    reply = new Reply(500, "", Map.of());
                }
                byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
                reply.headers().forEach(x.getResponseHeaders()::set);
                try (x) {
                    x.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
                    x.getResponseBody().write(body);
                } catch (IOException e) {
                    // 對方逾時後已中斷連線
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String host() {
        return "127.0.0.1:" + SERVER.getAddress().getPort();
    }

    /** 設定一個路徑的回應，並傳回完整網址。 */
    public static String serve(String path, Handler handler) {
        HANDLERS.put(path, handler);
        return "http://" + host() + path;
    }

    public static List<Received> received(String path) {
        return RECEIVED.computeIfAbsent(path, p -> new CopyOnWriteArrayList<>());
    }
}
