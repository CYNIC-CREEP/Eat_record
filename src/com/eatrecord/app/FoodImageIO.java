package com.eatrecord.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorSpace;
import android.graphics.Matrix;
import android.media.ExifInterface;
import java.io.File;

/** Bounded working decodes with orientation and color-space metadata retained. */
final class FoodImageIO {
    static final int CUTOUT_EDGE = 2048;
    static final int EDITOR_EDGE = 1024;
    static final int VIEWER_EDGE = 4096;
    private FoodImageIO() { }

    static Bitmap decode(File file, int target) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try {
            if (file == null || !file.isFile()) return null;
            BitmapFactory.decodeFile(file.getPath(), bounds);
        } catch (RuntimeException | OutOfMemoryError unavailable) {
            return null;
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int edge = Math.max(128, target);
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / ((long) sample * 2) >= edge
                || (long) bounds.outWidth * bounds.outHeight / ((long) sample * sample) > 16000000) sample *= 2;
        for (int attempt = 0; attempt < 3; attempt++, sample *= 2) {
            Bitmap current = null;
            try {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = sample;
                options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                current = BitmapFactory.decodeFile(file.getPath(), options);
                if (current == null) return null;
                int orientation = 1;
                try { orientation = new ExifInterface(file.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1); }
                catch (Exception unsupportedMetadata) { }
                Matrix transform = orientation(orientation);
                if (!transform.isIdentity()) {
                    Bitmap oriented = Bitmap.createBitmap(current, 0, 0, current.getWidth(), current.getHeight(), transform, true);
                    if (oriented != current) current.recycle();
                    current = oriented;
                }
                Bitmap scaled = fit(current, edge);
                if (scaled != current) current.recycle();
                current = scaled;
                return current;
            } catch (OutOfMemoryError memory) {
                if (current != null && !current.isRecycled()) current.recycle();
            } catch (RuntimeException failure) {
                if (current != null && !current.isRecycled()) current.recycle();
                return null;
            }
        }
        return null;
    }

    static Bitmap fit(Bitmap image, int edge) {
        int longest = Math.max(image.getWidth(), image.getHeight());
        if (longest <= edge) return image;
        return Bitmap.createScaledBitmap(image, scaledDimension(image.getWidth(), longest, edge),
                scaledDimension(image.getHeight(), longest, edge), true);
    }

    static int scaledDimension(int dimension, int longest, int edge) {
        return Math.max(1, Math.round(dimension * Math.min(1f, edge / (float) longest)));
    }

    static Bitmap colorBitmap(Bitmap source, int width, int height) {
        ColorSpace color = source.getColorSpace();
        if (!(color instanceof ColorSpace.Rgb) || ((ColorSpace.Rgb) color).getTransferParameters() == null) {
            color = ColorSpace.get(ColorSpace.Named.SRGB);
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, true, color);
    }

    private static Matrix orientation(int value) {
        Matrix matrix = new Matrix();
        if (value == 2) matrix.setScale(-1, 1);
        else if (value == 3) matrix.setRotate(180);
        else if (value == 4) matrix.setScale(1, -1);
        else if (value == 5) { matrix.setRotate(90); matrix.postScale(-1, 1); }
        else if (value == 6) matrix.setRotate(90);
        else if (value == 7) { matrix.setRotate(270); matrix.postScale(-1, 1); }
        else if (value == 8) matrix.setRotate(270);
        return matrix;
    }
}
