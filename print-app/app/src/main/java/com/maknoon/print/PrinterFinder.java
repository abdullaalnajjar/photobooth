package com.maknoon.print;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Finds IPP printers on the Wi-Fi network (the same discovery AirPrint and Mopria use). */
final class PrinterFinder {

    static final class Found {
        final String name, host, path;
        final int port;
        Found(String name, String host, int port, String path) { this.name = name; this.host = host; this.port = port; this.path = path; }
        @Override public String toString() { return name + "\n" + host; }
    }

    interface Callback { void done(List<Found> printers); }

    private final NsdManager nsd;
    private final WifiManager wifi;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Found> found = new ArrayList<>();
    private final ArrayDeque<NsdServiceInfo> toResolve = new ArrayDeque<>();
    private boolean resolving, finished;
    private NsdManager.DiscoveryListener discovery;
    private WifiManager.MulticastLock lock;

    PrinterFinder(Context c) {
        nsd = (NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        wifi = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }

    void find(long millis, Callback cb) {
        if (wifi != null) { lock = wifi.createMulticastLock("maknoon-find"); lock.setReferenceCounted(false); lock.acquire(); }
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int e) { Logbook.add("فشل البحث (" + e + ")"); }
            @Override public void onStopDiscoveryFailed(String t, int e) {}
            @Override public void onDiscoveryStarted(String t) {}
            @Override public void onDiscoveryStopped(String t) {}
            @Override public void onServiceFound(NsdServiceInfo info) { main.post(() -> { toResolve.add(info); next(); }); }
            @Override public void onServiceLost(NsdServiceInfo info) {}
        };
        try {
            nsd.discoverServices("_ipp._tcp", NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (Exception e) {
            Logbook.add("تعذّر بدء البحث: " + e.getMessage());
        }
        main.postDelayed(() -> finish(cb), millis);
    }

    private void next() {
        if (resolving || finished || toResolve.isEmpty()) return;
        resolving = true;
        NsdServiceInfo info = toResolve.poll();
        try {
            nsd.resolveService(info, new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo i, int e) { main.post(() -> { resolving = false; next(); }); }
                @Override public void onServiceResolved(NsdServiceInfo i) { main.post(() -> { add(i); resolving = false; next(); }); }
            });
        } catch (Exception e) {
            resolving = false;
        }
    }

    @SuppressWarnings("deprecation")
    private void add(NsdServiceInfo i) {
        InetAddress a = i.getHost();
        if (a == null) return;
        String host = a.getHostAddress();
        if (a instanceof Inet4Address == false && host != null && host.contains("%")) host = host.substring(0, host.indexOf('%'));
        String path = "ipp/print";
        Map<String, byte[]> txt = i.getAttributes();
        if (txt != null && txt.get("rp") != null) path = new String(txt.get("rp"), StandardCharsets.UTF_8);
        String name = i.getServiceName();
        if (txt != null && txt.get("ty") != null) name = new String(txt.get("ty"), StandardCharsets.UTF_8);
        for (Found f : found) if (f.host.equals(host) && f.port == i.getPort()) return;
        found.add(new Found(name, host, i.getPort(), path));
    }

    private void finish(Callback cb) {
        if (finished) return;
        finished = true;
        try { nsd.stopServiceDiscovery(discovery); } catch (Exception ignored) {}
        if (lock != null && lock.isHeld()) lock.release();
        // SELPHY first
        List<Found> sorted = new ArrayList<>();
        for (Found f : found) if (f.name.toUpperCase().contains("SELPHY") || f.name.toUpperCase().contains("CP1")) sorted.add(f);
        for (Found f : found) if (!sorted.contains(f)) sorted.add(f);
        cb.done(sorted);
    }
}
