package id.fiberfix.teknisi;

import android.content.Context;
import android.content.pm.PackageInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** In-app updater: checks the public GitHub release, downloads APK, verifies SHA-256. */
public class Updater {

    public static final String OWNER = "tsanys";
    public static final String REPO = "fiberfix";
    public static final String API_LATEST = "https://api.github.com/repos/" + OWNER + "/" + REPO + "/releases/latest";
    public static final String AUTHORITY = "id.fiberfix.teknisi.updates";

    public static class UpdateInfo {
        public boolean ok;
        public boolean hasUpdate;
        public String currentVersion = "";
        public String latestVersion = "";
        public String apkName = "";
        public String apkUrl = "";
        public String checksumsUrl = "";
        public String releaseUrl = "";
        public String notes = "";
        public String error = "";
        public long size = 0;
    }

    public interface Progress {
        void onProgress(String phase, int percent, long received, long total);
    }

    private static String readStream(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String httpText(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(25000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "FiberFix-Teknisi-Updater");
        conn.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream");
        int status = conn.getResponseCode();
        InputStream in = status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream();
        String body = in == null ? "" : readStream(in);
        conn.disconnect();
        if (status < 200 || status >= 300) throw new IOException("GitHub HTTP " + status + ": " + body.substring(0, Math.min(120, body.length())));
        return body;
    }

    private static int[] parseVersion(String v) {
        String clean = v == null ? "" : v.trim().replaceFirst("^[vV]", "");
        String[] parts = clean.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try { out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9].*$", "")); } catch (Exception ignored) {}
        }
        return out;
    }

    public static int compareVersions(String a, String b) {
        int[] pa = parseVersion(a);
        int[] pb = parseVersion(b);
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int d = (i < pa.length ? pa[i] : 0) - (i < pb.length ? pb[i] : 0);
            if (d != 0) return d > 0 ? 1 : -1;
        }
        return 0;
    }

    private static String currentVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    public static UpdateInfo checkForUpdate(Context ctx) {
        UpdateInfo info = new UpdateInfo();
        info.currentVersion = currentVersion(ctx);
        try {
            String body = httpText(API_LATEST);
            JSONObject release = new JSONObject(body);
            String tag = release.optString("tag_name", release.optString("name", ""));
            info.latestVersion = tag.trim().replaceFirst("^[vV]", "");
            info.releaseUrl = release.optString("html_url", "https://github.com/" + OWNER + "/" + REPO + "/releases");
            info.notes = release.optString("body", "");
            JSONArray assets = release.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String name = a.optString("name", "");
                    if (info.apkName.isEmpty() && name.startsWith("FiberFix-Teknisi-") && name.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                        info.apkName = name;
                        info.apkUrl = a.optString("browser_download_url", "");
                        info.size = a.optLong("size", 0);
                    } else if (name.equalsIgnoreCase("SHA256SUMS.txt")) {
                        info.checksumsUrl = a.optString("browser_download_url", "");
                    }
                }
            }
            info.ok = true;
            info.hasUpdate = !info.latestVersion.isEmpty() && compareVersions(info.latestVersion, info.currentVersion) > 0 && !info.apkUrl.isEmpty();
            if (info.apkUrl.isEmpty()) info.error = "Aset APK tidak ditemukan di rilis GitHub.";
        } catch (Exception e) {
            info.ok = false;
            info.hasUpdate = false;
            info.error = e.getMessage() == null ? "Gagal cek update." : e.getMessage();
        }
        return info;
    }

    public static File downloadVerified(Context ctx, UpdateInfo info, Progress progress) throws Exception {
        if (info == null || info.apkUrl == null || info.apkUrl.isEmpty()) throw new IOException("URL APK update kosong.");
        File dir = new File(ctx.getCacheDir(), "updates");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("Tidak bisa membuat folder update.");
        File part = new File(dir, info.apkName + ".part");
        File apk = new File(dir, info.apkName);
        if (apk.exists() && apk.length() == info.size && !info.checksumsUrl.isEmpty()) {
            try {
                if (sha256(apk).equals(checksumFor(httpText(info.checksumsUrl), info.apkName))) {
                    if (progress != null) progress.onProgress("download", 100, apk.length(), apk.length());
                    return apk;
                }
            } catch (Exception ignored) {}
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(info.apkUrl).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "FiberFix-Teknisi-Updater");
        int status = conn.getResponseCode();
        if (status < 200 || status >= 300) {
            conn.disconnect();
            throw new IOException("Download APK gagal (HTTP " + status + ").");
        }
        long total = conn.getContentLengthLong();
        if (total <= 0) total = info.size;
        long received = 0;
        long lastEmit = 0;
        FileOutputStream out = new FileOutputStream(part);
        InputStream in = conn.getInputStream();
        byte[] buf = new byte[16384];
        try {
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
                received += n;
                if (progress != null) {
                    long now = System.currentTimeMillis();
                    if (now - lastEmit > 200) {
                        lastEmit = now;
                        int pct = total > 0 ? (int) Math.min(100, Math.round(received * 100.0 / total)) : 0;
                        progress.onProgress("download", pct, received, total);
                    }
                }
            }
        } finally {
            try { out.close(); } catch (Exception ignored) {}
            try { in.close(); } catch (Exception ignored) {}
            conn.disconnect();
        }
        if (progress != null) progress.onProgress("download", 100, received, total);
        if (part.renameTo(apk) == false) {
            if (apk.exists()) apk.delete();
            if (!part.renameTo(apk)) throw new IOException("Gagal menyimpan APK update.");
        }
        if (!info.checksumsUrl.isEmpty()) {
            if (progress != null) progress.onProgress("verify", 100, apk.length(), apk.length());
            String expected = checksumFor(httpText(info.checksumsUrl), info.apkName);
            if (expected.isEmpty()) {
                apk.delete();
                throw new IOException("Checksum APK tidak ditemukan di SHA256SUMS.txt.");
            }
            String actual = sha256(apk);
            if (!expected.equals(actual)) {
                apk.delete();
                throw new IOException("Checksum APK tidak cocok. Download dibatalkan.");
            }
        }
        return apk;
    }

    public static String checksumFor(String sumsText, String assetName) {
        if (sumsText == null || assetName == null) return "";
        for (String line : sumsText.split("\\r?\\n")) {
            String t = line.trim();
            if (t.length() < 67) continue;
            String[] parts = t.split("\\s+", 2);
            if (parts.length != 2) continue;
            String hash = parts[0].toLowerCase(Locale.ROOT);
            String name = parts[1].trim();
            if (name.startsWith("*")) name = name.substring(1);
            int slash = name.lastIndexOf('/');
            if (slash >= 0) name = name.substring(slash + 1);
            if (name.equals(assetName) && hash.matches("[a-f0-9]{64}")) return hash;
        }
        return "";
    }

    public static String sha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new java.io.FileInputStream(file);
        try {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) >= 0) md.update(buf, 0, n);
        } finally {
            in.close();
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }
}
