package com.freeplm.demo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 以一個示範帳號呼叫系統的 API，權限與檢查都和使用者操作畫面時相同。 */
final class DemoClient {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private final String base;
    private final JsonMapper json;
    private final Map<String, String> cookies = new TreeMap<>();

    DemoClient(String base, JsonMapper json, String username, String password) {
        this.base = base;
        this.json = json;
        post("/auth/login", Map.of("username", username, "password", password));
    }

    JsonNode get(String path) {
        return call("GET", path, null, null);
    }

    JsonNode post(String path, Object body) {
        return call("POST", path, "application/json", json.writeValueAsBytes(body));
    }

    JsonNode post(String path) {
        return call("POST", path, null, null);
    }

    JsonNode put(String path, Object body) {
        return call("PUT", path, "application/json", json.writeValueAsBytes(body));
    }

    JsonNode put(String path) {
        return call("PUT", path, null, null);
    }

    JsonNode upload(String path, String fileName, byte[] file) {
        String boundary = UUID.randomUUID().toString();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.writeBytes(file);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return call("POST", path, "multipart/form-data; boundary=" + boundary, body.toByteArray());
    }

    private JsonNode call(String method, String path, String contentType, byte[] body) {
        HttpResponse<byte[]> response = send(method, path, contentType, body);
        // 第一次寫入時還沒有 CSRF 權杖，取得後再送一次
        if (response.statusCode() == 403 && parse(response).path("code").asString("").equals("csrf_invalid")) {
            response = send(method, path, contentType, body);
        }
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException(method + " " + path + " " + response.statusCode() + " "
                    + new String(response.body(), StandardCharsets.UTF_8));
        }
        return parse(response);
    }

    private JsonNode parse(HttpResponse<byte[]> response) {
        return response.body().length == 0 ? json.nullNode() : json.readTree(response.body());
    }

    private HttpResponse<byte[]> send(String method, String path, String contentType, byte[] body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30))
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofByteArray(body));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        if (!cookies.isEmpty()) {
            request.header("Cookie", cookies.entrySet().stream().map(c -> c.getKey() + "=" + c.getValue()).collect(Collectors.joining("; ")));
        }
        if (cookies.containsKey("XSRF-TOKEN")) {
            request.header("X-XSRF-TOKEN", URLDecoder.decode(cookies.get("XSRF-TOKEN"), StandardCharsets.UTF_8));
        }
        try {
            HttpResponse<byte[]> response = HTTP.send(request.build(), BodyHandlers.ofByteArray());
            for (String header : response.headers().allValues("Set-Cookie")) {
                HttpCookie.parse(header).forEach(c -> cookies.put(c.getName(), c.getValue()));
            }
            return response;
        } catch (IOException e) {
            throw new IllegalStateException(method + " " + path, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
