package io.github.katehok.shortener.http;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import io.github.katehok.shortener.core.LinkService;
import io.github.katehok.shortener.core.ShortLink;
import io.github.katehok.shortener.core.ShortenerException;
import io.github.katehok.shortener.infra.Log;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

public class Router implements HttpHandler {

    public static final String USER_HEADER = "X-User-Id";
    public static final String HEALTH = "/health";
    public static final String LINKS = "/api/v1/links";
    public static final String NOTICES = "/api/v1/notices";

    private static final int MAX_BODY = 16 * 1024;
    private static final Pattern CODE = Pattern.compile("[0-9A-Za-z]{1,64}");
    private static final Pattern UUID_PATTERN =
            Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final String JSON_TYPE = "application/json; charset=utf-8";

    private final LinkService service;
    private final NoticeBox notices;
    private final String baseUrl;
    private final Clock clock;

    public Router(LinkService service, NoticeBox notices, String baseUrl, Clock clock) {
        this.service = service;
        this.notices = notices;
        this.baseUrl = baseUrl;
        this.clock = clock;
    }

    @Override
    public void handle(HttpExchange ex) {
        long start = System.nanoTime();
        int status;
        try {
            status = route(ex);
        } catch (ApiException e) {
            status = sendError(ex, e.getStatus(), e.getMessage());
        } catch (ShortenerException e) {
            status = sendError(ex, statusOf(e.getReason()), e.getMessage());
        } catch (Exception e) {
            Log.error("Unhandled error on " + ex.getRequestMethod() + " " + ex.getRequestURI().getRawPath(), e);
            status = sendError(ex, 500, "Internal error");
        } finally {
            ex.close();
        }
        long ms = (System.nanoTime() - start) / 1_000_000;
        Log.info(ex.getRequestMethod() + " " + ex.getRequestURI().getRawPath() + " -> " + status + " (" + ms + " ms)");
    }

    private int route(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getRawPath();
        if (path.equals(HEALTH)) {
            requireMethod(ex, "GET");
            return sendJson(ex, 200, Map.of("status", "UP"));
        }
        if (path.equals(LINKS)) {
            if (ex.getRequestMethod().equals("POST")) return create(ex);
            requireMethod(ex, "GET, POST");
            return list(ex);
        }
        if (path.startsWith(LINKS + "/")) {
            String code = parseCode(path.substring(LINKS.length() + 1));
            if (ex.getRequestMethod().equals("PATCH")) return update(ex, code);
            requireMethod(ex, "DELETE, PATCH");
            service.delete(requireUser(ex), code);
            return sendEmpty(ex, 204);
        }
        if (path.equals(NOTICES)) {
            requireMethod(ex, "GET");
            return sendJson(ex, 200, Map.of("notices", notices.take(requireUser(ex))));
        }
        String code = path.substring(1);
        if (!CODE.matcher(code).matches()) throw new ApiException(404, "Not found");
        requireMethod(ex, "GET");
        ex.getResponseHeaders().set("Location", service.open(code));
        return sendEmpty(ex, 302);
    }

    private int create(HttpExchange ex) throws IOException {
        Map<String, Object> body = readBody(ex);
        checkKeys(body, "url", "limit");
        String url = getString(body, "url");
        if (url == null) throw new ApiException(400, "Field url is required");
        Integer limit = getInt(body, "limit");
        UUID userId = findUser(ex);
        if (userId == null) userId = UUID.randomUUID();
        ShortLink link = limit == null ? service.shorten(userId, url) : service.shorten(userId, url, limit);
        ex.getResponseHeaders().set(USER_HEADER, userId.toString());
        Map<String, Object> res = toJson(ex, link);
        res.put("owner", userId.toString());
        return sendJson(ex, 201, res);
    }

    private int list(HttpExchange ex) throws IOException {
        List<Object> links = new ArrayList<>();
        for (ShortLink link : service.list(requireUser(ex))) {
            links.add(toJson(ex, link));
        }
        return sendJson(ex, 200, Map.of("links", links));
    }

    private int update(HttpExchange ex, String code) throws IOException {
        UUID userId = requireUser(ex);
        Map<String, Object> body = readBody(ex);
        checkKeys(body, "url", "limit");
        String url = getString(body, "url");
        Integer limit = getInt(body, "limit");
        if (url == null && limit == null) throw new ApiException(400, "Nothing to update: pass url or limit");
        return sendJson(ex, 200, toJson(ex, service.update(userId, code, url, limit)));
    }

