package com.maknoon.print;

/**
 * A photo that can be rendered to an exact page size. Implementations rotate the photo to the
 * page orientation, then scale it to fill (crop) or fit (white borders) the page.
 */
public interface ImageSource {
    /** ARGB pixels, row-major, exactly width*height. */
    int[] pixels(int width, int height, boolean fill);

    /** A high-quality JPEG of exactly width x height. */
    byte[] jpeg(int width, int height, boolean fill);
}
