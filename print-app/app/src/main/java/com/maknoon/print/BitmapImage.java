package com.maknoon.print;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;

import java.io.ByteArrayOutputStream;

/** ImageSource backed by an Android Bitmap. */
final class BitmapImage implements ImageSource {
    private final Bitmap src;

    BitmapImage(Bitmap src) { this.src = src; }

    static BitmapImage decode(byte[] data) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (b == null) throw new IllegalArgumentException("not an image");
        return new BitmapImage(b);
    }

    /** Rotates the photo to the page orientation and scales it to fill (crop) or fit (white borders). */
    private Bitmap render(int w, int h, boolean fill) {
        boolean rotate = (src.getWidth() > src.getHeight()) != (w > h);
        float sw = rotate ? src.getHeight() : src.getWidth();
        float sh = rotate ? src.getWidth() : src.getHeight();
        float k = fill ? Math.max(w / sw, h / sh) : Math.min(w / sw, h / sh);
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(Color.WHITE);
        Matrix m = new Matrix();
        m.postTranslate(-src.getWidth() / 2f, -src.getHeight() / 2f);
        if (rotate) m.postRotate(90);
        m.postScale(k, k);
        m.postTranslate(w / 2f, h / 2f);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        c.drawBitmap(src, m, p);
        return out;
    }

    @Override
    public int[] pixels(int w, int h, boolean fill) {
        Bitmap b = render(w, h, fill);
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        b.recycle();
        return px;
    }

    @Override
    public byte[] jpeg(int w, int h, boolean fill) {
        Bitmap b = render(w, h, fill);
        ByteArrayOutputStream out = new ByteArrayOutputStream(w * h / 2);
        b.compress(Bitmap.CompressFormat.JPEG, 97, out);
        b.recycle();
        return out.toByteArray();
    }
}
