package io.github.katehok.shortener.http;

import io.github.katehok.shortener.core.NoticeStore;
import io.github.katehok.shortener.core.Notifier;
import io.github.katehok.shortener.core.ShortLink;
import io.github.katehok.shortener.infra.Log;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;

public class NoticeBox implements Notifier {

    private final String baseUrl;
    private final NoticeStore store;

    public NoticeBox(String baseUrl, NoticeStore store) {
        this.baseUrl = baseUrl;
        this.store = store;
    }

    @Override
    public synchronized void send(ShortLink link, Event event) {
        String shortLink = baseUrl + link.getCode();
        String txt;
        switch (event) {
            case EXHAUSTED:
                txt = "Your link " + shortLink + " reached its clicks limit (" + link.getLimit() + ") and is blocked. "
                        + "Raise it with PATCH " + Router.LINKS + "/" + link.getCode()
                        + " or create a new one for " + link.getUrl();
                break;
            case EXPIRED:
                txt = "Your link " + shortLink + " expired and was deleted. Create a new one for " + link.getUrl();
                break;
            default:
                return;
        }
        try {
            store.add(link.getOwnerId(), txt);
        } catch (UncheckedIOException e) {
            Log.error("Can't save notice for link " + link.getCode(), e);
        }
    }

    public synchronized List<String> take(UUID ownerId) {
        return store.take(ownerId);
    }
}
