package io.github.katehok.shortener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.katehok.shortener.http.Json;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppTest {

    @TempDir
    Path dir;

    private final HttpClient client = HttpClient.newHttpClient();

    private Map<String, String> env() {
        return Map.of("PORT", "0", "DATA_DIR", dir.toString(), "BASE_URL", "https://s.example");
    }

    private HttpResponse<String> send(App app, String method, String path, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + app.getPort() + path))
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body))
                .build();
        return client.send(req, BodyHandlers.ofString());
    }

    @Test
    void servesHealthOnRandomPort() throws Exception {
        try (App app = App.start(env())) {
            assertTrue(app.getPort() > 0);
            HttpResponse<String> res = send(app, "GET", "/health", null);
            assertEquals(200, res.statusCode());
            assertEquals("{\"status\":\"UP\"}", res.body());
        }
    }

    @Test
    void keepsLinksAfterRestart() throws Exception {
        String code;
        try (App app = App.start(env())) {
            HttpResponse<String> res = send(app, "POST", "/api/v1/links", "{\"url\":\"https://example.com\"}");
            assertEquals(201, res.statusCode());
            Map<String, Object> body = Json.parseObject(res.body());
            code = (String) body.get("code");
            assertEquals("https://s.example/" + code, body.get("shortUrl"));
        }
        assertTrue(Files.readString(dir.resolve("links.tsv")).contains(code));
        try (App app = App.start(env())) {
            HttpResponse<String> res = send(app, "GET", "/" + code, null);
            assertEquals(302, res.statusCode());
            assertEquals("https://example.com", res.headers().firstValue("Location").orElseThrow());
        }
    }

    @Test
    void failsOnBadConfig() {
        assertThrows(IllegalArgumentException.class, () -> App.start(Map.of("PORT", "x")));
    }

    @Test
    void failsWhenDataDirIsFile() throws IOException {
        Path file = Files.writeString(dir.resolve("file"), "x");
        assertThrows(IOException.class, () -> App.start(Map.of("PORT", "0", "DATA_DIR", file.toString())));
    }

    @Test
    void failsOnBrokenDataFile() throws IOException {
        Files.writeString(dir.resolve("links.tsv"), "broken\n");
        assertThrows(IOException.class, () -> App.start(env()));
    }
}
