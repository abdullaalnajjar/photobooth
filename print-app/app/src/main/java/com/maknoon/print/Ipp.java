package com.maknoon.print;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal IPP/2.0 encoder, decoder and HTTP transport (RFC 8010 / 8011). No Android dependencies. */
public final class Ipp {
    private Ipp() {}

    // delimiter tags
    public static final int OP = 0x01, JOB = 0x02, END = 0x03, PRINTER = 0x04, UNSUPPORTED_GROUP = 0x05;
    // value tags
    public static final int INTEGER = 0x21, BOOLEAN = 0x22, ENUM = 0x23, OCTETS = 0x30, DATETIME = 0x31,
            RESOLUTION = 0x32, RANGE = 0x33, BEG_COLLECTION = 0x34, TEXT_LANG = 0x35, NAME_LANG = 0x36,
            END_COLLECTION = 0x37, TEXT = 0x41, NAME = 0x42, KEYWORD = 0x44, URI = 0x45, URI_SCHEME = 0x46,
            CHARSET = 0x47, LANGUAGE = 0x48, MIME = 0x49, MEMBER_NAME = 0x4A;
    // operations
    public static final int PRINT_JOB = 0x0002, GET_JOB_ATTRIBUTES = 0x0009, GET_PRINTER_ATTRIBUTES = 0x000B;
    // status codes
    public static final int BAD_REQUEST = 0x0400, NOT_POSSIBLE = 0x0404, FORMAT_NOT_SUPPORTED = 0x040A,
            ATTRIBUTES_NOT_SUPPORTED = 0x040B, SERVER_BUSY = 0x0507, NOT_ACCEPTING = 0x0506;

    // ------------------------------------------------------------------ writer

    /** Builds an IPP request body. */
    public static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        public Writer(int operation, int requestId) {
            out.write(2); out.write(0);                 // version 2.0
            u16(operation); u32(requestId);
        }

        public Writer group(int tag) { out.write(tag); return this; }

        public Writer string(int tag, String name, String value) {
            return raw(tag, name, value.getBytes(StandardCharsets.UTF_8));
        }

        public Writer integer(int tag, String name, int value) {
            byte[] b = {(byte) (value >>> 24), (byte) (value >>> 16), (byte) (value >>> 8), (byte) value};
            return raw(tag, name, b);
        }

        public Writer bool(String name, boolean v) { return raw(BOOLEAN, name, new byte[]{(byte) (v ? 1 : 0)}); }

        public Writer raw(int tag, String name, byte[] value) {
            byte[] n = name.getBytes(StandardCharsets.UTF_8);
            out.write(tag); u16(n.length); out.write(n, 0, n.length);
            u16(value.length); out.write(value, 0, value.length);
            return this;
        }

        /** Additional value for the previous attribute (1setOf). */
        public Writer extra(int tag, String value) { return string(tag, "", value); }

        public Writer begCollection(String name) { return raw(BEG_COLLECTION, name, new byte[0]); }
        public Writer member(String memberName) { return string(MEMBER_NAME, "", memberName); }
        public Writer endCollection() { return raw(END_COLLECTION, "", new byte[0]); }

        public byte[] finish() { out.write(END); return out.toByteArray(); }

