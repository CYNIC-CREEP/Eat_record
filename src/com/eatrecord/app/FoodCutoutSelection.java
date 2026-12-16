package com.eatrecord.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Owns bounded snapshots through inference, cancellation, and weak delivery to the editor. */
final class FoodCutoutSelection {
    interface Listener {
        void selectionCompleted(Request request, byte[] alpha, String failure);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 15, TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(1), work -> new Thread(work, "cutout-selection"));
    static { WORKER.allowCoreThreadTimeOut(true); }

    private FoodCutoutSelection() { }

    static Request start(Context context, Bitmap source, Bitmap mask, RectF box, Listener listener) throws IOException {
        Bitmap sourceCopy = null;
        Bitmap maskCopy = null;
        try {
            sourceCopy = source.copy(Bitmap.Config.ARGB_8888, false);
            if (sourceCopy == null) throw new OutOfMemoryError();
            maskCopy = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
            new Canvas(maskCopy).drawBitmap(mask, null, new Rect(0, 0, 512, 512),
                    new Paint(Paint.FILTER_BITMAP_FLAG));
            Request request = new Request(context.getApplicationContext(), sourceCopy, maskCopy, box, listener);
            WORKER.execute(request);
            return request;
        } catch (RejectedExecutionException busy) {
            recycle(sourceCopy);
            recycle(maskCopy);
            throw new IOException("另一次框选仍在处理，请稍后重试");
        } catch (RuntimeException | OutOfMemoryError unavailable) {
            recycle(sourceCopy);
            recycle(maskCopy);
            throw new IOException("图片暂时无法处理，请稍后重试");
        }
    }

    static final class Request implements Runnable {
        private final Context context;
        private final RectF box;
        private final WeakReference<Listener> listener;
        private Bitmap source;
        private Bitmap baseline;
        private boolean running;
        private volatile boolean cancelled;

        private Request(Context context, Bitmap source, Bitmap baseline, RectF box, Listener listener) {
            this.context = context;
            this.source = source;
            this.baseline = baseline;
            this.box = new RectF(box);
            this.listener = new WeakReference<>(listener);
        }

        void cancel() {
            Bitmap ownedSource = null;
            Bitmap ownedBaseline = null;
            synchronized (this) {
                cancelled = true;
                if (!running) {
                    ownedSource = source;
                    ownedBaseline = baseline;
                    source = baseline = null;
                }
            }
            WORKER.remove(this);
            recycle(ownedSource);
            recycle(ownedBaseline);
        }

        @Override public void run() {
            synchronized (this) {
                if (cancelled) return;
                running = true;
            }
            Bitmap selected = null;
            byte[] alpha = null;
            String failure = null;
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                selected = FoodCutoutEngine.select(context, source, baseline, box);
                alpha = new byte[512 * 512];
                int[] row = new int[512];
                for (int y = 0; y < 512; y++) {
                    selected.getPixels(row, 0, 512, 0, y, 512, 1);
                    for (int x = 0; x < 512; x++) alpha[y * 512 + x] = (byte) Color.alpha(row[x]);
                }
            } catch (Exception unavailable) {
                failure = unavailable instanceof IOException ? unavailable.getMessage() : "框选暂时失败，请重试";
            } catch (OutOfMemoryError unavailable) {
                failure = "当前内存不足，请稍后重试或使用画笔修整";
            } finally {
                recycle(selected);
                synchronized (this) {
                    recycle(source);
                    recycle(baseline);
                    source = baseline = null;
                    running = false;
                }
            }
            final byte[] completed = alpha;
            final String message = failure;
            if (cancelled) return;
            MAIN.post(() -> {
                Listener current = listener.get();
                if (!cancelled && current != null) current.selectionCompleted(this, completed, message);
            });
        }
    }

    private static void recycle(Bitmap image) {
        if (image != null && !image.isRecycled()) image.recycle();
    }
}
