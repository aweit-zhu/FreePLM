package com.freeplm.demo;

import com.freeplm.integration.Signatures;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 示範用的外部程式「成本試算」。只接受本機連線，並以簽章確認來自 FreePLM，和實際的外部程式使用相同的約定。
 * 有庫存需要重工或報廢時要求加簽，其餘通過。
 */
@Component
@Profile("demo")
class DemoProgram implements DisposableBean {

    static final String SECRET = "demo-program-shared-secret";
    private static final int COST_PER_ITEM = 800;
    private static final int COST_OF_STOCK = 12_000;

    private final JsonMapper json;
    private final HttpServer server;

    DemoProgram(JsonMapper json, @Value("${freeplm.demo.program-port}") int port) throws IOException {
        this.json = json;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0);
        server.createContext("/cost", this::handle);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/cost";
    }

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            byte[] body = x.getRequestBody().readAllBytes();
            String timestamp = x.getRequestHeaders().getFirst(Signatures.TIMESTAMP);
            String signature = x.getRequestHeaders().getFirst(Signatures.SIGNATURE);
            if (timestamp == null || signature == null || !MessageDigest.isEqual(
                    Signatures.sign(SECRET, timestamp, body).getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8))) {
                x.sendResponseHeaders(401, -1);
                return;
            }
            byte[] reply = json.writeValueAsBytes(estimate(json.readTree(body).path("items")));
            x.getResponseHeaders().set("Content-Type", "application/json");
            x.sendResponseHeaders(200, reply.length);
            x.getResponseBody().write(reply);
        }
    }

    private static Map<String, Object> estimate(JsonNode items) {
        boolean stock = items.valueStream().map(i -> i.path("stockDisposition").asString(""))
                .anyMatch(s -> s.equals("REWORK") || s.equals("SCRAP"));
        int cost = items.size() * COST_PER_ITEM + (stock ? COST_OF_STOCK : 0);
        return Map.of("result", stock ? "ADD_APPROVAL" : "PASS",
                "message", String.format("變更成本估計 %,d 元", cost) + (stock ? "，含庫存處理費用，需要產品經理確認" : ""),
                "outputs", Map.of("cost", cost));
    }

    @Override
    public void destroy() {
        server.stop(0);
    }
}
