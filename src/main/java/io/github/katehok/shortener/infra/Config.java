package io.github.katehok.shortener.infra;

import io.github.katehok.shortener.core.Settings;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Map;

public class Config {

    private static final Map<String, String> DEFAULTS = Map.ofEntries(
            Map.entry("PORT", "8080"),
            Map.entry("BASE_URL", ""),
            Map.entry("DATA_DIR", "data"),
            Map.entry("LINK_TTL", "P1D"),
            Map.entry("LINK_LIMIT_DEFAULT", "10"),
            Map.entry("LINK_LIMIT_MAX", "1000"),
            Map.entry("URL_MAX_LENGTH", "2048"),
            Map.entry("CODE_LENGTH", "7"),
            Map.entry("CODE_ATTEMPTS", "10"),
            Map.entry("CLEANUP_PERIOD", "PT1M"));
    private static final String LINKS_FILE = "links.tsv";
    private static final String NOTICES_FILE = "notices.tsv";
    private static final int MAX_PORT = 65535;
    private static final int MIN_CODE_LENGTH = 4;
    private static final int MAX_CODE_LENGTH = 32;
    private static final Duration MIN_TTL = Duration.ofMinutes(1);
    private static final Duration MAX_TTL = Duration.ofDays(3650);
    private static final Duration MIN_CLEANUP_PERIOD = Duration.ofSeconds(1);
    private static final Duration MAX_CLEANUP_PERIOD = Duration.ofDays(1);

    private final Map<String, String> env;
    private final int port;
    private final String baseUrl;
    private final Settings settings;
    private final int codeLength;
    private final Duration cleanupPeriod;
    private final Path dataDir;

    private Config(Map<String, String> env) {
        this.env = env;
        port = getInt("PORT", 0, MAX_PORT);
        baseUrl = parseBaseUrl();
        int defaultLimit = getInt("LINK_LIMIT_DEFAULT");
        int maxLimit = getInt("LINK_LIMIT_MAX");
        if (defaultLimit > maxLimit) {
            throw new IllegalArgumentException("LINK_LIMIT_DEFAULT (" + defaultLimit
                    + ") must not exceed LINK_LIMIT_MAX (" + maxLimit + ")");
        }
        settings = new Settings(getDuration("LINK_TTL", MIN_TTL, MAX_TTL), defaultLimit, maxLimit,
                getInt("URL_MAX_LENGTH"), getInt("CODE_ATTEMPTS"));
        codeLength = getInt("CODE_LENGTH", MIN_CODE_LENGTH, MAX_CODE_LENGTH);
        cleanupPeriod = getDuration("CLEANUP_PERIOD", MIN_CLEANUP_PERIOD, MAX_CLEANUP_PERIOD);
        dataDir = getPath("DATA_DIR");
    }

    public static Config fromEnv(Map<String, String> env) {
        return new Config(env);
    }

    public int getPort() {
        return port;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public Settings getSettings() {
        return settings;
    }

    public int getCodeLength() {
        return codeLength;
    }

    public Duration getCleanupPeriod() {
        return cleanupPeriod;
    }

    public Path getDataDir() {
        return dataDir;
    }

    public Path getLinksFile() {
        return dataDir.resolve(LINKS_FILE);
    }

    public Path getNoticesFile() {
        return dataDir.resolve(NOTICES_FILE);
    }

    private IllegalArgumentException badValue(String key, String txt) {
        return new IllegalArgumentException("Bad value for " + key + ": " + txt);
    }

    private String getRaw(String key) {
        String txt = env.get(key);
        if (txt == null || txt.isBlank()) return DEFAULTS.get(key);
        return txt.strip();
    }

    private String getString(String key) {
        String txt = getRaw(key);
        if (txt.isEmpty()) throw new IllegalArgumentException("Missing value for " + key);
        return txt;
    }

    private String parseBaseUrl() {
        String txt = getRaw("BASE_URL");
        if (txt.isEmpty()) return "";
        if (!txt.matches("https?://\\S+")) throw badValue("BASE_URL", txt);
        if (txt.endsWith("/")) return txt;
        return txt + "/";
    }

    private int getInt(String key, int min, int max) {
        String txt = getString(key);
        int num;
        try {
            num = Integer.parseInt(txt);
        } catch (NumberFormatException e) {
            throw badValue(key, txt);
        }
        if (num < min || num > max) throw badValue(key, txt);
        return num;
    }

    private int getInt(String key) {
        return getInt(key, 1, Integer.MAX_VALUE);
    }

    private Duration getDuration(String key, Duration min, Duration max) {
        String txt = getString(key);
        Duration duration;
        try {
            duration = Duration.parse(txt);
        } catch (DateTimeParseException e) {
            throw badValue(key, txt);
        }
        if (duration.compareTo(min) < 0 || duration.compareTo(max) > 0) throw badValue(key, txt);
        return duration;
    }

    private Path getPath(String key) {
        String txt = getString(key);
        try {
            return Path.of(txt);
        } catch (InvalidPathException e) {
            throw badValue(key, txt);
        }
    }
}
