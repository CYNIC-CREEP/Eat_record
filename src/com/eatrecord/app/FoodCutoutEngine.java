package com.eatrecord.app;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.*;
import org.json.*;
import java.io.*;
import java.security.MessageDigest;

/** One inference at a time. Model hashes are checked before loading native code. */
public final class FoodCutoutEngine {
    private static boolean loaded;
    private static Rect lastBounds;
    private static String lastModel = "";
    private static boolean lastFallback;
    public static synchronized Rect lastBounds() { return lastBounds == null ? null : new Rect(lastBounds); }
    public static synchronized String lastModel() { return lastModel; }
    public static synchronized boolean wasFallback() { return lastFallback; }
    private static native boolean loadCutoutModel(String modelPath, int mode);
    private static native Bitmap cutoutFood(Bitmap bitmap, boolean[] heldSubject);
    private static native Bitmap refineFood(Bitmap bitmap, Bitmap baseline, String encoderPath, String decoderPath, boolean heldSubject);
    private static native Bitmap selectFood(Bitmap bitmap, Bitmap baseline, String encoderPath, String decoderPath,
                                           float left, float top, float right, float bottom);
    private static native boolean usedFocusedRefinement();
    private static native void releaseCutoutModel();
    public static synchronized Bitmap create(Context context, Bitmap source) throws Exception {
        lastBounds = null; lastModel = ""; lastFallback = false;
        ensureNativeLoaded();
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        if (manager != null) manager.getMemoryInfo(memory);
        // Quality is the default on 4/6GB phones too. An old slow-inference flag
        // must not permanently force the tiny model after an app upgrade.
        boolean small = manager != null && (manager.isLowRamDevice() || memory.lowMemory
                || (memory.availMem > 0 && memory.availMem < 550L * 1024 * 1024));
        try { return infer(context, source, small); }
        catch (OutOfMemoryError | RuntimeException e) {
            releaseCutoutModel();
            if (!small) return infer(context, source, true);
            throw new IOException("本机内存不足，已保留原照片");
        } catch (Exception e) {
            releaseCutoutModel();
            if (!small) return infer(context, source, true);
            throw e;
        } finally { releaseCutoutModel(); }
    }
    private static void ensureNativeLoaded() {
        if (loaded) return;
        System.loadLibrary("MNN");
        System.loadLibrary("eatvision");
        loaded = true;
    }

