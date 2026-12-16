package com.eatrecord.app;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.json.JSONObject;

/** Manual checks only. Reserve time for the independent source even if DNS blocks. */
final class AppUpdateCheck {
    private static final int OPENLIST_MS = 7000;
    private static final int TOTAL_MS = 15000;

    interface Source {
        JSONObject read() throws Exception;
    }

    static final class HostUnavailable extends IOException {
        HostUnavailable(IOException cause) {
            super("更新主站暂时不可用", cause);
        }
    }

    static JSONObject fetch(int installedCode, String installedName, Source primary, Source guest) throws Exception {
        return fetch(installedCode, installedName, primary, guest, AppUpdateFeed::github, OPENLIST_MS, TOTAL_MS);
    }

    static JSONObject fetch(int installedCode, String installedName, Source primary, Source guest,
                            Source github, int openListMs, int totalMs) throws Exception {
        if (installedCode <= 0 || installedName == null || installedName.isEmpty()) {
            throw new IOException("无法核实当前版本");
        }
        long start = System.nanoTime();
        try {
            return until(start + TimeUnit.MILLISECONDS.toNanos(openListMs),
                    () -> openList(installedCode, installedName, primary, guest));
        } catch (IOException unavailable) {
            return until(start + TimeUnit.MILLISECONDS.toNanos(totalMs),
                    () -> checked(github, installedCode, installedName));
        }
    }

    static JSONObject fetch(int installedCode, Source primary, Source guest) throws Exception {
        return openList(installedCode, null, primary, guest);
    }

    // Both directories share a host. A failed directory or external CDN need not affect the other.
    private static JSONObject openList(int installedCode, String name, Source primary, Source guest) throws Exception {
        JSONObject best = null;
        Exception failure = null;
        for (Source source : new Source[]{primary, guest}) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            try {
                JSONObject update = checked(source, installedCode, name);
                if (update.optInt("versionCode") > installedCode) return update;
                if (best == null || update.optInt("versionCode") > best.optInt("versionCode")) best = update;
            } catch (HostUnavailable | InterruptedException stop) {
                throw stop;
            } catch (Exception unavailable) {
                failure = unavailable;
            }
        }
        if (failure != null) throw new IOException("部分来源暂时无法核实", failure);
        return best;
    }

    private static JSONObject checked(Source source, int code, String name) throws Exception {
        JSONObject update = AppUpdateFeed.validate(source.read());
        if (name != null && update.optInt("versionCode") > code) {
            String[] target = update.optString("versionName").split("\\.");
            String[] current = name.split("-", 2)[0].split("\\.");
            if (current.length != 3) throw new IOException("无法核实当前版本");
            for (int i = 0; i < 3; i++) {
                int comparison = Long.compare(Long.parseLong(target[i]), Long.parseLong(current[i]));
                if (comparison < 0) throw new IOException("版本号与版本代码不一致");
                if (comparison > 0) break;
            }
        }
        return update;
    }

    private static JSONObject until(long deadline, Source source) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        FutureTask<JSONObject> task = new FutureTask<>(source::read);
        Thread worker = new Thread(task, "UpdateSource");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof Error) throw (Error) failure.getCause();
            throw new IOException("暂时无法核实更新", failure.getCause());
        } catch (TimeoutException timeout) {
            throw new IOException("检测更新超时", timeout);
        } finally {
            task.cancel(true);
        }
    }
}
