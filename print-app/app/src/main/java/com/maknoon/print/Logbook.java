package com.maknoon.print;

import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Recent activity shown in the app screen. */
final class Logbook {
    private Logbook() {}

    interface Watcher { void changed(String text); }

    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Watcher watcher;

    static synchronized void add(String line) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        LINES.addFirst(t + "  " + line);
        while (LINES.size() > 40) LINES.removeLast();
        notifyWatcher();
    }

    static synchronized String text() { return join(); }

    private static String join() {
        StringBuilder b = new StringBuilder();
        for (String l : LINES) { if (b.length() > 0) b.append('\n'); b.append(l); }
        return b.toString();
    }

    static synchronized void watch(Watcher w) { watcher = w; notifyWatcher(); }

    private static void notifyWatcher() {
        final Watcher w = watcher;
        if (w == null) return;
        final String s = join();
        MAIN.post(() -> w.changed(s));
    }
}
