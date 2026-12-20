package io.github.katehok.shortener;

import com.sun.net.httpserver.HttpServer;
import io.github.katehok.shortener.core.CodeGenerator;
import io.github.katehok.shortener.core.LinkService;
import io.github.katehok.shortener.http.NoticeBox;
import io.github.katehok.shortener.http.Router;
import io.github.katehok.shortener.infra.CleanupScheduler;
import io.github.katehok.shortener.infra.Config;
import io.github.katehok.shortener.infra.FileLinkRepository;
import io.github.katehok.shortener.infra.FileNoticeStore;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class App implements AutoCloseable {

    private static final int STOP_DELAY_SEC = 2;

    private final HttpServer server;
    private final ExecutorService executor;
    private final CleanupScheduler scheduler;

    private App(HttpServer server, ExecutorService executor, CleanupScheduler scheduler) {
        this.server = server;
        this.executor = executor;
        this.scheduler = scheduler;
    }

    public static App start(Map<String, String> env) throws IOException {
        Config config = Config.fromEnv(env);
        Files.createDirectories(config.getDataDir());
        if (!Files.isWritable(config.getDataDir())) throw new IOException(config.getDataDir() + " is not writable");
        Clock clock = Clock.systemUTC();
        NoticeBox notices = new NoticeBox(config.getBaseUrl(), new FileNoticeStore(config.getNoticesFile()));
        LinkService service = new LinkService(new FileLinkRepository(config.getLinksFile()),
                CodeGenerator.random(config.getCodeLength()), notices, clock, config.getSettings());
        HttpServer server = HttpServer.create(new InetSocketAddress(config.getPort()), 0);
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        server.createContext("/", new Router(service, notices, config.getBaseUrl(), clock));
        CleanupScheduler scheduler = new CleanupScheduler(service, config.getCleanupPeriod());
        scheduler.start();
        server.start();
        return new App(server, executor, scheduler);
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(STOP_DELAY_SEC);
        executor.close();
        scheduler.close();
    }
}
