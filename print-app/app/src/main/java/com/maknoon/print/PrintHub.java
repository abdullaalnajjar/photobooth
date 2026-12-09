package com.maknoon.print;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A tiny HTTP server on 127.0.0.1 that the booth web page calls:
 *   GET  /status  -> printer state as JSON
 *   POST /print   -> body is a JPEG/PNG photo; answers once the printer accepted the job
 * Prints run one at a time. No Android dependencies.
 */
public final class PrintHub {
    public static final int PORT = 8765;
    public static final String VERSION = "1.0";

    public interface Decoder { ImageSource decode(byte[] photo) throws Exception; }
    public interface ConfigSource { PrinterClient.Config get(); }
    public interface Listener { void onEvent(String text); }

    static final List<String> ALLOWED_ORIGINS = Arrays.asList(
            "https://abdullaalnajjar.github.io", "https://maknoonbh.com", "https://www.maknoonbh.com");

    private final ConfigSource config;
    private final Decoder decoder;
    private final Listener listener;
    private final ExecutorService printer = Executors.newSingleThreadExecutor();
    private final ExecutorService clients = Executors.newCachedThreadPool();
    private final Object countLock = new Object();
    private ServerSocket server;
    private volatile boolean running;
    private int waiting;
    private volatile String lastResult = "";

    public PrintHub(ConfigSource config, Decoder decoder, Listener listener) {
        this.config = config;
        this.decoder = decoder;
        this.listener = listener == null ? s -> {} : listener;
    }

    public synchronized void start() throws IOException {
        if (running) return;
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 16);
        running = true;
        Thread t = new Thread(this::acceptLoop, "print-hub");
        t.setDaemon(true);
        t.start();
    }

    public synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
    }

    public boolean isRunning() { return running; }
    public String lastResult() { return lastResult; }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = server.accept();
                clients.execute(() -> handle(s));
            } catch (IOException e) {
                if (!running) return;
            }
        }
    }

    /** Prints synchronously on the single printer thread (used by the app's test button too). */
    public PrinterClient.Result printNow(byte[] photo) {
        synchronized (countLock) { waiting++; }
        try {
            return printer.submit(() -> {
                ImageSource img;
                try {
                    img = decoder.decode(photo);
                } catch (Throwable e) {
                    return new PrinterClient.Result(false, "تعذّر قراءة الصورة.");
                }
                listener.onEvent("جاري الطباعة…");
                PrinterClient.Result r = new PrinterClient(config.get(), listener::onEvent).print(img);
                lastResult = r.message;
                listener.onEvent(r.message);
                return r;
            }).get();
        } catch (Exception e) {
            return new PrinterClient.Result(false, "خطأ داخلي في تطبيق الطباعة.");
        } finally {
            synchronized (countLock) { waiting--; }
        }
    }

    // ------------------------------------------------------------------ HTTP

    private void handle(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(30000);
            InputStream in = sock.getInputStream();
            String head = readHead(in);
            if (head == null) return;
            String[] lines = head.split("\r\n");
            String[] req = lines[0].split(" ");
            if (req.length < 2) return;
            String method = req[0], path = req[1].split("\\?")[0];
            Map<String, String> h = new HashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                if (c > 0) h.put(lines[i].substring(0, c).trim().toLowerCase(Locale.ROOT), lines[i].substring(c + 1).trim());
            }
            String origin = h.get("origin");
            OutputStream out = sock.getOutputStream();
            if (origin != null && !allowed(origin)) { send(out, 403, origin, json(false, "origin not allowed")); return; }

            if (method.equals("OPTIONS")) { send(out, 204, origin, null); return; }
            if (method.equals("GET") && (path.equals("/status") || path.equals("/"))) { send(out, 200, origin, statusJson()); return; }
            if (method.equals("POST") && path.equals("/print")) {
                int len;
                try { len = Integer.parseInt(h.getOrDefault("content-length", "0")); } catch (NumberFormatException e) { len = 0; }
                if (len <= 0 || len > 40_000_000) { send(out, 400, origin, json(false, "صورة غير صالحة")); return; }
                byte[] body = new byte[len];
                int got = 0;
                sock.setSoTimeout(60000);
                while (got < len) {
                    int n = in.read(body, got, len - got);
                    if (n < 0) return;
                    got += n;
                }
                sock.setSoTimeout(0);
                PrinterClient.Result r = printNow(body);
                send(out, 200, origin, json(r.ok, r.message));
                return;
            }
            send(out, 404, origin, json(false, "not found"));
        } catch (IOException ignored) {
        }
    }

    static boolean allowed(String origin) {
        return ALLOWED_ORIGINS.contains(origin) || origin.startsWith("http://localhost") || origin.startsWith("http://127.0.0.1");
    }

    private String statusJson() {
        PrinterClient.Config c = config.get();
        PrinterClient.Status st = new PrinterClient(c, null).status();
        int q;
        synchronized (countLock) { q = waiting; }
        StringBuilder b = new StringBuilder("{\"ok\":true,\"app\":\"maknoon-print\",\"version\":\"").append(VERSION).append('"');
        b.append(",\"configured\":").append(c.configured());
        b.append(",\"host\":").append(q(c.host));
        b.append(",\"reachable\":").append(st.reachable);
        b.append(",\"ready\":").append(st.reachable && st.problem == null);
        b.append(",\"name\":").append(q(st.name));
        b.append(",\"model\":").append(q(st.model));
        b.append(",\"state\":").append(st.state);
        b.append(",\"media\":").append(q(st.media));
        b.append(",\"markers\":").append(q(st.markers));
        b.append(",\"problem\":").append(q(st.problem != null ? st.problem : st.error));
        b.append(",\"queue\":").append(q);
        b.append(",\"last\":").append(q(lastResult));
        return b.append('}').toString();
    }

    static String json(boolean ok, String message) {
        return "{\"ok\":" + ok + ",\"message\":" + q(message) + "}";
    }

    static String q(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (ch < 0x20) b.append(String.format("\\u%04x", (int) ch)); else b.append(ch);
            }
        }
        return b.append('"').toString();
    }

    private static void send(OutputStream out, int code, String origin, String body) throws IOException {
        byte[] data = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        String reason = code == 200 ? "OK" : code == 204 ? "No Content" : code == 400 ? "Bad Request" : code == 403 ? "Forbidden" : "Not Found";
        StringBuilder h = new StringBuilder("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        if (origin != null && allowed(origin)) {
            h.append("Access-Control-Allow-Origin: ").append(origin).append("\r\n");
            h.append("Vary: Origin\r\n");
            h.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n");
            h.append("Access-Control-Allow-Headers: Content-Type\r\n");
            h.append("Access-Control-Allow-Private-Network: true\r\n");
            h.append("Access-Control-Max-Age: 600\r\n");
        }
        if (body != null) h.append("Content-Type: application/json; charset=utf-8\r\n");
        h.append("Cache-Control: no-store\r\n");
        h.append("Content-Length: ").append(data.length).append("\r\nConnection: close\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.UTF_8));
        out.write(data);
        out.flush();
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int state = 0, c;
        while ((c = in.read()) >= 0) {
            b.write(c);
            if (b.size() > 16384) return null;
            state = (c == '\r' && (state == 0 || state == 2)) ? state + 1 : (c == '\n' && (state == 1 || state == 3)) ? state + 1 : 0;
            if (state == 4) return b.toString("ISO-8859-1");
        }
        return null;
    }
}
