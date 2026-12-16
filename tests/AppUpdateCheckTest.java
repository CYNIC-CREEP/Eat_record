package com.eatrecord.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/** All HTTP(S) is intercepted. No credentials, release or APK leave the JVM. */
public final class AppUpdateCheckTest {
    private static final String ROOT = "https://github.com/CYNIC-CREEP/Eat_record";
    private static final String API = "https://api.github.com/repos/CYNIC-CREEP/Eat_record/releases/latest";
    private static final String SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String CDN = "https://release-assets.githubusercontent.com/assets/manifest";
    private static final int CODE = 225;
    private static final String VERSION = "0.6.4-beta.12";
    private static final String AVAILABLE = "0.6.4";
    private static int checks, guestReads, apiReads;
    private static String mode, redirect;
    private static JSONObject release;
    private static byte[] manifest;

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }

    private static String file(String version) {
        return "EatRecord-" + version + ".apk";
    }

    private static String url(String version, String asset) {
        return ROOT + "/releases/download/v" + version + "/" + asset;
    }

    private static JSONObject update(int code, String version) throws Exception {
        return new JSONObject().put("versionCode", code).put("versionName", version)
                .put("apkName", file(version)).put("apkUrl", url(version, file(version)))
                .put("sha256", SHA).put("apkSize", 127244701)
                .put("notes", new JSONArray().put("• 更新说明"));
    }

    private static JSONObject asset(String version, String name, int size, String hash) throws Exception {
        return new JSONObject().put("name", name).put("size", size).put("state", "uploaded")
                .put("digest", "sha256:" + hash).put("browser_download_url", url(version, name));
    }

    private static void fixture(JSONObject update) throws Exception {
        String version = update.optString("versionName");
        manifest = update.toString().getBytes(StandardCharsets.UTF_8);
        StringBuilder hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(manifest)) hash.append(String.format("%02x", b));
        release = new JSONObject().put("draft", false).put("prerelease", false)
                .put("tag_name", "v" + version).put("html_url", ROOT + "/releases/tag/v" + version)
                .put("assets", new JSONArray().put(asset(version, "update.json", manifest.length, hash.toString()))
                        .put(asset(version, file(version), 127244701, SHA)));
        redirect = CDN;
        mode = "offline";
        guestReads = apiReads = 0;
    }

    private static void reset() throws Exception {
        fixture(update(226, AVAILABLE));
    }

    private static byte[] bytes(Object value) {
        return value.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static class FakeConnection extends HttpURLConnection {
        final ByteArrayOutputStream posted = new ByteArrayOutputStream();
        byte[] reply;
        FakeConnection(URL url) { super(url); }
        public void connect() {}
        public void disconnect() {}
        public boolean usingProxy() { return false; }
        public OutputStream getOutputStream() { return posted; }
        public InputStream getInputStream() { return new ByteArrayInputStream(reply); }
        public String getHeaderField(String name) { return name.equals("Location") ? redirect : null; }

        public int getResponseCode() throws IOException {
            try {
                String target = url.toExternalForm();
                String auth = getRequestProperty("Authorization");
                if (url.getHost().equals("pan.freefeng.icu")) {
                    if (url.getPath().equals("/redirect")) return 302;
                    if (url.getPath().equals("/api/auth/login")) {
                        if (mode.equals("offline")) throw new UnknownHostException();
                        if (mode.equals("denied")) return 403;
                        reply = bytes(new JSONObject().put("code", 200).put("data", new JSONObject().put("token", "test")));
                    } else {
                        check(url.getPath().equals("/api/fs/get"), "No directory scanning");
                        String path = new JSONObject(posted.toString("UTF-8")).getString("path");
                        boolean guest = path.equals(AppDownloadClient.GUEST_ROOT + "/update.json");
                        if (guest) guestReads++;
                        check(guest ? auth == null : "test".equals(auth), "OpenList account scope");
                        String signed = "https://cdn.invalid/" + (guest ? "guest" : "primary");
                        if (!guest && mode.equals("redirect")) signed = AppDownloadClient.BASE + "/redirect";
                        reply = bytes(new JSONObject().put("code", 200).put("data", new JSONObject().put("raw_url", signed)));
                    }
                    return 200;
                }
                check(auth == null && posted.size() == 0 && "GET".equals(getRequestMethod()),
                        "No account data is forwarded to GitHub or CDN");
                if (url.getHost().equals("cdn.invalid")) {
                    boolean guest = url.getPath().equals("/guest");
                    if (!guest && (mode.equals("cdn") || mode.equals("redirect"))) throw new UnknownHostException();
                    if (mode.equals("broken")) {
                        reply = bytes("corrupt");
                    } else {
                        boolean old = mode.equals("old") || (!guest && mode.equals("stale"));
                        String version = old ? "0.6.3" : AVAILABLE;
                        JSONObject json = update(old ? 213 : 226, version);
                        json.remove("apkName"); // Existing OpenList schema.
                        String root = guest ? AppDownloadClient.GUEST_ROOT : "/lanzou/Myapp/eat record";
                        reply = bytes(json.put("apkPath", root + "/" + version + "/apk/" + file(version)));
                    }
                    return 200;
                }
                if (target.equals(API)) {
                    apiReads++;
                    if (mode.equals("blocked")) return 403;
                    reply = bytes(release);
                    return 200;
                }
                if (target.endsWith("/update.json") && target.startsWith(ROOT + "/releases/download/")) return 302;
                if (target.equals(CDN)) {
                    reply = manifest;
                    return 200;
                }
                throw new AssertionError("Unexpected external request, redirect or APK download");
            } catch (Exception e) {
                if (e instanceof IOException) throw (IOException) e;
                throw new IOException(e);
            }
        }
    }

    private static JSONObject fetch() throws Exception {
        AppDownloadClient client = new AppDownloadClient(3500, 4000);
        return AppUpdateCheck.fetch(CODE, VERSION,
                () -> AppUpdateFeed.openList(client, AppDownloadClient.ROOT),
                () -> AppUpdateFeed.openList(client, AppDownloadClient.GUEST_ROOT));
    }

    private static void reject(String reason) throws Exception {
        try {
            fetch();
            throw new AssertionError("Invalid update accepted: " + reason);
        } catch (IOException expected) {
            check(apiReads == 1, reason);
        }
    }

    private static void order() throws Exception {
        reset();
        mode = "healthy";
        check(fetch().getInt("versionCode") == 226 && guestReads == 0 && apiReads == 0, "Primary first");
        for (String path : new String[]{"denied", "stale", "cdn", "redirect"}) {
            reset();
            mode = path;
            if (mode.equals("redirect")) redirect = "https://cdn.invalid/primary";
            check(fetch().optString("apkPath").startsWith(AppDownloadClient.GUEST_ROOT)
                    && guestReads == 1 && apiReads == 0, "Guest available after " + path);
        }
        reset();
        mode = "old";
        check(fetch().getInt("versionCode") == 213 && guestReads == 1 && apiReads == 0,
                "Both healthy and stale: no downgrade or unnecessary GitHub check");
        reset();
        mode = "broken";
        check(fetch().getInt("versionCode") == 226 && guestReads == 1 && apiReads == 1, "Malformed manifests");
        reset();
        check(!fetch().has("apkPath") && guestReads == 0 && apiReads == 1, "Failed host bypasses guest");
        reset();
        mode = "blocked";
        // Test blocked GitHub with both OpenList sources unavailable.
        AppUpdateCheck.Source offline = () -> { throw new IOException(); };
        try {
            AppUpdateCheck.fetch(CODE, VERSION, offline, offline);
            throw new AssertionError("No source was available");
        } catch (IOException expected) {
            check(apiReads == 1, "All offline / GitHub denied must allow retry");
        }
        reset();
        JSONObject old = update(213, "0.6.3");
        check(AppUpdateCheck.fetch(CODE, VERSION, offline, () -> old).getInt("versionCode") == 226,
                "A single stale manifest after a failure is inconclusive");
        check(AppUpdateCheck.fetch(CODE, VERSION, () -> old, offline).getInt("versionCode") == 226,
                "Failed guest after stale primary falls back");
        fixture(old);
        check(fetch().getInt("versionCode") < CODE, "Older official release does not upgrade Beta");
        fixture(update(CODE, AVAILABLE));
        check(fetch().getInt("versionCode") == CODE, "Equality is not an upgrade");
        fixture(update(226, AVAILABLE).put("apkPath", "/ignored"));
        check(!fetch().has("apkPath"), "GitHub never sends the user back to OpenList");
    }

    private static void integrity() throws Exception {
        for (String key : new String[]{"draft", "prerelease"}) {
            reset();
            release.put(key, true);
            reject(key);
        }
        reset();
        release.put("html_url", "https://github.com/other/project/releases/tag/v" + AVAILABLE);
        reject("wrong repository");
        reset();
        release.put("tag_name", "v0.6.5");
        reject("mismatched tag");
        for (int i = 0; i <= 1; i++) {
            reset();
            release.getJSONArray("assets").remove(i);
            reject("missing attachment " + i);
            reset();
            JSONArray assets = release.getJSONArray("assets");
            assets.put(assets.getJSONObject(i));
            reject("duplicate attachment " + i);
            for (Object[] invalid : new Object[][]{{"digest", "sha256:" + SHA.replace('0','f')}, {"size", 5},
                    {"state", "starter"}, {"browser_download_url", "https://elsewhere.invalid/file"}}) {
                reset();
                release.getJSONArray("assets").getJSONObject(i).put((String) invalid[0], invalid[1]);
                reject("mismatched " + invalid[0]);
            }
        }
        reset();
        manifest[0] ^= 1;
        reject("tampered bytes");
        reset();
        redirect = "https://release-assets.githubusercontent.com.invalid/x";
        reject("untrusted redirect");
        fixture(update(226, "0.6.5-beta.1"));
        reject("Beta tag");
        fixture(update(226, "0.6.3"));
        reject("lower version name with inflated code");
        for (Object[] invalid : new Object[][]{{"versionCode", 0}, {"versionCode", "226"}, {"versionCode", 226.5},
                {"versionCode", 4294967522L}, {"sha256", "bad"}, {"apkUrl", "https://evil.invalid/EatRecord.apk"},
                {"apkName", "EatRecord-0.6.4-debug.apk"}, {"apkSize", 200000001}, {"notes", new JSONArray()}}) {
            fixture(update(226, AVAILABLE).put((String) invalid[0], invalid[1]));
            reject("invalid manifest field " + invalid[0]);
        }
    }

    private static void deadlines() throws Exception {
        AppUpdateCheck.Source wait = () -> { Thread.sleep(10000); return update(999, "1.0.0"); };
        AppUpdateCheck.Source unused = () -> { throw new AssertionError("Unexpected read"); };
        long start = System.nanoTime();
        JSONObject valid = update(226, AVAILABLE);
        check(AppUpdateCheck.fetch(CODE, VERSION, wait, unused, () -> valid, 80, 1500) == valid,
                "OpenList timeout reserves a GitHub budget");
        try {
            AppUpdateCheck.fetch(CODE, VERSION, wait, unused, wait, 80, 200);
            throw new AssertionError("Both sources exceeded the budget");
        } catch (IOException expected) {
            check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 3000, "Total waiting is bounded");
        }
        CountDownLatch started = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean(false);
        Thread checkThread = new Thread(() -> {
            try {
                AppUpdateCheck.fetch(CODE, VERSION, () -> {
                    started.countDown();
                    return wait.read();
                }, unused, unused, 5000, 10000);
            } catch (InterruptedException cancelled) {
                interrupted.set(true);
            } catch (Exception unexpected) {
                throw new AssertionError(unexpected);
            }
        });
        checkThread.start();
        check(started.await(2, TimeUnit.SECONDS), "Check began");
        checkThread.interrupt();
        checkThread.join(2000);
        check(interrupted.get() && !checkThread.isAlive(), "Leaving the page cancels the check before fallback");
    }

    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(protocol -> new URLStreamHandler() {
            protected URLConnection openConnection(URL url) {
                if (!protocol.equals("https")) throw new AssertionError("Unexpected transport");
                return new FakeConnection(url);
            }
        });
        order();
        integrity();
        deadlines();
        System.out.println("PASS: " + checks + " update source, release integrity and timing checks");
    }
}
