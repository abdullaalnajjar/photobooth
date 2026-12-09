package com.maknoon.print;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Talks to one network printer over IPP and prints photos at full quality. No Android dependencies. */
public final class PrinterClient {

    public static final class Config {
        public String host = "";
        public int port = 631;
        public String path = "ipp/print";
        /** auto | jpeg | pwg | urf */
        public String format = "auto";
        /** true: crop the photo to fill the page; false: fit with white borders */
        public boolean fill = true;
        /** ask for zero margins when the printer supports them */
        public boolean borderless = true;

        public boolean configured() { return host != null && !host.trim().isEmpty(); }

        String cleanPath() {
            String p = path == null ? "" : path.trim();
            while (p.startsWith("/")) p = p.substring(1);
            return p.isEmpty() ? "ipp/print" : p;
        }

        String hostPart() { return host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host.trim(); }
        public String httpUrl() { return "http://" + hostPart() + ":" + port + "/" + cleanPath(); }
        public String printerUri() { return "ipp://" + hostPart() + ":" + port + "/" + cleanPath(); }
    }

    public static final class Status {
        public boolean reachable;
        public String name = "";
        public String model = "";
        public int state;               // 3 idle, 4 printing, 5 stopped
        public List<String> reasons = new ArrayList<>();
        public String problem;          // Arabic text when the printer cannot print now
        public String media = "";       // loaded / default paper
        public List<String> formats = new ArrayList<>();
        public String markers = "";     // ink ribbon level, when reported
        public String error;            // Arabic text when the printer could not be reached
    }

    public static final class Result {
        public final boolean ok;
        public final String message;
        Result(boolean ok, String message) { this.ok = ok; this.message = message; }
    }

    /** Receives progress text for the log / notification. */
    public interface Log { void log(String line); }

    private static final AtomicInteger REQUEST_IDS = new AtomicInteger(1);
    private final Config cfg;
    private final Log log;

    public PrinterClient(Config cfg, Log log) {
        this.cfg = cfg;
        this.log = log == null ? s -> {} : log;
    }

    // ------------------------------------------------------------------ attributes / status

    public Ipp.Response attributes(int timeoutMs) throws IOException {
        byte[] req = new Ipp.Writer(Ipp.GET_PRINTER_ATTRIBUTES, REQUEST_IDS.getAndIncrement())
                .group(Ipp.OP)
                .string(Ipp.CHARSET, "attributes-charset", "utf-8")
                .string(Ipp.LANGUAGE, "attributes-natural-language", "en")
                .string(Ipp.URI, "printer-uri", cfg.printerUri())
                .string(Ipp.NAME, "requesting-user-name", "maknoon")
                .string(Ipp.KEYWORD, "requested-attributes", "all")
                .finish();
        Ipp.Response r = Ipp.send(cfg.httpUrl(), req, null, timeoutMs);
        if (!r.ok()) throw new IOException("Get-Printer-Attributes: " + r.statusMessage());
        return r;
    }

    public Status status() {
        Status s = new Status();
        if (!cfg.configured()) { s.error = "لم يتم اختيار الطابعة بعد. افتح تطبيق مكنون للطباعة واضغط بحث."; return s; }
        try {
            fill(s, attributes(6000));
        } catch (IOException e) {
            s.error = "لا أصل إلى الطابعة على " + cfg.host + ". تأكد أنها مشغّلة وعلى نفس شبكة Wi-Fi.";
        }
        return s;
    }

    private static void fill(Status s, Ipp.Response a) {
        s.reachable = true;
        s.name = nz(a.string(Ipp.PRINTER, "printer-name"));
        s.model = nz(a.string(Ipp.PRINTER, "printer-make-and-model"));
        s.state = a.integer(Ipp.PRINTER, "printer-state", 3);
        s.reasons = a.strings(Ipp.PRINTER, "printer-state-reasons");
        s.problem = problem(s.state, s.reasons);
        Media m = chooseMedia(a);
        s.media = m == null ? "" : m.keyword;
        s.formats = a.strings(Ipp.PRINTER, "document-format-supported");
        List<String> names = a.strings(Ipp.PRINTER, "marker-names");
        List<Object> levels = a.values(Ipp.PRINTER, "marker-levels");
        StringBuilder mk = new StringBuilder();
        for (int i = 0; i < levels.size(); i++) {
            Object lv = levels.get(i);
            if (!(lv instanceof Integer) || (Integer) lv < 0) continue;
            if (mk.length() > 0) mk.append(", ");
            mk.append(i < names.size() ? names.get(i) : "ink").append(' ').append(lv).append('%');
        }
        s.markers = mk.toString();
    }

