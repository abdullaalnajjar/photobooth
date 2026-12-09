package com.maknoon.print;

import android.content.Context;
import android.content.SharedPreferences;

/** Saved printer choice and print options. */
final class Settings {
    private Settings() {}

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("print", Context.MODE_PRIVATE);
    }

    static PrinterClient.Config load(Context c) {
        SharedPreferences p = prefs(c);
        PrinterClient.Config cfg = new PrinterClient.Config();
        cfg.host = p.getString("host", "");
        cfg.port = p.getInt("port", 631);
        cfg.path = p.getString("path", "ipp/print");
        cfg.format = p.getString("format", "auto");
        cfg.fill = p.getBoolean("fill", true);
        cfg.borderless = p.getBoolean("borderless", true);
        return cfg;
    }

    static String printerName(Context c) { return prefs(c).getString("name", ""); }

    static void savePrinter(Context c, String name, String host, int port, String path) {
        prefs(c).edit().putString("name", name).putString("host", host).putInt("port", port)
                .putString("path", path == null || path.isEmpty() ? "ipp/print" : path).apply();
    }
}