    private Map<String, Object> toJson(HttpExchange ex, ShortLink link) {
        Instant now = clock.instant();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("code", link.getCode());
        res.put("shortUrl", baseUrlOf(ex) + link.getCode());
        res.put("url", link.getUrl());
        res.put("limit", link.getLimit());
        res.put("clicks", link.getClicks());
        res.put("status", link.getStatus(now).name());
        res.put("createdAt", link.getCreatedAt().toString());
        res.put("expiresAt", link.getExpiresAt().toString());
        return res;
    }

    private String baseUrlOf(HttpExchange ex) {
        if (!baseUrl.isEmpty()) return baseUrl;
        String host = ex.getRequestHeaders().getFirst("Host");
        if (host == null || host.isBlank()) host = "localhost";
        return "http://" + host + "/";
    }

    private static int statusOf(ShortenerException.Reason reason) {
        switch (reason) {
            case INVALID_URL:
            case INVALID_LIMIT:
                return 400;
            case NOT_OWNER:
                return 403;
            case NOT_FOUND:
                return 404;
            case EXPIRED:
            case EXHAUSTED:
                return 410;
            case NO_FREE_CODE:
                return 503;
            default:
                return 500;
        }
    }

    private static void requireMethod(HttpExchange ex, String allowed) {
        for (String method : allowed.split(", ")) {
            if (method.equals(ex.getRequestMethod())) return;
        }
        ex.getResponseHeaders().set("Allow", allowed);
        throw new ApiException(405, "Method not allowed");
    }

    private static String parseCode(String txt) {
        if (!CODE.matcher(txt).matches()) throw new ApiException(404, "Not found");
        return txt;
    }

    // Регулярка, потому что UUID.fromString пропускает даже "1-1-1-1-1"
    private static UUID findUser(HttpExchange ex) {
        String txt = ex.getRequestHeaders().getFirst(USER_HEADER);
        if (txt == null || txt.isBlank()) return null;
        String src = txt.strip();
        if (!UUID_PATTERN.matcher(src).matches()) {
            throw new ApiException(400, "Header " + USER_HEADER + " must be a UUID");
        }
        return UUID.fromString(src);
    }

    private static UUID requireUser(HttpExchange ex) {
        UUID userId = findUser(ex);
        if (userId == null) throw new ApiException(400, "Header " + USER_HEADER + " is required");
        return userId;
    }

    private static Map<String, Object> readBody(HttpExchange ex) throws IOException {
        byte[] data;
        try (InputStream in = ex.getRequestBody()) {
            data = in.readNBytes(MAX_BODY + 1);
        }
        if (data.length > MAX_BODY) throw new ApiException(413, "Body is larger than " + MAX_BODY + " bytes");
        try {
            return Json.parseObject(new String(data, UTF_8));
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "Bad JSON: " + e.getMessage());
        }
    }

    private static void checkKeys(Map<String, Object> body, String... keys) {
        for (String key : body.keySet()) {
            if (!List.of(keys).contains(key)) throw new ApiException(400, "Unknown field " + key);
        }
    }

    private static String getString(Map<String, Object> body, String key) {
        Object val = body.get(key);
        if (val == null) return null;
        if (val instanceof String txt) return txt;
        throw new ApiException(400, "Field " + key + " must be a string");
    }

    private static Integer getInt(Map<String, Object> body, String key) {
        Object val = body.get(key);
        if (val == null) return null;
        if (val instanceof Long num && num >= Integer.MIN_VALUE && num <= Integer.MAX_VALUE) return num.intValue();
        throw new ApiException(400, "Field " + key + " must be a whole number");
    }

    private static int sendJson(HttpExchange ex, int status, Object body) throws IOException {
        byte[] data = Json.write(body).getBytes(UTF_8);
        ex.getResponseHeaders().set("Content-Type", JSON_TYPE);
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(data);
        }
        return status;
    }

    private static int sendEmpty(HttpExchange ex, int status) throws IOException {
        ex.sendResponseHeaders(status, -1);
        return status;
    }

    private static int sendError(HttpExchange ex, int status, String txt) {
        try {
            return sendJson(ex, status, Map.of("error", txt));
        } catch (IOException e) {
            return status;
        }
    }
}
