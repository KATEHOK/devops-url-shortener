package io.github.katehok.shortener.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.katehok.shortener.MutableClock;
import io.github.katehok.shortener.core.LinkService;
import io.github.katehok.shortener.core.Settings;
import io.github.katehok.shortener.infra.MemoryLinkRepository;
import io.github.katehok.shortener.infra.MemoryNoticeStore;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RouterTest {

    private static final String URL = "https://www.baeldung.com/java-9-http-client";
    private static final String ALICE = "2dbd2a64-a20c-44e8-acb1-2f6f2d07e7fe";
    private static final String BOB = "e411ac84-2fe6-46b4-99fb-53ab1189d672";
    private static final Settings SETTINGS = new Settings(Duration.ofDays(1), 10, 1000, 2048, 10);

    private final MutableClock clock = new MutableClock();
    private final HttpClient client = HttpClient.newHttpClient();
    private final Iterator<String> codes = List.of("abc1234", "def5678", "ghi9012").iterator();
    private HttpServer server;
    private String base;

    private record Res(int status, Map<String, Object> body, HttpResponse<String> raw) {
    }

    @BeforeEach
    void start() throws IOException {
        NoticeBox notices = new NoticeBox("https://s.example/", new MemoryNoticeStore());
        LinkService service = new LinkService(new MemoryLinkRepository(), codes::next, notices, clock, SETTINGS);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", new Router(service, notices, "", clock));
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        client.close();
    }

    private Res send(String method, String path, String user, String body) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(base + path))
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
        if (user != null) req.header(Router.USER_HEADER, user);
        HttpResponse<String> res = client.send(req.build(), BodyHandlers.ofString());
        Map<String, Object> json = res.body().isEmpty() ? Map.of() : Json.parseObject(res.body());
        return new Res(res.statusCode(), json, res);
    }

    private Res create(String user, String body) throws Exception {
        return send("POST", Router.LINKS, user, body);
    }

    private void assertError(Res res, int status, String txt) {
        assertEquals(status, res.status());
        assertEquals(txt, res.body().get("error"));
    }

    @Test
    void healthIsUp() throws Exception {
        Res res = send("GET", "/health", null, null);
        assertEquals(200, res.status());
        assertEquals(Map.of("status", "UP"), res.body());
        assertEquals("application/json; charset=utf-8", res.raw().headers().firstValue("Content-Type").orElseThrow());
    }

    @Test
    void createWithoutUserGivesNewOwner() throws Exception {
        Res res = create(null, "{\"url\":\"" + URL + "\"}");
        assertEquals(201, res.status());
        String owner = (String) res.body().get("owner");
        assertEquals(owner, res.raw().headers().firstValue(Router.USER_HEADER).orElseThrow());
        UUID.fromString(owner);
        assertEquals("abc1234", res.body().get("code"));
        assertEquals(base + "/abc1234", res.body().get("shortUrl"));
        assertEquals(URL, res.body().get("url"));
        assertEquals(10L, res.body().get("limit"));
        assertEquals(0L, res.body().get("clicks"));
        assertEquals("ACTIVE", res.body().get("status"));
        assertEquals("2026-11-18T12:00:00Z", res.body().get("createdAt"));
        assertEquals("2026-11-19T12:00:00Z", res.body().get("expiresAt"));
    }

    @Test
    void createKeepsGivenOwnerAndLimit() throws Exception {
        Res res = create(ALICE, "{\"url\":\"" + URL + "\",\"limit\":3}");
        assertEquals(201, res.status());
        assertEquals(ALICE, res.body().get("owner"));
        assertEquals(3L, res.body().get("limit"));
    }

    @Test
    void redirectCountsClicksUntilLimit() throws Exception {
        create(ALICE, "{\"url\":\"" + URL + "\",\"limit\":2}");
        for (int i = 0; i < 2; ++i) {
            Res res = send("GET", "/abc1234", null, null);
            assertEquals(302, res.status());
            assertEquals(URL, res.raw().headers().firstValue("Location").orElseThrow());
        }
        assertError(send("GET", "/abc1234", null, null), 410, "Link reached its clicks limit (2)");
        Res notices = send("GET", Router.NOTICES, ALICE, null);
        assertEquals(200, notices.status());
        String txt = (String) ((List<?>) notices.body().get("notices")).getFirst();
        assertTrue(txt.startsWith("Your link https://s.example/abc1234 reached its clicks limit (2)"));
        assertEquals(List.of(), send("GET", Router.NOTICES, ALICE, null).body().get("notices"));
    }

    @Test
    void redirectsToEncodedNonAsciiUrl() throws Exception {
        create(ALICE, "{\"url\":\"https://ru.wikipedia.org/wiki/Привет\"}");
        Res res = send("GET", "/abc1234", null, null);
        assertEquals(302, res.status());
        assertEquals("https://ru.wikipedia.org/wiki/%D0%9F%D1%80%D0%B8%D0%B2%D0%B5%D1%82",
                res.raw().headers().firstValue("Location").orElseThrow());
    }

    @Test
    void expiredLinkIsGone() throws Exception {
        create(ALICE, "{\"url\":\"" + URL + "\"}");
        clock.advance(Duration.ofDays(1));
        assertError(send("GET", "/abc1234", null, null), 410, "Link expired and was deleted");
        assertError(send("GET", "/abc1234", null, null), 404, "Link not found");
    }

    @Test
    void listShowsOnlyOwnLinks() throws Exception {
        create(ALICE, "{\"url\":\"" + URL + "\"}");
        create(BOB, "{\"url\":\"https://example.com\"}");
        create(ALICE, "{\"url\":\"https://example.org\"}");
        Res res = send("GET", Router.LINKS, ALICE, null);
        assertEquals(200, res.status());
        List<?> links = (List<?>) res.body().get("links");
        assertEquals(2, links.size());
        for (Object link : links) {
            assertFalse(((Map<?, ?>) link).get("url").equals("https://example.com"));
        }
    }

    @Test
    void ownerUpdatesBothFields() throws Exception {
        create(ALICE, "{\"url\":\"" + URL + "\"}");
        Res res = send("PATCH", Router.LINKS + "/abc1234", ALICE, "{\"url\":\"https://example.com\",\"limit\":50}");
        assertEquals(200, res.status());
        assertEquals("https://example.com", res.body().get("url"));
        assertEquals(50L, res.body().get("limit"));
    }

    @Test
    void badUpdateChangesNothing() throws Exception {
        create(ALICE, "{\"url\":\"" + URL + "\"}");
        Res res = send("PATCH", Router.LINKS + "/abc1234", ALICE, "{\"url\":\"https://example.com\",\"limit\":0}");
        assertError(res, 400, "Limit must be a whole number from 1 to 1000");
        Map<?, ?> link = (Map<?, ?>) ((List<?>) send("GET", Router.LINKS, ALICE, null).body().get("links")).getFirst();
        assertEquals(URL, link.get("url"));
    }

    @Test
    void otherUserCantChangeOrDelete() throws Exception {
        create(ALICE, "{\"url\":\"" + URL + "\"}");
        String txt = "Only the owner can change or delete this link";
        assertError(send("PATCH", Router.LINKS + "/abc1234", BOB, "{\"limit\":5}"), 403, txt);
        assertError(send("DELETE", Router.LINKS + "/abc1234", BOB, null), 403, txt);
    }

    @Test
    void ownerDeletesLink() throws Exception {
        create(ALICE, "{\"url\":\"" + URL + "\"}");
        assertEquals(204, send("DELETE", Router.LINKS + "/abc1234", ALICE, null).status());
        assertError(send("GET", "/abc1234", null, null), 404, "Link not found");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "|400|Field url is required",
        "{\"url\":\"ftp://x\"}|400|Invalid URL: ftp://x",
        "{\"url\":5}|400|Field url must be a string",
        "{\"url\":\"https://a.b\",\"limit\":1.5}|400|Field limit must be a whole number",
        "{\"url\":\"https://a.b\",\"limit\":5000}|400|Limit must be a whole number from 1 to 1000",
        "{\"url\":\"https://a.b\",\"lim\":5}|400|Unknown field lim",
        "{}|400|Field url is required",
    })
    void rejectsBadCreate(String src) throws Exception {
        String[] parts = src.split("\\|");
        Res res = create(ALICE, parts[0].isEmpty() ? "{\"x\"" : parts[0]);
        if (parts[0].isEmpty()) {
            assertEquals(400, res.status());
            assertTrue(((String) res.body().get("error")).startsWith("Bad JSON: "));
            return;
        }
        assertError(res, Integer.parseInt(parts[1]), parts[2]);
    }

    @Test
    void rejectsHugeBody() throws Exception {
        assertError(create(ALICE, "{\"url\":\"" + "a".repeat(20000) + "\"}"), 413, "Body is larger than 16384 bytes");
    }

    @Test
    void userHeaderIsCheckedWhereNeeded() throws Exception {
        assertError(send("GET", Router.LINKS, null, null), 400, "Header X-User-Id is required");
        assertError(send("GET", Router.NOTICES, "not-a-uuid", null), 400, "Header X-User-Id must be a UUID");
        assertError(send("GET", Router.NOTICES, "1-1-1-1-1", null), 400, "Header X-User-Id must be a UUID");
        assertError(create("bad", "{\"url\":\"" + URL + "\"}"), 400, "Header X-User-Id must be a UUID");
    }

    @Test
    void emptyPatchIsRejected() throws Exception {
        create(ALICE, "{\"url\":\"" + URL + "\"}");
        assertError(send("PATCH", Router.LINKS + "/abc1234", ALICE, "{}"), 400, "Nothing to update: pass url or limit");
    }

    @Test
    void wrongMethodGives405() throws Exception {
        Res res = send("PUT", Router.LINKS, ALICE, "{}");
        assertError(res, 405, "Method not allowed");
        assertEquals("GET, POST", res.raw().headers().firstValue("Allow").orElseThrow());
        assertError(send("POST", "/health", null, "{}"), 405, "Method not allowed");
        assertError(send("POST", "/abc1234", null, "{}"), 405, "Method not allowed");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/a/b", "/%41bc", "/api/v1/links/", "/api/v1/links/a-b", "/api/v2/links"})
    void unknownPathGives404(String path) throws Exception {
        assertEquals(404, send("GET", path, ALICE, null).status());
    }
}
