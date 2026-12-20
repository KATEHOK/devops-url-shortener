package io.github.katehok.shortener.http;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.katehok.shortener.core.NoticeStore;
import io.github.katehok.shortener.core.Notifier.Event;
import io.github.katehok.shortener.core.ShortLink;
import io.github.katehok.shortener.infra.Log;
import io.github.katehok.shortener.infra.MemoryNoticeStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NoticeBoxTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-11-18T12:00:00Z");
    private static final ShortLink LINK = new ShortLink("abc1234", "https://example.com", OWNER, NOW, NOW, 2, 2);

    @Test
    void writesShortLinkWithBaseUrl() {
        NoticeBox box = new NoticeBox("https://s.example/", new MemoryNoticeStore());
        box.send(LINK, Event.EXPIRED);
        assertEquals(List.of("Your link https://s.example/abc1234 expired and was deleted. "
                + "Create a new one for https://example.com"), box.take(OWNER));
    }

    @Test
    void writesCodeWithoutBaseUrl() {
        NoticeBox box = new NoticeBox("", new MemoryNoticeStore());
        box.send(LINK, Event.EXHAUSTED);
        String txt = box.take(OWNER).getFirst();
        assertEquals("Your link abc1234 reached its clicks limit (2) and is blocked. "
                + "Raise it with PATCH /api/v1/links/abc1234 or create a new one for https://example.com", txt);
    }

    @Test
    void storeFailureDoesNotBreakCaller() {
        NoticeStore broken = new NoticeStore() {
            @Override
            public void add(UUID ownerId, String txt) {
                throw new UncheckedIOException(new IOException("disk full"));
            }

            @Override
            public List<String> take(UUID ownerId) {
                return List.of();
            }
        };
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        Log.setOut(new PrintStream(log, true, UTF_8));
        try {
            new NoticeBox("", broken).send(LINK, Event.EXHAUSTED);
        } finally {
            Log.setOut(System.out);
        }
        assertTrue(log.toString(UTF_8).contains("ERROR Can't save notice for link abc1234"));
    }
}