    /** Arabic description of a state that stops printing, or null when the printer can print. */
    static String problem(int state, List<String> reasons) {
        for (String r : reasons) {
            String base = r.replaceAll("-(error|warning|report)$", "");
            boolean blocking = r.endsWith("-error") || r.equals(base);
            if (!blocking) continue;
            switch (base) {
                case "media-empty": case "media-needed": return "انتهى الورق في الطابعة. ضع ورقاً جديداً في الدرج.";
                case "media-jam": return "يوجد ورق عالق في الطابعة.";
                case "marker-supply-empty": case "toner-empty": case "marker-supply-missing":
                    return "انتهى شريط الحبر أو غير موجود. ضع شريطاً جديداً.";
                case "door-open": case "cover-open": case "interlock-open": return "غطاء الطابعة أو درج الحبر مفتوح.";
                case "input-tray-missing": case "media-tray-missing": return "درج الورق غير مركّب.";
                case "offline": case "shutdown": return "الطابعة غير متصلة.";
                case "media-mismatch": case "media-size-mismatch": case "marker-supply-mismatch":
                    return "مقاس الورق لا يطابق شريط الحبر.";
                default: break;
            }
        }
        if (state == 5) {
            for (String r : reasons) if (!r.equals("none") && !r.endsWith("-report")) return "الطابعة متوقفة (" + r + ").";
            return "الطابعة متوقفة.";
        }
        return null;
    }

    // ------------------------------------------------------------------ media

    static final class Media {
        final String keyword;
        final int x, y;  // hundredths of a millimetre, x = short side
        Media(String keyword, int x, int y) { this.keyword = keyword; this.x = Math.min(x, y); this.y = Math.max(x, y); }
    }

    private static final Pattern SIZE = Pattern.compile("(\\d+(?:\\.\\d+)?)x(\\d+(?:\\.\\d+)?)(mm|in)$");

    static Media parseMedia(String keyword) {
        if (keyword == null) return null;
        Matcher m = SIZE.matcher(keyword);
        if (!m.find()) return null;
        double k = m.group(3).equals("in") ? 2540 : 100;
        int a = (int) Math.round(Double.parseDouble(m.group(1)) * k), b = (int) Math.round(Double.parseDouble(m.group(2)) * k);
        if (a <= 0 || b <= 0) return null;
        return new Media(keyword, a, b);
    }

    /** The loaded paper if the printer reports it, else the default, else the closest to a 10x15 photo. */
    static Media chooseMedia(Ipp.Response a) {
        for (String k : a.strings(Ipp.PRINTER, "media-ready")) { Media m = parseMedia(k); if (m != null) return m; }
        Media d = parseMedia(a.string(Ipp.PRINTER, "media-default"));
        if (d != null) return d;
        Media best = null;
        double bestScore = Double.MAX_VALUE;
        for (String k : a.strings(Ipp.PRINTER, "media-supported")) {
            Media m = parseMedia(k);
            if (m == null) continue;
            double score = Math.abs(m.x - 10000) + Math.abs(m.y - 14800);
            if (score < bestScore) { bestScore = score; best = m; }
        }
        return best != null ? best : new Media("jpn_hagaki_100x148mm", 10000, 14800);
    }

    // ------------------------------------------------------------------ printing

