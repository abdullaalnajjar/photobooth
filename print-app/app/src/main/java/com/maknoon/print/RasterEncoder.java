package com.maknoon.print;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Encodes one 24-bit sRGB page as PWG Raster (PWG 5102.4) or Apple Raster ("URF").
 * Both use the same run-length scheme: a line-repeat byte, then runs where 0..127 means
 * "repeat the next pixel n+1 times" and 129..255 means "257-n literal pixels follow".
 */
public final class RasterEncoder {
    private RasterEncoder() {}

    /** @param pixels ARGB, row-major, width*height */
    public static byte[] pwg(int[] pixels, int width, int height, int dpi, int quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(width * height);
        out.write('R'); out.write('a'); out.write('S'); out.write('2');
        byte[] h = new byte[1796];
        putStr(h, 0, "PwgRaster");                     // MediaClass
        putInt(h, 276, dpi); putInt(h, 280, dpi);        // HWResolution
        putInt(h, 340, 1);                               // NumCopies
        putInt(h, 352, Math.round(width * 72f / dpi));   // PageSize (points)
        putInt(h, 356, Math.round(height * 72f / dpi));
        putInt(h, 372, width);                           // cupsWidth
        putInt(h, 376, height);                          // cupsHeight
        putInt(h, 384, 8);                               // cupsBitsPerColor
        putInt(h, 388, 24);                              // cupsBitsPerPixel
        putInt(h, 392, width * 3);                       // cupsBytesPerLine
        putInt(h, 396, 0);                               // cupsColorOrder: chunky
        putInt(h, 400, 19);                              // cupsColorSpace: sRGB
        putInt(h, 420, 3);                               // cupsNumColors
        putInt(h, 452, 1);                               // TotalPageCount
        putInt(h, 456, 1);                               // CrossFeedTransform
        putInt(h, 460, 1);                               // FeedTransform
        putInt(h, 464, 0); putInt(h, 468, 0);            // ImageBox left/top
        putInt(h, 472, width); putInt(h, 476, height);   // ImageBox right/bottom
        putInt(h, 480, 0xFFFFFF);                        // AlternatePrimary (white)
        putInt(h, 484, quality);                         // PrintQuality
        putStr(h, 1668, "perceptual");                   // cupsRenderingIntent
        out.write(h, 0, h.length);
        encodeLines(out, pixels, width, height);
        return out.toByteArray();
    }

    public static byte[] urf(int[] pixels, int width, int height, int dpi, int quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(width * height);
        byte[] fh = new byte[12];
        byte[] magic = "UNIRAST".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(magic, 0, fh, 0, magic.length);   // byte 7 stays 0
        putInt(fh, 8, 1);                                  // page count
        out.write(fh, 0, fh.length);
        byte[] ph = new byte[32];
        ph[0] = 24;              // bits per pixel
        ph[1] = 1;               // color space: sRGB
        ph[2] = 1;               // duplex: simplex
        ph[3] = (byte) quality;  // 3 draft, 4 normal, 5 high
        putInt(ph, 12, width);
        putInt(ph, 16, height);
        putInt(ph, 20, dpi);
        out.write(ph, 0, ph.length);
        encodeLines(out, pixels, width, height);
        return out.toByteArray();
    }

    private static void encodeLines(ByteArrayOutputStream out, int[] px, int w, int h) {
        byte[] buf = new byte[w * 4 + 16];
        int y = 0;
        while (y < h) {
            int repeat = 1;
            while (y + repeat < h && repeat < 256 && sameRow(px, w, y, y + repeat)) repeat++;
            out.write(repeat - 1);
            int n = encodeRow(px, y * w, w, buf);
            out.write(buf, 0, n);
            y += repeat;
        }
    }

    private static boolean sameRow(int[] px, int w, int a, int b) {
        int oa = a * w, ob = b * w;
        for (int i = 0; i < w; i++) if (((px[oa + i] ^ px[ob + i]) & 0xFFFFFF) != 0) return false;
        return true;
    }

    private static int encodeRow(int[] px, int off, int w, byte[] buf) {
        int p = 0, x = 0;
        while (x < w) {
            int c = px[off + x] & 0xFFFFFF;
            int run = 1;
            while (x + run < w && run < 128 && (px[off + x + run] & 0xFFFFFF) == c) run++;
            if (run > 1) {
                buf[p++] = (byte) (run - 1);
                p = rgb(buf, p, c);
                x += run;
                continue;
            }
            // literal run: until the next pair of equal pixels, max 127 pixels (never emit 128)
            int start = x, lit = 1;
            x++;
            while (x < w && lit < 127) {
                int cur = px[off + x] & 0xFFFFFF;
                if (x + 1 < w && (px[off + x + 1] & 0xFFFFFF) == cur) break;
                lit++; x++;
            }
            if (lit == 1) buf[p++] = 0;
            else buf[p++] = (byte) (257 - lit);
            for (int i = 0; i < lit; i++) p = rgb(buf, p, px[off + start + i]);
        }
        return p;
    }

    private static int rgb(byte[] b, int p, int c) {
        b[p++] = (byte) (c >> 16); b[p++] = (byte) (c >> 8); b[p++] = (byte) c;
        return p;
    }

    private static void putInt(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24); b[o + 1] = (byte) (v >>> 16); b[o + 2] = (byte) (v >>> 8); b[o + 3] = (byte) v;
    }

    private static void putStr(byte[] b, int o, String s) {
        byte[] v = s.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(v, 0, b, o, Math.min(v.length, 63));
    }
}
