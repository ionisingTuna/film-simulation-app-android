package dev.mannion.filmroll;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;

/** Independent interpretations, not exact reproductions of commercial stocks. */
enum FilmStock {
    WARM_400("Warm 400", "Warm highlights, soft contrast", new float[]{
        0.90f, 0.07f, 0.03f, 0, 12, 0.04f, 0.91f, 0.03f, 0, 5,
        0.07f, 0.08f, 0.77f, 0, 4, 0, 0, 0, 1, 0}, 4),
    SILVER_400("Silver 400", "Deep black and white, coarse grain", new float[]{
        0.33f, 0.65f, 0.15f, 0, -14, 0.33f, 0.65f, 0.15f, 0, -14,
        0.33f, 0.65f, 0.15f, 0, -14, 0, 0, 0, 1, 0}, 12),
    FADED_SLIDE("Faded Slide", "Lifted blacks and faded blues", new float[]{
        0.84f, 0.05f, 0.01f, 0, 18, 0.07f, 0.80f, 0.04f, 0, 17,
        0.06f, 0.07f, 0.74f, 0, 26, 0, 0, 0, 1, 0}, 6),
    TUNGSTEN_800("Tungsten 800", "Cool shadows, strong colour", new float[]{
        1.08f, -0.04f, -0.03f, 0, -4, -0.06f, 1.10f, -0.02f, 0, 2,
        -0.05f, -0.04f, 1.15f, 0, 10, 0, 0, 0, 1, 0}, 9);

    final String label, note;
    private final float[] matrix;
    private final int grain;
    FilmStock(String label, String note, float[] matrix, int grain) {
        this.label = label; this.note = note; this.matrix = matrix; this.grain = grain;
    }

    Bitmap develop(Bitmap source) {
        int w = source.getWidth(), h = source.getHeight();
        Bitmap result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            paint.setColorFilter(new ColorMatrixColorFilter(matrix));
            new Canvas(result).drawBitmap(source, 0, 0, paint);
            int[] row = new int[w];
            int seed = 0x37e4b98c;
            for (int y = 0; y < h; y++) {
                result.getPixels(row, 0, w, 0, y, w, 1);
                for (int x = 0; x < w; x++) {
                    seed ^= seed << 13; seed ^= seed >>> 17; seed ^= seed << 5;
                    int pixel = row[x], red = pixel >>> 16 & 255, green = pixel >>> 8 & 255, blue = pixel & 255;
                    int luminance = (red + green * 2 + blue) >> 2;
                    int density = 256 - Math.abs(128 - luminance);
                    int delta = ((seed >>> 24) - 128) * grain * density / 32768;
                    row[x] = 0xff000000 | clip(red + delta) << 16 | clip(green + delta) << 8 | clip(blue + delta);
                }
                result.setPixels(row, 0, w, 0, y, w, 1);
            }
            return result;
        } catch (RuntimeException | OutOfMemoryError error) {
            result.recycle();
            throw error;
        }
    }

    private static int clip(int value) { return Math.max(0, Math.min(255, value)); }
}