    public Result print(ImageSource image) {
        if (!cfg.configured()) return new Result(false, "لم يتم اختيار الطابعة. افتح تطبيق مكنون للطباعة واضغط بحث.");
        Ipp.Response a;
        try {
            a = attributes(8000);
        } catch (IOException e) {
            log.log("attributes failed: " + e);
            return new Result(false, "لا أصل إلى الطابعة. تأكد أنها مشغّلة وعلى نفس شبكة Wi-Fi.");
        }
        Status st = new Status();
        fill(st, a);
        if (st.problem != null) return new Result(false, st.problem);

        // wait for the previous print to finish (SELPHY prints one photo at a time)
        long until = System.currentTimeMillis() + 180_000;
        while (st.state == 4 && System.currentTimeMillis() < until) {
            sleep(3000);
            try { a = attributes(8000); st = new Status(); fill(st, a); } catch (IOException e) { break; }
            if (st.problem != null) return new Result(false, st.problem);
        }

        Media media = chooseMedia(a);
        int dpi = chooseDpi(a);
        int w = Math.round(media.x / 2540f * dpi), h = Math.round(media.y / 2540f * dpi);
        List<String> supported = a.strings(Ipp.PRINTER, "document-format-supported");
        List<String> formats = chooseFormats(supported);
        log.log("printer " + st.model + " media=" + media.keyword + " " + w + "x" + h + "@" + dpi + " formats=" + formats);
        if (formats.isEmpty()) return new Result(false, "الطابعة لا تقبل الصور بصيغة مدعومة (" + supported.toString() + ").");

        String lastError = "";
        for (String format : formats) {
            byte[] doc;
            try {
                doc = render(format, image, w, h, dpi, a);
            } catch (Throwable e) {
                log.log("render failed: " + e);
                return new Result(false, "تعذّر تجهيز الصورة للطباعة.");
            }
            for (int level = 0; level < 3; level++) {      // 0: full options, 1: no media-col, 2: bare
                int busyTries = 0;
                Ipp.Response r;
                while (true) {
                    try {
                        r = Ipp.send(cfg.httpUrl(), printJob(format, media, a, level), doc, 120_000);
                    } catch (IOException e) {
                        log.log("print-job failed: " + e);
                        return new Result(false, "انقطع الاتصال بالطابعة أثناء الإرسال. حاول مرة أخرى.");
                    }
                    if ((r.status == Ipp.SERVER_BUSY || r.status == Ipp.NOT_ACCEPTING) && busyTries++ < 45) { sleep(4000); continue; }
                    break;
                }
                log.log(format + " level " + level + " -> " + String.format("0x%04x", r.status) + " " + r.statusMessage());
                if (r.ok()) {
                    int job = r.integer(Ipp.JOB, "job-id", 0);
                    return new Result(true, "تم إرسال الصورة للطابعة" + (job > 0 ? " (رقم " + job + ")" : ""));
                }
                lastError = r.statusMessage();
                if (r.status == Ipp.FORMAT_NOT_SUPPORTED) break;  // try the next format
                if (r.status == Ipp.ATTRIBUTES_NOT_SUPPORTED || r.status == Ipp.BAD_REQUEST || r.status == Ipp.NOT_POSSIBLE) continue;
                return new Result(false, "رفضت الطابعة الطباعة: " + lastError);
            }
        }
        return new Result(false, "رفضت الطابعة الطباعة: " + lastError);
    }

