package com.freeplm;

import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 模擬瀏覽器：保存 Cookie，並在寫入請求附上 CSRF 標頭。 */
public class ApiClient {

    public record Response(int status, JsonNode body, MockHttpServletResponse raw) {
        public String code() {
            return body == null ? null : body.path("code").asString(null);
        }
    }

    public final Map<String, Cookie> cookies = new LinkedHashMap<>();
    private final MockMvc mvc;
    private final JsonMapper json;

    ApiClient(MockMvc mvc, JsonMapper json) {
        this.mvc = mvc;
        this.json = json;
    }

    public Response get(String uri) {
        return send(HttpMethod.GET, uri, null);
    }

    public Response post(String uri, Object body) {
        return send(HttpMethod.POST, uri, body);
    }

    public Response put(String uri, Object body) {
        return send(HttpMethod.PUT, uri, body);
    }

    public Response upload(String uri, String fileName, byte[] content) {
        if (!cookies.containsKey("XSRF-TOKEN")) {
            get("/api/auth/me");
        }
        return perform(MockMvcRequestBuilders.multipart(URI.create(uri))
                .file(new MockMultipartFile("file", fileName, "application/octet-stream", content)), HttpMethod.POST, uri, null, true);
    }

    public Response login(String username, String password) {
        return post("/api/auth/login", Map.of("username", username, "password", password));
    }

    public Response send(HttpMethod method, String uri, Object body) {
        if (method != HttpMethod.GET && !cookies.containsKey("XSRF-TOKEN")) {
            get("/api/auth/me");
        }
        return exchange(method, uri, body, true);
    }

    public Response exchange(HttpMethod method, String uri, Object body, boolean csrfHeader) {
        return perform(MockMvcRequestBuilders.request(method, URI.create(uri)), method, uri, body, csrfHeader);
    }

    private Response perform(AbstractMockHttpServletRequestBuilder<?> request, HttpMethod method, String uri, Object body,
            boolean csrfHeader) {
        try {
            if (!cookies.isEmpty()) {
                request.cookie(cookies.values().toArray(Cookie[]::new));
            }
            if (csrfHeader && method != HttpMethod.GET && cookies.containsKey("XSRF-TOKEN")) {
                request.header("X-XSRF-TOKEN", cookies.get("XSRF-TOKEN").getValue());
            }
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
            }
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            for (Cookie c : response.getCookies()) {
                if (c.getMaxAge() == 0) {
                    cookies.remove(c.getName());
                } else {
                    cookies.put(c.getName(), c);
                }
            }
            String text = response.getContentAsString(StandardCharsets.UTF_8);
            boolean isJson = response.getContentType() != null && response.getContentType().contains("json");
            return new Response(response.getStatus(), isJson && !text.isEmpty() ? json.readTree(text) : null, response);
        } catch (Exception e) {
            throw new IllegalStateException(method + " " + uri, e);
        }
    }
}
