package com.eatrecord.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import java.io.IOException;

/** Save higher-resolution pixels while keeping the existing edit-grid coordinates in cutoutRect. */
final class FoodCutoutImage {
    static final class Cropped {
        final Bitmap bitmap;
        final Rect bounds;
        Cropped(Bitmap bitmap, Rect bounds) { this.bitmap = bitmap; this.bounds = bounds; }
    }

    private FoodCutoutImage() { }

    static Cropped render(Bitmap source, Bitmap mask, int gridWidth, int gridHeight, boolean requireSubject)
            throws IOException {
        Bitmap reference = Bitmap.createScaledBitmap(mask, gridWidth, gridHeight, true);
        Rect bounds;
        try {
            bounds = cropBounds(reference, requireSubject);
        } finally {
            if (reference != mask) reference.recycle();
        }
        float scaleX = source.getWidth() / (float) gridWidth;
        float scaleY = source.getHeight() / (float) gridHeight;
        int width = Math.max(1, Math.round(bounds.width() * scaleX));
        int height = Math.max(1, Math.round(bounds.height() * scaleY));
        Bitmap result = FoodImageIO.colorBitmap(source, width, height);
        try {
            float stepX = width / (float) bounds.width(), stepY = height / (float) bounds.height();
            RectF aligned = new RectF(-bounds.left * stepX, -bounds.top * stepY,
                    (gridWidth - bounds.left) * stepX, (gridHeight - bounds.top) * stepY);
            Canvas canvas = new Canvas(result);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(source, null, aligned, paint);
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            canvas.drawBitmap(mask, null, aligned, paint);
            return new Cropped(result, bounds);
        } catch (RuntimeException | OutOfMemoryError failed) {
            result.recycle();
            throw failed;
        }
    }

    private static Rect cropBounds(Bitmap mask, boolean requireSubject) throws IOException {
        int width = mask.getWidth(), height = mask.getHeight();
        int left = width, top = height, right = -1, bottom = -1, count = 0;
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            mask.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                if (Color.alpha(row[x]) <= 24) continue;
                left = Math.min(left, x);
                right = Math.max(right, x);
                top = Math.min(top, y);
                bottom = y;
                count++;
            }
        }
        if (right < left || requireSubject && count < width * height / 100) {
            throw new IOException(requireSubject ? "主体不清晰，已保留原照片" : "贴纸已被擦空，请恢复部分主体");
        }
        return new Rect(Math.max(0, left - 8), Math.max(0, top - 8),
                Math.min(width, right + 9), Math.min(height, bottom + 9));
    }
}