    private byte[] printJob(String format, Media media, Ipp.Response a, int level) {
        Ipp.Writer w = new Ipp.Writer(Ipp.PRINT_JOB, REQUEST_IDS.getAndIncrement())
                .group(Ipp.OP)
                .string(Ipp.CHARSET, "attributes-charset", "utf-8")
                .string(Ipp.LANGUAGE, "attributes-natural-language", "en")
                .string(Ipp.URI, "printer-uri", cfg.printerUri())
                .string(Ipp.NAME, "requesting-user-name", "maknoon")
                .string(Ipp.NAME, "job-name", "Maknoon photo")
                .string(Ipp.MIME, "document-format", format);
        if (level < 2) {
            w.group(Ipp.JOB);
            List<Object> q = a.values(Ipp.PRINTER, "print-quality-supported");
            if (q.contains(5)) w.integer(Ipp.ENUM, "print-quality", 5);
            if (a.strings(Ipp.PRINTER, "print-color-mode-supported").contains("color"))
                w.string(Ipp.KEYWORD, "print-color-mode", "color");
            List<String> scaling = a.strings(Ipp.PRINTER, "print-scaling-supported");
            String sc = cfg.fill ? "fill" : "fit";
            if (scaling.contains(sc)) w.string(Ipp.KEYWORD, "print-scaling", sc);
            boolean mediaCol = level == 0 && (a.strings(Ipp.PRINTER, "job-creation-attributes-supported").contains("media-col")
                    || !a.values(Ipp.PRINTER, "media-col-supported").isEmpty());
            if (mediaCol) {
                boolean zero = cfg.borderless && supportsZero(a, "media-top-margin-supported") && supportsZero(a, "media-bottom-margin-supported")
                        && supportsZero(a, "media-left-margin-supported") && supportsZero(a, "media-right-margin-supported");
                w.begCollection("media-col");
                w.member("media-size").begCollection("")
                        .member("x-dimension").integer(Ipp.INTEGER, "", media.x)
                        .member("y-dimension").integer(Ipp.INTEGER, "", media.y)
                        .endCollection();
                if (zero) {
                    for (String side : Arrays.asList("media-top-margin", "media-bottom-margin", "media-left-margin", "media-right-margin"))
                        w.member(side).integer(Ipp.INTEGER, "", 0);
                }
                w.endCollection();
            } else if (!a.strings(Ipp.PRINTER, "media-supported").isEmpty()) {
                w.string(Ipp.KEYWORD, "media", media.keyword);
            }
        }
        return w.finish();
    }

    private static boolean supportsZero(Ipp.Response a, String name) {
        for (Object o : a.values(Ipp.PRINTER, name)) if (o instanceof Integer && (Integer) o == 0) return true;
        return false;
    }

    private byte[] render(String format, ImageSource image, int w, int h, int dpi, Ipp.Response a) {
        int quality = a.values(Ipp.PRINTER, "print-quality-supported").contains(5) ? 5 : 4;
        switch (format) {
            case "image/pwg-raster": return RasterEncoder.pwg(image.pixels(w, h, cfg.fill), w, h, dpi, quality);
            case "image/urf": return RasterEncoder.urf(image.pixels(w, h, cfg.fill), w, h, dpi, quality);
            default: return image.jpeg(w, h, cfg.fill);
        }
    }

    List<String> chooseFormats(List<String> supported) {
        List<String> order;
        switch (cfg.format) {
            case "pwg": order = Arrays.asList("image/pwg-raster", "image/urf", "image/jpeg"); break;
            case "urf": order = Arrays.asList("image/urf", "image/pwg-raster", "image/jpeg"); break;
            default: order = Arrays.asList("image/jpeg", "image/pwg-raster", "image/urf"); break;
        }
        List<String> r = new ArrayList<>();
        for (String f : order) if (supported.contains(f)) r.add(f);
        return r;
    }

    /** Printer resolution for raster pages: from the raster capabilities, else 300 dpi (SELPHY native). */
    static int chooseDpi(Ipp.Response a) {
        int best = 0;
        for (Object o : a.values(Ipp.PRINTER, "pwg-raster-document-resolution-supported"))
            if (o instanceof Ipp.Resolution) best = Math.max(best, Math.min(((Ipp.Resolution) o).dpi(), 600));
        if (best > 0) return best;
        for (String u : a.strings(Ipp.PRINTER, "urf-supported")) {
            if (u.startsWith("RS")) {
                for (String part : u.substring(2).split("-")) {
                    try { best = Math.max(best, Math.min(Integer.parseInt(part), 600)); } catch (NumberFormatException ignored) {}
                }
            }
        }
        if (best > 0) return best;
        Object def = a.first(Ipp.PRINTER, "printer-resolution-default");
        if (def instanceof Ipp.Resolution) return Math.min(((Ipp.Resolution) def).dpi(), 600);
        return 300;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** Short English summary of the capabilities, for the app log. */
    public static String describe(Ipp.Response a) {
        Media m = chooseMedia(a);
        return String.format(Locale.US, "%s | media %s | dpi %d | formats %s | borderless %s",
                a.string(Ipp.PRINTER, "printer-make-and-model"), m.keyword, chooseDpi(a),
                a.strings(Ipp.PRINTER, "document-format-supported"),
                supportsZero(a, "media-left-margin-supported") ? "yes" : "no");
    }
}
