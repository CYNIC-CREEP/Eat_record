package com.eatrecord.app;

final class FoodMaskCleanupTest {
    public static void main(String[] args) {
        int[] scores = new int[256];
        for (int a = 0; a < scores.length; ++a) scores[a] = a << 24;
        FoodMaskCleanup.classifyScores(scores);
        for (int a = 0; a < scores.length; ++a)
            require((scores[a] >>> 24) == (a >= 115 ? 255 : 0), "model score " + a);
        int[] compact = new int[16 * 16];
        paint(compact,16,3,3,10,10,255);
        compact[8*16+8] = 0;
        int[] contour = FoodMaskCleanup.heldContour(compact,16,16);
        for (int value : contour) require(value == 0 || value == -1, "no residual transparency");
        require(contour[16*32+16] == -1 && contour[16*32+5] == 0 && contour[16*32+6] == -1, "hard smooth edge");
        int side = 512;
        int[] pixels = new int[side * side];
        paint(pixels, side, 120, 180, 140, 194, 255);
        paint(pixels, side, 109, 162, 9, 11, 77);
        paint(pixels, side, 113, 165, 1, 1, 188);
        paint(pixels, side, 104, 157, 1, 1, 9);
        paint(pixels, side, 119, 220, 1, 90, 12);
        paint(pixels, side, 300, 275, 32, 36, 196);
        for (int i = 0; i < 70; i++) pixels[(180 - i) * side + 259 + i] = 0xb2ffffff;
        require(FoodMaskCleanup.removeIslands(pixels, side, side), "detached speck changed");
        require((pixels[165 * side + 113] >>> 24) == 0, "weak cluster with one opaque pixel removed");
        require((pixels[157 * side + 104] >>> 24) == 0, "unsupported faint fringe removed");
        require((pixels[245 * side + 119] >>> 24) == 12, "cup's translucent boundary retained");
        require((pixels[111 * side + 328] >>> 24) == 178, "connected diagonal spoon retained");
        require((pixels[303 * side + 315] >>> 24) == 196, "separate large foreground retained");
        require(!FoodMaskCleanup.removeIslands(pixels, side, side), "cleanup is idempotent");
        System.out.println("Food alpha cleanup: 1288 checks passed");
    }

    private static void paint(int[] pixels, int side, int x, int y, int width, int height, int alpha) {
        for (int row = y; row < y + height; row++) {
            for (int column = x; column < x + width; column++) pixels[row * side + column] = (alpha << 24) | 0xffffff;
        }
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