        private void u16(int v) { out.write(v >>> 8); out.write(v); }
        private void u32(int v) { u16(v >>> 16); u16(v & 0xffff); }
    }

    // ------------------------------------------------------------------ response

    public static final class Resolution {
        public final int x, y, units; // units: 3 = dpi, 4 = dpcm
        Resolution(int x, int y, int units) { this.x = x; this.y = y; this.units = units; }
        public int dpi() { return units == 4 ? Math.round(x * 2.54f) : x; }
        @Override public String toString() { return x + "x" + y + (units == 4 ? "dpcm" : "dpi"); }
    }

    public static final class Group {
        public final int tag;
        public final Map<String, List<Object>> attrs = new LinkedHashMap<>();
        Group(int tag) { this.tag = tag; }
    }

    public static final class Response {
        public int version, status, requestId;
        public final List<Group> groups = new ArrayList<>();

        public boolean ok() { return status < 0x0100; }

        /** All values of an attribute in the first group of that tag that has it. */
        public List<Object> values(int groupTag, String name) {
            for (Group g : groups) if (g.tag == groupTag && g.attrs.containsKey(name)) return g.attrs.get(name);
            return new ArrayList<>();
        }

        public Object first(int groupTag, String name) {
            List<Object> v = values(groupTag, name);
            return v.isEmpty() ? null : v.get(0);
        }

        public String string(int groupTag, String name) {
            Object o = first(groupTag, name);
            return o == null ? null : o.toString();
        }

        public int integer(int groupTag, String name, int def) {
            Object o = first(groupTag, name);
            return o instanceof Integer ? (Integer) o : def;
        }

        public List<String> strings(int groupTag, String name) {
            List<String> r = new ArrayList<>();
            for (Object o : values(groupTag, name)) r.add(String.valueOf(o));
            return r;
        }

        public String statusMessage() {
            String m = string(OP, "status-message");
            return m != null ? m : String.format("0x%04x", status);
        }
    }

    public static Response parse(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(data));
        Response r = new Response();
        r.version = in.readUnsignedShort();
        r.status = in.readUnsignedShort();
        r.requestId = in.readInt();
        Group group = null;
        String lastName = null;
        while (true) {
            int tag = in.read();
            if (tag < 0 || tag == END) break;
            if (tag < 0x10) { group = new Group(tag); r.groups.add(group); lastName = null; continue; }
            int nameLen = in.readUnsignedShort();
            String name = nameLen == 0 ? lastName : str(readN(in, nameLen));
            int valueLen = in.readUnsignedShort();
            byte[] value = readN(in, valueLen);
            Object v = tag == BEG_COLLECTION ? parseCollection(in) : decode(tag, value);
            if (group == null) { group = new Group(OP); r.groups.add(group); }
            if (name == null) continue;
            List<Object> list = group.attrs.get(name);
            if (list == null || nameLen != 0) { list = new ArrayList<>(); group.attrs.put(name, list); }
            list.add(v);
            lastName = name;
        }
        return r;
    }

    private static Map<String, List<Object>> parseCollection(DataInputStream in) throws IOException {
        Map<String, List<Object>> map = new LinkedHashMap<>();
        String member = null;
        while (true) {
            int tag = in.read();
            if (tag < 0) throw new IOException("truncated collection");
            int nameLen = in.readUnsignedShort();
            readN(in, nameLen);
            int valueLen = in.readUnsignedShort();
            byte[] value = readN(in, valueLen);
            if (tag == END_COLLECTION) return map;
            if (tag == MEMBER_NAME) { member = str(value); continue; }
            Object v = tag == BEG_COLLECTION ? parseCollection(in) : decode(tag, value);
            if (member == null) continue;
            List<Object> list = map.get(member);
            if (list == null) { list = new ArrayList<>(); map.put(member, list); }
            list.add(v);
        }
    }

    private static Object decode(int tag, byte[] v) {
        switch (tag) {
            case INTEGER: case ENUM:
                return v.length == 4 ? ((v[0] & 0xff) << 24) | ((v[1] & 0xff) << 16) | ((v[2] & 0xff) << 8) | (v[3] & 0xff) : 0;
            case BOOLEAN: return v.length > 0 && v[0] != 0;
            case RESOLUTION:
                if (v.length == 9) return new Resolution(int32(v, 0), int32(v, 4), v[8]);
                return null;
            case RANGE:
                if (v.length == 8) return new int[]{int32(v, 0), int32(v, 4)};
                return null;
            case OCTETS: case DATETIME: return v;
            default: return str(v);
        }
    }

    private static int int32(byte[] v, int o) {
        return ((v[o] & 0xff) << 24) | ((v[o + 1] & 0xff) << 16) | ((v[o + 2] & 0xff) << 8) | (v[o + 3] & 0xff);
    }

    private static byte[] readN(DataInputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }

    private static String str(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    // ------------------------------------------------------------------ transport

    /** POSTs an IPP request (with optional document data appended) and parses the response. */
    public static Response send(String httpUrl, byte[] request, byte[] document, int readTimeoutMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(httpUrl).openConnection();
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(8000);
            c.setReadTimeout(readTimeoutMs);
            c.setUseCaches(false);
            c.setRequestProperty("Content-Type", "application/ipp");
            c.setRequestProperty("Accept-Encoding", "identity");
            long len = request.length + (document == null ? 0 : document.length);
            c.setFixedLengthStreamingMode(len);
            try (OutputStream os = c.getOutputStream()) {
                os.write(request);
                if (document != null) os.write(document);
            }
            int http = c.getResponseCode();
            if (http != 200) throw new IOException("HTTP " + http);
            try (InputStream is = c.getInputStream()) {
                return parse(readAll(is));
            }
        } finally {
            c.disconnect();
        }
    }

    static byte[] readAll(InputStream is) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = is.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }
}