    /** The caller owns source/mask snapshots and accepts the result only for its current editor. */
    static synchronized Bitmap select(Context context, Bitmap source, Bitmap baseline, RectF box) throws Exception {
        if (box.width() < .02f || box.height() < .02f || box.left < 0 || box.top < 0
                || box.right > 1 || box.bottom > 1) throw new IOException("请框住完整的食物和盘碗");
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        if (manager != null) {
            manager.getMemoryInfo(memory);
            if (memory.lowMemory || memory.availMem < 850L * 1024 * 1024) {
                throw new IOException("当前可用内存不足，请稍后重试或使用画笔修整");
            }
        }
        ensureNativeLoaded();
        JSONObject manifest;
        try (InputStream input = context.getAssets().open("models/model_manifest.json")) {
            manifest = new JSONObject(FoodAnalysisClient.readLimited(input, 16384));
        }
        JSONObject refiner = manifest.getJSONObject("refiner");
        File encoder = modelFile(context, refiner.getJSONObject("encoder"));
        File decoder = modelFile(context, refiner.getJSONObject("decoder"));
        Bitmap selected = selectFood(source, baseline, encoder.getAbsolutePath(), decoder.getAbsolutePath(),
                box.left, box.top, box.right, box.bottom);
        if (selected == null) throw new IOException("暂未找到清晰主体，请调整框选范围");
        try {
            if (!selected.isMutable()) {
                Bitmap mutable = selected.copy(Bitmap.Config.ARGB_8888, true);
                selected.recycle();
                selected = mutable;
                if (selected == null) throw new OutOfMemoryError();
            }
            cleanMask(selected);
            return selected;
        } catch (RuntimeException | OutOfMemoryError failure) {
            if (selected != null && !selected.isRecycled()) selected.recycle();
            throw failure;
        }
    }
    private static Bitmap infer(Context c, Bitmap source, boolean small) throws Exception {
        JSONObject manifest;
        try (InputStream in = c.getAssets().open("models/model_manifest.json")) {
            manifest = new JSONObject(FoodAnalysisClient.readLimited(in, 16384));
        }
        JSONObject model = manifest.getJSONObject(small ? "small" : "full");
        File file = modelFile(c, model);
        if (!loadCutoutModel(file.getAbsolutePath(), small ? 0 : 1)) {
            throw new IOException("本地抠图暂不可用");
        }
        Bitmap input = FoodImageIO.fit(source, FoodImageIO.EDITOR_EDGE);
        Bitmap mask = null;
        boolean refined = false, focused = false;
        try {
            boolean[] heldSubject = new boolean[1];
            mask = cutoutFood(input, heldSubject);
            focused = heldSubject[0];
            if (mask == null) throw new IOException("没有找到清晰的主体");
            releaseCutoutModel();
            if (!small && manifest.has("refiner")) {
                ActivityManager manager=(ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE);
                ActivityManager.MemoryInfo memory=new ActivityManager.MemoryInfo();
                if(manager!=null)manager.getMemoryInfo(memory);
                if(manager==null || (!memory.lowMemory && memory.availMem>=850L*1024*1024)) {
                    try {
                        JSONObject refiner=manifest.getJSONObject("refiner");
                        File encoder=modelFile(c,refiner.getJSONObject("encoder"));
                        File decoder=modelFile(c,refiner.getJSONObject("decoder"));
                        Bitmap enclosing=refineFood(input,mask,encoder.getAbsolutePath(),decoder.getAbsolutePath(),heldSubject[0]);
                        if(enclosing!=null){mask.recycle();mask=enclosing;refined=true;focused=usedFocusedRefinement();}
                    } catch(Exception | OutOfMemoryError ignored) {
                        // The validated baseline remains usable if this optional stage fails.
                    }
                }
            }
            if (!mask.isMutable()) {
                Bitmap mutable = mask.copy(Bitmap.Config.ARGB_8888, true);
                mask.recycle(); mask = mutable;
                if (mask == null) throw new IOException("无法创建蒙版");
            }
            cleanMask(mask);
            if (heldSubject[0]) {
                Bitmap contour = heldContour(mask);
                mask.recycle();
                mask = contour;
            }
            FoodCutoutImage.Cropped output = FoodCutoutImage.render(small ? input : source, mask,
                    input.getWidth(), input.getHeight(), true);
            lastBounds = output.bounds;
            lastModel = small ? "U²-NetP FP16 · 320" : refined ? "IS-Net + EdgeTAM FP16 · 1024" : "IS-Net FP16 · 512";
            if(focused)lastModel += " · 主体聚焦";
            lastFallback = small;
            return output.bitmap;
        } finally { if (mask != null) mask.recycle(); if (input != source) input.recycle(); releaseCutoutModel(); }
    }
    private static File modelFile(Context c, JSONObject model) throws Exception {
        File file = new File(c.getFilesDir(), model.getString("file"));
        String expected = model.getString("sha256");
        if (!file.isFile() || !expected.equals(hash(file))) {
            File temporary = new File(file.getAbsolutePath() + ".partial");
            try (InputStream in = c.getAssets().open("models/" + model.getString("file")); FileOutputStream out = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[65536]; int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            }
            if (!expected.equals(hash(temporary))) { temporary.delete(); throw new IOException("抠图模型校验失败"); }
            if (file.exists() && !file.delete()) throw new IOException("模型缓存无法替换");
            if (!temporary.renameTo(file)) throw new IOException("模型缓存无法保存");
        }
        return file;
    }
    // Snap a locally smoothed contour back to a binary matte at double
    // resolution. This is limited to compact objects, never fine utensils.
    private static Bitmap heldContour(Bitmap mask) {
        int w = mask.getWidth(), h = mask.getHeight();
        int[] pixels = new int[w * h];
        mask.getPixels(pixels, 0, w, 0, 0, w, h);
        // DST_IN must read transparent source pixels as well. An ALPHA_8
        // bitmap can act as coverage and leave the destination untouched.
        return Bitmap.createBitmap(FoodMaskCleanup.heldContour(pixels, w, h), w * 2, h * 2, Bitmap.Config.ARGB_8888);
    }

    /** Classify model scores before removing tiny islands and filling small holes. */
    private static void cleanMask(Bitmap mask) {
        int w = mask.getWidth(), h = mask.getHeight(), n = w*h;
        int[] pixels = new int[n], queue = new int[n]; boolean[] visited = new boolean[n];
        int[] neighbors = new int[4];
        mask.getPixels(pixels, 0, w, 0, 0, w, h);
        FoodMaskCleanup.classifyScores(pixels);
        for (int seed = 0; seed < n; seed++) {
            if (visited[seed]) continue;
            boolean foreground = Color.alpha(pixels[seed]) >= 128, edge = false;
            int head = 0, tail = 0; queue[tail++] = seed; visited[seed] = true;
            while (head < tail) {
                int at = queue[head++], x = at % w, y = at / w;
                if (x == 0 || y == 0 || x == w-1 || y == h-1) edge = true;
                neighbors[0]=x>0?at-1:-1; neighbors[1]=x<w-1?at+1:-1;
                neighbors[2]=y>0?at-w:-1; neighbors[3]=y<h-1?at+w:-1;
                for (int next : neighbors) {
                    if (next >= 0 && !visited[next] && (Color.alpha(pixels[next]) >= 128) == foreground) {
                        visited[next] = true; queue[tail++] = next;
                    }
                }
            }
            if ((foreground && tail < n/2000) || (!foreground && !edge && tail < n/100))
                for (int i = 0; i < tail; i++) pixels[queue[i]] = foreground ? 0x00ffffff : 0xffffffff;
        }
        FoodMaskCleanup.removeIslands(pixels, w, h);
        mask.setPixels(pixels, 0, w, 0, 0, w, h);
    }
    public static String hash(File file) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try (InputStream in=new FileInputStream(file)) { byte[] b=new byte[65536]; int n; while((n=in.read(b))!=-1) digest.update(b,0,n); }
        StringBuilder text=new StringBuilder(); for(byte b:digest.digest()) text.append(String.format(java.util.Locale.US,"%02x",b & 255)); return text.toString();
    }
}
