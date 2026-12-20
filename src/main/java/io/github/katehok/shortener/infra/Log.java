package io.github.katehok.shortener.infra;

import java.io.PrintStream;
import java.time.Clock;

public final class Log {

    private static final Clock CLOCK = Clock.systemUTC();
    private static PrintStream out = System.out;

    private Log() {
    }

    public static synchronized void setOut(PrintStream stream) {
        out = stream;
    }

    public static void info(String txt) {
        write("INFO", txt);
    }

    public static void warn(String txt) {
        write("WARN", txt);
    }

    public static void error(String txt, Throwable e) {
        write("ERROR", txt + ": " + e);
    }

    private static synchronized void write(String level, String txt) {
        out.println(CLOCK.instant() + " " + level + " " + txt);
    }
}
