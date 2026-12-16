package com.eatrecord.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Stage an original image verbatim before the draft queue accepts ownership. */
final class FoodSourceCopy {
    static final long MAX_ORIGINAL_BYTES = 24_000_000;
    private FoodSourceCopy() { }

    static void copy(InputStream source, File destination, long limit) throws IOException {
        if (source == null || destination.exists()) throw new IOException("Original image destination unavailable");
        File partial = new File(destination.getPath() + ".partial");
        boolean published = false;
        try {
            try (FileOutputStream output = new FileOutputStream(partial)) {
                byte[] buffer = new byte[65536];
                long total = 0;
                int count;
                while ((count = source.read(buffer)) != -1) {
                    total += count;
                    if (total > limit) throw new IOException("Original image exceeds media limit");
                    output.write(buffer, 0, count);
                }
                if (total == 0) throw new IOException("Original image is empty");
                output.flush();
                output.getFD().sync();
            }
            if (destination.exists() || !partial.renameTo(destination)) throw new IOException("Cannot publish original image");
            published = true;
        } finally {
            if (!published) partial.delete();
        }
    }
}
