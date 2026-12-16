package com.eatrecord.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.net.ssl.SSLHandshakeException;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Only reads metadata. An APK is opened by the user in the browser after a successful check. */
final class AppUpdateFeed {
    private static final String REPO = "CYNIC-CREEP/Eat_record";
    static final String PROJECT = "https://github.com/" + REPO;
    static final String LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final int MAX_MANIFEST = 262144;
    private static final int MAX_APK = 200000000;
    private static final String VERSION = "(0|[1-9][0-9]{0,8})(\\.(0|[1-9][0-9]{0,8})){2}";

    static JSONObject openList(AppDownloadClient client, String root) throws Exception {
        URL url;
        try {
            url = new URL(client.rawUrl(root + "/update.json"));
        } catch (IOException failure) {
            throw openListFailure(failure);
        }
        JSONObject update = json(get(url, MAX_MANIFEST, false));
        String path = AppDownloadClient.path(update.optString("apkPath"));
        String version = update.optString("versionName");
        require(path.equals(root + "/" + version + "/apk/" + apkName(version)));
        return update;
    }

    private static IOException openListFailure(IOException failure) {
        if (failure instanceof UnknownHostException || failure instanceof NoRouteToHostException
                || failure instanceof ConnectException || failure instanceof SocketTimeoutException
                || failure instanceof SSLHandshakeException) {
            return new AppUpdateCheck.HostUnavailable(failure);
        }
        return failure;
    }

    static JSONObject github() throws Exception {
        JSONObject release = json(get(new URL(LATEST), 1048576, true));
        require(Boolean.FALSE.equals(release.opt("draft")) && Boolean.FALSE.equals(release.opt("prerelease")));
        String tag = release.optString("tag_name");
        require(tag.startsWith("v") && tag.substring(1).matches(VERSION));
        require((PROJECT + "/releases/tag/" + tag).equals(release.opt("html_url")));
        String version = tag.substring(1);
        JSONObject manifest = asset(release, version, "update.json", MAX_MANIFEST);
        JSONObject apk = asset(release, version, apkName(version), MAX_APK);
        byte[] bytes = get(new URL(manifest.getString("browser_download_url")), manifest.getInt("size"), true);
        require(bytes.length == manifest.getInt("size"));
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder hex = new StringBuilder("sha256:");
        for (byte b : digest) {
            hex.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        }
        require(hex.toString().equalsIgnoreCase(manifest.getString("digest")));
        JSONObject update = json(bytes);
        require(version.equals(update.opt("versionName")) && apkName(version).equals(update.opt("apkName")));
        require(apk.getString("browser_download_url").equals(update.opt("apkUrl")));
        require(apk.getInt("size") == positiveInt(update, "apkSize", MAX_APK));
        require(apk.getString("digest").equalsIgnoreCase("sha256:" + update.optString("sha256")));
        // A GitHub result never sends a download request back to the failed host.
        update.remove("apkPath");
        return update;
    }

    static JSONObject validate(JSONObject update) throws IOException {
        require(update != null);
        String version = update.optString("versionName");
        require(version.matches(VERSION));
        positiveInt(update, "versionCode", Integer.MAX_VALUE);
        positiveInt(update, "apkSize", MAX_APK);
        require(update.opt("sha256") instanceof String && update.optString("sha256").matches("[a-fA-F0-9]{64}"));
        require(download(version, apkName(version)).equals(update.opt("apkUrl")));
        require(!update.has("apkName") || apkName(version).equals(update.opt("apkName")));
        JSONArray notes = update.optJSONArray("notes");
        require(notes != null && notes.length() > 0);
        for (int i = 0; i < notes.length(); i++) {
            require(notes.opt(i) instanceof String && !notes.optString(i).trim().isEmpty());
        }
        return update;
    }

    private static JSONObject asset(JSONObject release, String version, String name, int maximum) throws Exception {
        JSONArray assets = release.getJSONArray("assets");
        JSONObject match = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject item = assets.getJSONObject(i);
            if (!name.equals(item.opt("name"))) continue;
            require(match == null && "uploaded".equals(item.opt("state")));
            require(download(version, name).equals(item.opt("browser_download_url")));
            require(item.optString("digest").matches("sha256:[a-fA-F0-9]{64}"));
            positiveInt(item, "size", maximum);
            match = item;
        }
        require(match != null);
        return match;
    }

    private static String apkName(String version) {
        return "EatRecord-" + version + ".apk";
    }

    private static String download(String version, String file) {
        return PROJECT + "/releases/download/v" + version + "/" + file;
    }

    private static int positiveInt(JSONObject json, String key, int maximum) throws IOException {
        Object value = json.opt(key);
        require(value instanceof Integer || value instanceof Long);
        long number = ((Number) value).longValue();
        require(number > 0 && number <= maximum);
        return (int) number;
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("暂时无法核实更新信息");
    }

    private static JSONObject json(byte[] bytes) throws Exception {
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        JSONTokener parser = new JSONTokener(text);
        JSONObject result = new JSONObject(parser);
        require(parser.nextClean() == 0);
        return result;
    }

    private static byte[] get(URL url, int maximum, boolean github) throws Exception {
        for (int redirects = 0; redirects <= 4; redirects++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            require("https".equals(url.getProtocol()) && url.getUserInfo() == null);
            if (github && redirects > 0) {
                require(url.getPort() == -1 && ("release-assets.githubusercontent.com".equals(url.getHost())
                        || "objects.githubusercontent.com".equals(url.getHost())));
            }
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            try {
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(3500);
                connection.setReadTimeout(4000);
                connection.setRequestProperty("User-Agent", "EatRecord-Update");
                boolean api = LATEST.equals(url.toExternalForm());
                if (api) connection.setRequestProperty("Accept", "application/vnd.github+json");
                int status = connection.getResponseCode();
                if (!api && (status == 301 || status == 302 || status == 303 || status == 307 || status == 308)) {
                    String location = connection.getHeaderField("Location");
                    require(location != null);
                    url = new URL(url, location);
                    continue;
                }
                if (status != 200) throw new IOException("无法读取更新信息");
                try (InputStream in = connection.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                        require(out.size() + count <= maximum);
                        out.write(buffer, 0, count);
                    }
                    return out.toByteArray();
                }
            } catch (IOException failure) {
                // An external CDN redirect may fail even when both OpenList directories are reachable.
                if (!github && url.getHost().equalsIgnoreCase(new URL(AppDownloadClient.BASE).getHost())) {
                    throw openListFailure(failure);
                }
                throw failure;
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("更新信息重定向过多");
    }
}
