package com.eatrecord.app;

/** A few detached pixels must not seed a full-width sticker border. */
final class FoodMaskCleanup {
    private static final int EDGE_ALPHA = 16;
    private static final int CORE_ALPHA = 128;

    private FoodMaskCleanup() { }

    // Keep the existing 0.45 decision boundary. Only the final resampling step
    // antialiases the outline. Never threshold manual strokes or saved photos.
    static void classifyScores(int[] pixels) {
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = (pixels[i] >>> 24) >= 115 ? 0xffffffff : 0x00ffffff;
        }
    }

    static int[] heldContour(int[] pixels, int width, int height) {
        // 3x3 tent coverage in [0,16], followed by sampling at +/- 1/4 px.
        // The outside row and column are empty by the held-subject contract.
        byte[] coverage = new byte[pixels.length];
        int[] output = new int[pixels.length * 4];
        for (int y = 1; y < height - 1; ++y) {
            for (int x = 1; x < width - 1; ++x) {
                int i = y * width + x;
                int sum = 0;
                for (int row = i - width; row <= i + width; row += width) {
                    int line = (pixels[row-1] >>> 31) + 2 * (pixels[row] >>> 31) + (pixels[row+1] >>> 31);
                    sum += row == i ? line * 2 : line;
                }
                coverage[i] = (byte)sum;
            }
        }
        for (int y = 1; y < height - 1; ++y) {
            for (int x = 1; x < width - 1; ++x) {
                int i = y * width + x;
                if (coverage[i] == 0) continue;
                int start = y * width * 4 + x * 2;
                for (int dy = 0; dy <= 1; ++dy) {
                    int v = dy == 0 ? -width : width;
                    for (int dx = 0; dx <= 1; ++dx) {
                        int u = dx == 0 ? -1 : 1;
                        int value = 9 * coverage[i] + 3 * (coverage[i+u] + coverage[i+v]) + coverage[i+u+v];
                        if (value >= 128) output[start + 2 * width * dy + dx] = 0xffffffff;
                    }
                }
            }
        }
        return output;
    }

    static boolean removeIslands(int[] pixels, int width, int height) {
        int minimumCore = Math.max(4, pixels.length / 2000);
        int[] component = new int[pixels.length];
        byte[] state = new byte[pixels.length];
        boolean changed = false;
        for (int seed = 0; seed < pixels.length; seed++) {
            if (state[seed] != 0 || (pixels[seed] >>> 24) <= EDGE_ALPHA) continue;
            int head = 0, size = 1, core = 0;
            state[seed] = 1;
            component[0] = seed;
            while (head < size) {
                int at = component[head++];
                if ((pixels[at] >>> 24) >= CORE_ALPHA) core++;
                int x = at % width, y = at / width;
                for (int row = Math.max(0, y - 1); row <= Math.min(height - 1, y + 1); row++) {
                    for (int column = Math.max(0, x - 1); column <= Math.min(width - 1, x + 1); column++) {
                        int near = row * width + column;
                        if (state[near] == 0 && (pixels[near] >>> 24) > EDGE_ALPHA) {
                            state[near] = 1;
                            component[size++] = near;
                        }
                    }
                }
            }
            if (core < minimumCore) {
                for (int i = 0; i < size; i++) {
                    state[component[i]] = 2;
                    pixels[component[i]] = 0;
                }
                changed = true;
            }
        }
        // Keep antialiasing beside real content. Very faint, unsupported pixels cannot
        // enlarge the crop or survive on their own after the component is gone.
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int at = y * width + x, alpha = pixels[at] >>> 24;
                if (alpha == 0 || alpha > EDGE_ALPHA) continue;
                boolean supported = false;
                for (int row = Math.max(0, y - 1); !supported && row <= Math.min(height - 1, y + 1); row++) {
                    for (int column = Math.max(0, x - 1); column <= Math.min(width - 1, x + 1); column++) {
                        if (state[row * width + column] == 1) {
                            supported = true;
                            break;
                        }
                    }
                }
                if (!supported) {
                    pixels[at] = 0;
                    changed = true;
                }
            }
        }
        return changed;
    }
}
