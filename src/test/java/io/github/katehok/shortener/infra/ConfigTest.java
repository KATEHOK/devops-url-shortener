package io.github.katehok.shortener.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.katehok.shortener.core.Settings;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigTest {

    private static Map<String, String> env(String src) {
        Map<String, String> env = new HashMap<>();
        if (src.isEmpty()) return env;
        for (String pair : src.split(";")) {
            String[] parts = pair.split("=", 2);
            env.put(parts[0], parts[1]);
        }
        return env;
    }

    private static void assertBad(String src, String message) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Config.fromEnv(env(src)));
        assertEquals(message, e.getMessage());
    }

    @Test
    void usesDefaults() {
        Config config = Config.fromEnv(Map.of());
        assertEquals(8080, config.getPort());
        assertEquals("", config.getBaseUrl());
        assertEquals(new Settings(Duration.ofDays(1), 10, 1000, 2048, 10), config.getSettings());
        assertEquals(7, config.getCodeLength());
        assertEquals(Duration.ofMinutes(1), config.getCleanupPeriod());
        assertEquals(Path.of("data/links.tsv"), config.getLinksFile());
        assertEquals(Path.of("data/notices.tsv"), config.getNoticesFile());
    }

    @Test
    void envOverridesSomeKeys() {
        Config config = Config.fromEnv(env("PORT=0;LINK_TTL=PT2H;LINK_LIMIT_MAX=50;DATA_DIR=/var/lib/app"));
        assertEquals(0, config.getPort());
        assertEquals(new Settings(Duration.ofHours(2), 10, 50, 2048, 10), config.getSettings());
        assertEquals(Path.of("/var/lib/app/links.tsv"), config.getLinksFile());
        assertEquals(7, config.getCodeLength());
    }

    @Test
    void ignoresUnrelatedAndBlankValues() {
        Config config = Config.fromEnv(env("HOME=/root;PORT= ;CODE_LENGTH="));
        assertEquals(8080, config.getPort());
        assertEquals(7, config.getCodeLength());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://s.example.com", "https://s.example.com/"})
    void normalizesBaseUrl(String src) {
        assertEquals("https://s.example.com/", Config.fromEnv(Map.of("BASE_URL", src)).getBaseUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {"s.example.com", "ftp://s.example.com", "http://a b"})
    void rejectsBadBaseUrl(String src) {
        assertBad("BASE_URL=" + src, "Bad value for BASE_URL: " + src);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "65536", "abc"})
    void rejectsBadPort(String src) {
        assertBad("PORT=" + src, "Bad value for PORT: " + src);
    }

    @Test
    void rejectsBadDuration() {
        assertBad("LINK_TTL=abc", "Bad value for LINK_TTL: abc");
    }

    @Test
    void rejectsDefaultLimitAboveMax() {
        assertBad("LINK_LIMIT_DEFAULT=20;LINK_LIMIT_MAX=5",
                "LINK_LIMIT_DEFAULT (20) must not exceed LINK_LIMIT_MAX (5)");
    }

    @Test
    void rejectsBadInt() {
        assertBad("CODE_ATTEMPTS=0", "Bad value for CODE_ATTEMPTS: 0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"3", "33"})
    void rejectsCodeLengthOutOfRange(String src) {
        assertBad("CODE_LENGTH=" + src, "Bad value for CODE_LENGTH: " + src);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LINK_TTL=PT59S", "LINK_TTL=P3651D", "CLEANUP_PERIOD=PT0.5S", "CLEANUP_PERIOD=P2D"})
    void rejectsDurationOutOfRange(String src) {
        assertBad(src, "Bad value for " + src.replace("=", ": "));
    }

    @Test
    void acceptsDurationBounds() {
        Config config = Config.fromEnv(env("LINK_TTL=PT1M;CLEANUP_PERIOD=PT1S"));
        assertEquals(Duration.ofMinutes(1), config.getSettings().ttl());
        assertEquals(Duration.ofSeconds(1), config.getCleanupPeriod());
        config = Config.fromEnv(env("LINK_TTL=P3650D;CLEANUP_PERIOD=P1D"));
        assertEquals(Duration.ofDays(3650), config.getSettings().ttl());
        assertEquals(Duration.ofDays(1), config.getCleanupPeriod());
    }

    @Test
    void rejectsBadDataDir() {
        assertBad("DATA_DIR=a\0b", "Bad value for DATA_DIR: a\0b");
    }
}
