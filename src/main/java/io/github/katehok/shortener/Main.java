package io.github.katehok.shortener;

import io.github.katehok.shortener.infra.Log;
import java.io.IOException;

public class Main {

    static void main(String[] args) {
        App app;
        try {
            app = App.start(System.getenv());
        } catch (IllegalArgumentException e) {
            System.err.println("Invalid configuration: " + e.getMessage());
            System.exit(1);
            return;
        } catch (IOException e) {
            System.err.println("Can't start: " + e);
            System.exit(1);
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            Log.info("Stopping");
            app.close();
        }, "shutdown"));
        Log.info("Listening on port " + app.getPort());
    }
}
