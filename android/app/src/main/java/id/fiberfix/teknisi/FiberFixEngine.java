package id.fiberfix.teknisi;

import android.content.res.AssetManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/** Core FiberFix engine, ported from desktop/src/onu.js. */
public class FiberFixEngine {

    public interface Logger {
        void log(String msg);
        void progress(String step, String status, String detail);
    }

    public static class FiberException extends IOException {
        public final String code;
        public FiberException(String message, String code) {
            super(message);
            this.code = code == null ? "" : code;
        }
        public FiberException(String message) {
            this(message, "");
        }
    }

    public static class DeviceInfo {
        public String software = "";
        public String hardware = "";
        public String model = "";
        public String ponType = "";
        public String serial = "";
        public String onuState = "";
    }

    public static class Profile {
        public String id;
        public String displayName;
        public List<String> models = new ArrayList<>();
        public List<String> softwarePatterns = new ArrayList<>();
        public String hookFile;
        public String factoryHookFile;
        public String hookMd5;
        public int debugPort = 27;
        public String debugIface = "br+";
        public String markerFile = "root_debug";
        public String configFile = "fiberfix.config";
        public String configUploadPath = "/goform/cfg_upload";
        public String configUploadField = "userfile";
        public String configReferer = "/management/cfg_updown.asp";
        public long rebootTimeoutMs = 240000;
        public String loginUser = "admin";
        public String defaultAdminPassword = "";
        public int tr069Port = 7547;
        public String hookContent = "";
        public String factoryHookContent = "";
    }

    public static class CheckItem {
        public String id;
        public String label;
        public boolean ok;
        public String detail;
        public CheckItem(String id, String label, boolean ok, String detail) {
            this.id = id;
            this.label = label;
            this.ok = ok;
            this.detail = detail;
        }
    }

    public static class OperationResult {
        public boolean ok = false;
        public String error = null;
        public String code = "";
        public String mode = "";
        public DeviceInfo device = null;
        public String profileId = null;
        public String profileName = null;
        public List<CheckItem> checks = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
    }

    // ---------------------------------------------------------------------
    // Utilities
    // ---------------------------------------------------------------------

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    private static String iso(byte[] b, int off, int len) {
        return new String(b, off, len, StandardCharsets.ISO_8859_1);
    }

    private static String utf8(byte[] b, int off, int len) {
        return new String(b, off, len, StandardCharsets.UTF_8);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    public static String readAsset(AssetManager am, String path) throws IOException {
        InputStream in = am.open(path);
        try {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    public static Profile loadDefaultProfile(AssetManager am) throws Exception {
        String[] names = am.list("profiles");
        if (names == null || names.length == 0) throw new IOException("Profil tidak ditemukan di assets.");
        Arrays.sort(names);
        String jsonName = null;
        for (String n : names) if (n.endsWith(".json")) { jsonName = n; break; }
        if (jsonName == null) throw new IOException("File profil JSON tidak ditemukan.");
        JSONObject o = new JSONObject(readAsset(am, "profiles/" + jsonName));
        Profile p = new Profile();
        p.id = o.optString("id");
        p.displayName = o.optString("displayName");
        JSONArray models = o.optJSONArray("models");
        if (models != null) for (int i = 0; i < models.length(); i++) p.models.add(models.getString(i));
        JSONArray sw = o.optJSONArray("softwarePatterns");
        if (sw != null) for (int i = 0; i < sw.length(); i++) p.softwarePatterns.add(sw.getString(i));
        p.hookFile = o.optString("hookFile");
        p.factoryHookFile = o.optString("factoryHookFile", p.hookFile);
        p.hookMd5 = o.optString("hookMd5").toLowerCase(Locale.ROOT);
        JSONObject bs = o.optJSONObject("bootstrap");
        if (bs != null) {
            p.debugPort = bs.optInt("debugPort", 27);
            p.debugIface = bs.optString("debugIface", "br+");
            p.markerFile = bs.optString("markerFile", "root_debug");
            p.configFile = bs.optString("configFile", "fiberfix.config");
            p.configUploadPath = bs.optString("configUploadPath", "/goform/cfg_upload");
            p.configUploadField = bs.optString("configUploadField", "userfile");
            p.configReferer = bs.optString("configReferer", "/management/cfg_updown.asp");
            p.rebootTimeoutMs = bs.optLong("rebootTimeoutMs", 240000);
        }
        JSONObject web = o.optJSONObject("web");
        if (web != null) {
            p.loginUser = web.optString("loginUser", "admin");
            p.defaultAdminPassword = web.optString("defaultAdminPassword", "");
        }
        JSONObject verify = o.optJSONObject("verify");
        if (verify != null) p.tr069Port = verify.optInt("tr069Port", 7547);
        p.hookContent = readAsset(am, "hooks/" + p.hookFile);
        p.factoryHookContent = readAsset(am, "hooks/" + p.factoryHookFile);
        return p;
    }

    public static boolean matchesProfile(Profile p, DeviceInfo d) {
        String model = d.model == null ? "" : d.model.toLowerCase(Locale.ROOT);
        String sw = d.software == null ? "" : d.software.toLowerCase(Locale.ROOT);
        String hay = model + " " + sw;
        boolean modelOk = false;
        for (String m : p.models) {
            String ml = m.toLowerCase(Locale.ROOT);
            if (!model.isEmpty() && (model.contains(ml) || ml.contains(model))) { modelOk = true; break; }
        }
        boolean swOk = false;
        for (String pat : p.softwarePatterns) {
            if (hay.contains(pat.toLowerCase(Locale.ROOT))) { swOk = true; break; }
        }
        if (modelOk && (swOk || p.softwarePatterns.isEmpty())) return true;
        return swOk;
    }

    private static String stripHtml(String s) {
        if (s == null) return "";
        s = s.replaceAll("(?is)<script[\\s\\S]*?</script>", "");
        s = s.replaceAll("<[^>]+>", "");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'");
        s = s.replace("\r", "").replaceAll("[ \\t]+", " ").trim();
        return s;
    }

    private static String cellValue(String html, String id) {
        Pattern re = Pattern.compile("id=[\"']" + Pattern.quote(id) + "[\"'][^>]*>[\\s\\S]*?</td>\\s*<td[^>]*>([\\s\\S]*?)</td>", Pattern.CASE_INSENSITIVE);
        Matcher m = re.matcher(html);
        return m.find() ? stripHtml(m.group(1)) : "";
    }

    static String parseToken(String html) {
        Matcher m = Pattern.compile("var\\s+token\\s*=\\s*[\"']?([A-Za-z0-9_-]+)").matcher(html == null ? "" : html);
        return m.find() ? m.group(1) : "";
    }

    private static String parseLoginError(String html) {
        Matcher m = Pattern.compile("var\\s+login_error\\s*=\\s*['\"]([^'\"]*)['\"]").matcher(html == null ? "" : html);
        return m.find() ? m.group(1) : "";
    }

    private static String loginErrorText(String code) {
        if (code == null || code.isEmpty()) return "Login gagal (tanpa kode error).";
        switch (code) {
            case "1": return "Nama pengguna atau password admin salah.";
            case "2": return "Akun admin tidak tersedia.";
            case "3": return "Terjadi kesalahan di server ONU.";
            case "4": return "Gagal logout dari sesi sebelumnya.";
            case "5": return "Masih ada pengguna yang login.";
            case "6": return "Login dikunci karena 3 kali percobaan gagal. Tunggu beberapa menit.";
            case "7": return "IP ini tidak diizinkan login.";
            case "8": return "Sesi admin masih aktif di browser/perangkat lain. Logout dulu atau tunggu ±5 menit, lalu coba lagi.";
            default: return "Login gagal (kode " + code + ").";
        }
    }

    public static DeviceInfo parseDeviceInfo(String html) {
        DeviceInfo d = new DeviceInfo();
        d.software = cellValue(html, "softver");
        d.hardware = cellValue(html, "hardver");
        d.model = cellValue(html, "device_model");
        d.ponType = cellValue(html, "device_descrip");
        d.serial = cellValue(html, "serial_number");
        Matcher m = Pattern.compile("onu_state_node\\.innerHTML\\s*=\\s*['\"]([^'\"]*)['\"]", Pattern.CASE_INSENSITIVE).matcher(html);
        if (m.find()) d.onuState = stripHtml(m.group(1));
        if (d.onuState.isEmpty()) {
            Matcher v = Pattern.compile("var\\s+ONT_state\\s*=\\s*['\"]([^'\"]*)['\"]", Pattern.CASE_INSENSITIVE).matcher(html);
            if (v.find()) d.onuState = v.group(1);
        }
        return d;
    }

    public static String md5Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] dig = md.digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : dig) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    // ---------------------------------------------------------------------
    // Config upload: tar.gz + raw CRC32 trailer
    // ---------------------------------------------------------------------

    public static class FileEntry {
        public String name;
        public byte[] content;
        public int mode;
        public FileEntry(String name, byte[] content, int mode) {
            this.name = name; this.content = content; this.mode = mode;
        }
    }

    public static class ConfigUpload {
        public byte[] data;
        public int crc;
        public int gzLength;
    }

    private static final int[] CRC_TABLE = new int[256];
    static {
        for (int n = 0; n < 256; n++) {
            int c = n;
            for (int k = 0; k < 8; k++) c = ((c & 1) != 0) ? (0xEDB88320 ^ (c >>> 1)) : (c >>> 1);
            CRC_TABLE[n] = c;
        }
    }

    public static int rawCrc32(byte[] data) {
        int c = 0xffffffff;
        for (byte b : data) c = (c >>> 8) ^ CRC_TABLE[(c ^ (b & 0xff)) & 0xff];
        return c;
    }

    private static byte[] tarHeader(String name, int size, int mode) {
        byte[] h = new byte[512];
        putAscii(h, 0, name.length() > 100 ? name.substring(0, 100) : name, 100);
        putAscii(h, 100, String.format(Locale.ROOT, "%07o", mode) + "\u0000", 8);
        putAscii(h, 108, "0000000\u0000", 8);
        putAscii(h, 116, "0000000\u0000", 8);
        putAscii(h, 124, String.format(Locale.ROOT, "%011o", size) + "\u0000", 12);
        putAscii(h, 136, "00000000000\u0000", 12);
        for (int i = 148; i < 156; i++) h[i] = ' ';
        h[156] = '0';
        putAscii(h, 257, "ustar\u0000", 6);
        putAscii(h, 263, "00", 2);
        putAscii(h, 265, "root", 4);
        putAscii(h, 297, "root", 4);
        int sum = 0;
        for (byte b : h) sum += (b & 0xff);
        putAscii(h, 148, String.format(Locale.ROOT, "%06o\u0000 ", sum), 8);
        return h;
    }

    private static void putAscii(byte[] arr, int off, String s, int max) {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        int len = Math.min(b.length, max);
        System.arraycopy(b, 0, arr, off, len);
    }

    public static ConfigUpload makeConfigUpload(List<FileEntry> files) throws IOException {
        ByteArrayOutputStream tar = new ByteArrayOutputStream();
        for (FileEntry f : files) {
            byte[] data = f.content == null ? new byte[0] : f.content;
            tar.write(tarHeader(f.name, data.length, f.mode));
            tar.write(data);
            int pad = (512 - (data.length % 512)) % 512;
            if (pad > 0) tar.write(new byte[pad]);
        }
        tar.write(new byte[1024]);
        ByteArrayOutputStream gzOut = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(gzOut);
        gz.write(tar.toByteArray());
        gz.finish();
        gz.close();
        byte[] gzBytes = gzOut.toByteArray();
        int crc = rawCrc32(gzBytes);
        ByteArrayOutputStream finalOut = new ByteArrayOutputStream();
        finalOut.write(gzBytes);
        finalOut.write(crc & 0xff);
        finalOut.write((crc >>> 8) & 0xff);
        finalOut.write((crc >>> 16) & 0xff);
        finalOut.write((crc >>> 24) & 0xff);
        ConfigUpload cu = new ConfigUpload();
        cu.data = finalOut.toByteArray();
        cu.crc = crc;
        cu.gzLength = gzBytes.length;
        return cu;
    }

    public static String buildDebugHook(String finalHook, Profile p) {
        String block = "\n# --- FiberFix temporary bootstrap debug (removed after install) ---\n" +
                "if [ -f /fhconf/" + p.markerFile + " ]; then\n" +
                "    iptables -C INPUT -i " + p.debugIface + " -p tcp --dport " + p.debugPort + " -j ACCEPT 2>/dev/null || \\\n" +
                "        iptables -I INPUT -i " + p.debugIface + " -p tcp --dport " + p.debugPort + " -j ACCEPT\n" +
                "    if ! pidof telnetd >/dev/null 2>&1; then\n" +
                "        /bin/busybox telnetd -p " + p.debugPort + " -l /bin/sh >/dev/null 2>&1 &\n" +
                "    fi\n" +
                "fi\n";
        String clean = finalHook.replace("\r\n", "\n");
        String[] lines = clean.split("\n", -1);
        int idx = -1;
        for (int i = 0; i < lines.length; i++) if (lines[i].startsWith("export PATH")) { idx = i; break; }
        int pos = idx >= 0 ? idx + 1 : Math.min(1, lines.length);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pos; i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines[i]);
        }
        sb.append('\n').append(block);
        for (int i = pos; i < lines.length; i++) {
            if (i > pos) sb.append('\n');
            sb.append(lines[i]);
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------------
    // HTTP client over raw socket (tolerant of malformed firmware replies)
    // ---------------------------------------------------------------------

    public static class Resp {
        public int status = 200;
        public String location = "";
        public String body = "";
        public String raw = "";
    }

    public static class WebClient {
        final String host;
        final int port;
        final Map<String, String> cookies = new LinkedHashMap<>();
        boolean loggedIn = false;

        public WebClient(String host) {
            String h = host == null ? "" : host.trim();
            int p = 80;
            int idx = h.lastIndexOf(':');
            if (idx > 0 && h.indexOf(':') == idx) {
                try {
                    int v = Integer.parseInt(h.substring(idx + 1));
                    if (v > 0 && v < 65536) {
                        p = v;
                        h = h.substring(0, idx);
                    }
                } catch (Exception ignored) {}
            }
            this.host = h;
            this.port = p;
        }
        public WebClient(String host, int port) { this.host = host; this.port = port; }

        String cookieHeader() {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : cookies.entrySet()) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            return sb.toString();
        }

        public Resp request(String method, String path, byte[] body, Map<String, String> extraHeaders, int timeoutMs) throws IOException {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Host", host);
            h.put("User-Agent", "FiberFix-Teknisi/0.1");
            h.put("Accept", "*/*");
            h.put("Connection", "close");
            if (body != null) h.put("Content-Length", String.valueOf(body.length));
            if (extraHeaders != null) h.putAll(extraHeaders);
            if (!cookies.isEmpty() && !h.containsKey("Cookie")) h.put("Cookie", cookieHeader());
            StringBuilder head = new StringBuilder();
            head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            for (Map.Entry<String, String> e : h.entrySet()) head.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            head.append("\r\n");
            byte[] headBytes = head.toString().getBytes(StandardCharsets.ISO_8859_1);
            Socket sock = new Socket();
            try {
                sock.connect(new InetSocketAddress(host, port), Math.min(timeoutMs, 6000));
                sock.setSoTimeout(timeoutMs);
                OutputStream out = sock.getOutputStream();
                out.write(headBytes);
                if (body != null) out.write(body);
                out.flush();
                ByteArrayOutputStream respOut = new ByteArrayOutputStream();
                InputStream in = sock.getInputStream();
                byte[] b = new byte[4096];
                try {
                    int n;
                    while ((n = in.read(b)) >= 0) respOut.write(b, 0, n);
                } catch (SocketTimeoutException ignored) {
                    // firmware kadang tidak menutup koneksi tepat waktu
                }
                byte[] all = respOut.toByteArray();
                String raw = iso(all, 0, all.length);
                Resp r = new Resp();
                r.raw = raw;
                Matcher sm = Pattern.compile("^HTTP/\\d\\.\\d\\s+(\\d{3})", Pattern.CASE_INSENSITIVE).matcher(raw);
                if (sm.find()) r.status = Integer.parseInt(sm.group(1));
                int sep = raw.indexOf("\r\n\r\n");
                int sepLen = 4;
                if (sep < 0) { sep = raw.indexOf("\n\n"); sepLen = 2; }
                String headPart = sep >= 0 ? raw.substring(0, sep) : raw;
                String bodyRaw = sep >= 0 ? raw.substring(sep + sepLen) : raw;
                r.body = new String(bodyRaw.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
                String[] lines = headPart.split("\n");
                for (int i = 1; i < lines.length; i++) {
                    String line = lines[i].replace("\r", "");
                    int colon = line.indexOf(':');
                    if (colon < 0) continue;
                    String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    String v = line.substring(colon + 1).trim();
                    if (k.equals("location")) r.location = v;
                    if (k.equals("set-cookie")) {
                        String first = v.split(";", 2)[0];
                        int eq = first.indexOf('=');
                        if (eq > 0) cookies.put(first.substring(0, eq).trim(), first.substring(eq + 1));
                    }
                }
                return r;
            } catch (SocketTimeoutException e) {
                throw new FiberException("Koneksi ke ONU timeout.");
            } catch (IOException e) {
                String msg = e.getMessage() == null ? "" : e.getMessage();
                if (msg.toLowerCase(Locale.ROOT).contains("refused")) {
                    throw new FiberException("Tidak bisa terhubung ke http://" + host + ":" + port + " (koneksi ditolak). Pastikan HP terhubung ke LAN/Wi-Fi ONU.");
                }
                throw new FiberException("Gagal menghubungi ONU: " + e.getMessage());
            } finally {
                try { sock.close(); } catch (Exception ignored) {}
            }
        }

        public Resp get(String path, String referer, int timeoutMs) throws IOException {
            Map<String, String> h = new LinkedHashMap<>();
            if (referer != null) h.put("Referer", referer);
            return request("GET", path, null, h, timeoutMs);
        }

        public Resp postForm(String path, Map<String, String> fields, String referer) throws IOException {
            StringBuilder body = new StringBuilder();
            for (Map.Entry<String, String> e : fields.entrySet()) {
                if (body.length() > 0) body.append('&');
                body.append(formEncode(e.getKey())).append('=').append(formEncode(e.getValue()));
            }
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Content-Type", "application/x-www-form-urlencoded");
            h.put("Referer", referer == null ? "http://" + host + "/" : referer);
            return request("POST", path, body.toString().getBytes(StandardCharsets.UTF_8), h, 8000);
        }

        private static String formEncode(String s) {
            try {
                return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8");
            } catch (Exception e) {
                return s == null ? "" : s;
            }
        }

        public void login(String user, String password) throws IOException {
            Resp pre = get("/login_inter.asp", null, 6000);
            if (pre.status != 200) throw new FiberException("Halaman login ONU tidak bisa dibuka (HTTP " + pre.status + ").");
            Map<String, String> f = new LinkedHashMap<>();
            f.put("User", user == null ? "admin" : user);
            f.put("Passwd", password == null ? "" : password);
            Resp res = postForm("/goform/webLogin", f, "http://" + host + "/login_inter.asp");
            if (res.status == 302 && res.location.contains("tomenu.html") && cookies.containsKey("fhstamp")) {
                loggedIn = true;
                return;
            }
            String err = "";
            try { err = parseLoginError(get("/login_inter.asp", null, 5000).body); } catch (Exception ignored) {}
            String code = "8".equals(err) ? "USER_IN_USE" : "LOGIN_FAILED";
            throw new FiberException(loginErrorText(err), code);
        }

        public Resp getPage(String path, String referer) throws IOException {
            Resp res = get(path, referer == null ? "http://" + host + "/tomenu.html" : referer, 8000);
            if (res.status == 302) {
                if (res.location.contains("return2login")) throw new FiberException("Sesi admin ditolak/timeout oleh ONU. Coba login ulang.", "SESSION_DENIED");
                throw new FiberException("Halaman " + path + " diarahkan ke " + res.location, "REDIRECT");
            }
            return res;
        }

        public void logout() {
            try {
                get("/goform/webLogout", "http://" + host + "/tomenu.html", 4000);
            } catch (Exception ignored) {}
            cookies.clear();
            loggedIn = false;
        }

        public Resp uploadConfig(byte[] data, String filename, Profile p, String refererPath) throws IOException {
            Resp info = getPage("/state/deviceInfor.asp", null);
            String token = parseToken(info.body);
            if (token.isEmpty()) throw new FiberException("Token CSRF tidak ditemukan di halaman ONU.");
            String boundary = "----FiberFixBoundary" + Long.toHexString(System.nanoTime());
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            String head = "--" + boundary + "\r\n" +
                    "Content-Disposition: form-data; name=\"" + p.configUploadField + "\"; filename=\"" + filename + "\"\r\n" +
                    "Content-Type: application/octet-stream\r\n\r\n";
            body.write(head.getBytes(StandardCharsets.UTF_8));
            body.write(data);
            String tail = "\r\n--" + boundary + "--\r\n";
            body.write(tail.getBytes(StandardCharsets.UTF_8));
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Content-Type", "multipart/form-data; boundary=" + boundary);
            h.put("Referer", "http://" + host + (refererPath == null ? p.configReferer : refererPath));
            h.put("x-csrftoken", token);
            return request("POST", p.configUploadPath, body.toByteArray(), h, 20000);
        }
    }

    // ---------------------------------------------------------------------
    // TCP / root shell
    // ---------------------------------------------------------------------

    public static boolean portOpen(String host, int port, int timeoutMs) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    public static boolean waitPort(String host, int port, boolean wantOpen, long timeoutMs) {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (portOpen(host, port, 900) == wantOpen) return true;
            sleep(500);
        }
        return false;
    }

    public static class RootShell implements Closeable {
        Socket socket;
        InputStream in;
        OutputStream out;
        final StringBuilder buf = new StringBuilder();
        int counter = 0;
        boolean closed = false;

        static RootShell open(String host, int port) throws IOException {
            RootShell sh = new RootShell();
            Socket s = new Socket();
            s.connect(new InetSocketAddress(host, port), 6000);
            s.setSoTimeout(200);
            sh.socket = s;
            sh.in = s.getInputStream();
            sh.out = s.getOutputStream();
            try {
                sh.waitPrompt(8000);
            } catch (IOException e) {
                sh.writeRaw("\n");
                sh.waitPrompt(6000);
            }
            sh.writeLine("stty -echo 2>/dev/null");
            sleep(450);
            sh.exec("echo __FF_READY__", 5000);
            return sh;
        }

        void writeRaw(String s) throws IOException {
            if (closed) throw new IOException("Koneksi root shell sudah tertutup.");
            out.write(s.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        }

        void writeLine(String line) throws IOException { writeRaw(line + "\n"); }

        void readMore() {
            if (closed) return;
            try {
                byte[] b = new byte[4096];
                int n = in.read(b);
                if (n < 0) { closed = true; return; }
                if (n > 0) buf.append(iso(b, 0, n));
            } catch (SocketTimeoutException ignored) {
            } catch (IOException e) {
                closed = true;
            }
        }

        void waitPrompt(long timeoutMs) throws IOException {
            long end = System.currentTimeMillis() + timeoutMs;
            Pattern p = Pattern.compile("[#\\$]\\s*$");
            while (System.currentTimeMillis() < end) {
                readMore();
                if (p.matcher(buf).find()) return;
            }
            throw new IOException("Timeout menunggu prompt root shell.");
        }

        String exec(String cmd, long timeoutMs) throws IOException {
            String marker = "__FF_" + (++counter) + "_" + System.currentTimeMillis() + "__";
            int start = buf.length();
            writeRaw(cmd + "\necho " + marker + "\n");
            long end = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < end) {
                readMore();
                int idx = buf.indexOf(marker, start);
                while (idx >= 0) {
                    int lineStart = buf.lastIndexOf("\n", idx - 1) + 1;
                    String prefix = buf.substring(lineStart, idx);
                    boolean echoed = prefix.matches(".*echo\\s+$");
                    int nl = buf.indexOf("\n", idx + marker.length());
                    if (!echoed && nl >= 0) {
                        String before = buf.substring(start, idx);
                        return cleanOutput(before);
                    }
                    idx = buf.indexOf(marker, idx + marker.length());
                }
                if (closed) throw new IOException("Koneksi root shell ditutup oleh ONU.");
                sleep(30);
            }
            String tail = buf.length() > 220 ? buf.substring(buf.length() - 220) : buf.toString();
            throw new IOException("Timeout menunggu respon root shell. Output: " + tail.trim());
        }

        private static String cleanOutput(String before) {
            String s = before.replace("\r", "");
            String[] lines = s.split("\n", -1);
            StringBuilder sb = new StringBuilder();
            for (String l : lines) {
                String t = l.trim();
                if (t.matches("^__FF_(READY|\\d+_\\d+__).*")) continue;
                String stripped = l.replaceAll("^.*?[~/]\\s*#\\s*", "");
                if (sb.length() > 0) sb.append('\n');
                sb.append(stripped);
            }
            return sb.toString().trim();
        }

        String execRaw(String raw, long timeoutMs) throws IOException {
            String marker = "__FF_" + (++counter) + "_" + System.currentTimeMillis() + "__";
            int start = buf.length();
            writeRaw(raw + "\necho " + marker + "\n");
            long end = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < end) {
                readMore();
                int idx = buf.indexOf(marker, start);
                while (idx >= 0) {
                    int lineStart = buf.lastIndexOf("\n", idx - 1) + 1;
                    String prefix = buf.substring(lineStart, idx);
                    boolean echoed = prefix.matches(".*echo\\s+$");
                    int nl = buf.indexOf("\n", idx + marker.length());
                    if (!echoed && nl >= 0) return buf.substring(start, idx).replace("\r", "").trim();
                    idx = buf.indexOf(marker, idx + marker.length());
                }
                if (closed) throw new IOException("Koneksi root shell ditutup oleh ONU.");
                sleep(30);
            }
            throw new IOException("Timeout menunggu respon root shell.");
        }

        void uploadFile(String remotePath, String content) throws IOException {
            String delim = "FF_EOF_" + System.currentTimeMillis();
            String clean = content.replace("\r\n", "\n");
            if (!clean.endsWith("\n")) clean += "\n";
            String script = "cat > " + remotePath + " <<'" + delim + "'\n" + clean + delim;
            execRaw(script, 10000);
        }

        @Override public void close() {
            closed = true;
            try { if (out != null) { out.write("exit\n".getBytes(StandardCharsets.ISO_8859_1)); out.flush(); } } catch (Exception ignored) {}
            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        }
    }

    // ---------------------------------------------------------------------
    // Verify parsing
    // ---------------------------------------------------------------------

    public static class VerifyRaw {
        public String hookMd5 = "", ls = "", localAccessCtrl = "", webAni = "", wanAcl = "", aclHeader = "", tr069 = "", tr069Iface = "", ipupLog = "", l3Info = "";
    }

    public static List<CheckItem> parseVerifyOutputs(VerifyRaw r, Profile p) {
        List<CheckItem> list = new ArrayList<>();
        Matcher hm = Pattern.compile("\\b([a-f0-9]{32})\\b", Pattern.CASE_INSENSITIVE).matcher(r.hookMd5 == null ? "" : r.hookMd5);
        String hookMd5 = hm.find() ? hm.group(1).toLowerCase(Locale.ROOT) : "";
        boolean hookOk = hookMd5.equals(p.hookMd5 == null ? "" : p.hookMd5.toLowerCase(Locale.ROOT));
        list.add(new CheckItem("hook", "File hook /fhconf/ppp/ip-up", hookOk,
                hookOk ? "MD5 cocok (" + hookMd5 + ")" : "MD5 " + (hookMd5.isEmpty() ? "tidak terbaca" : hookMd5) + " ≠ " + p.hookMd5));

        boolean execOk = Pattern.compile("^-rwx", Pattern.MULTILINE).matcher(r.ls == null ? "" : r.ls).find();
        list.add(new CheckItem("executable", "Izin eksekusi hook", execOk, execOk ? "chmod 755 OK" : "File belum executable"));

        String lac = r.localAccessCtrl == null ? "" : r.localAccessCtrl;
        Matcher wem = Pattern.compile("web_ani_enable\\s*=\\s*(\\d+)").matcher(lac);
        String webEn = wem.find() ? wem.group(1) : "";
        Matcher wpm = Pattern.compile("web_service_port\\s*=\\s*(\\d+)").matcher(lac);
        String webPort = wpm.find() ? wpm.group(1) : "80";
        boolean webExpected = webEn.isEmpty() || "1".equals(webEn);
        boolean hasWeb80 = Pattern.compile("--dport\\s+" + Pattern.quote(webPort) + "\\b[^\\n]*-j\\s+ACCEPT").matcher(r.webAni == null ? "" : r.webAni).find();
        boolean hasWeb443 = Pattern.compile("--dport\\s+443\\b[^\\n]*-j\\s+ACCEPT").matcher(r.webAni == null ? "" : r.webAni).find();
        boolean webOk = !webExpected || (hasWeb80 && hasWeb443);
        String webDetail;
        if (!webOk) webDetail = "Rule ACCEPT web ANI belum lengkap (port " + webPort + "/443)";
        else if ("0".equals(webEn)) webDetail = "Nonaktif di konfigurasi (sesuai setelan)";
        else webDetail = "ACCEPT port " + webPort + " & 443 terpasang";
        list.add(new CheckItem("webAni", "Remote web WAN (web ANI)", webOk, webDetail));

        String aclHdr = r.aclHeader == null ? "" : r.aclHeader.trim();
        String[] hdrParts = aclHdr.isEmpty() ? new String[0] : aclHdr.split("\\s+");
        int aclCtl = 0;
        if (hdrParts.length > 0) {
            try { aclCtl = Integer.parseInt(hdrParts[0]); } catch (Exception ignored) {}
        }
        boolean aclActive = aclCtl == 1;
        String wanAcl = r.wanAcl == null ? "" : r.wanAcl;
        boolean wanAclOk = wanAcl.contains("input_ext_ds_acl") && (!aclActive || wanAcl.contains("-j DROP"));
        list.add(new CheckItem("wanAcl", "WAN ACL (input_ext_ds_acl)", wanAclOk,
                wanAclOk ? (aclActive ? "Chain dan final DROP terpasang" : "Chain tersedia; tidak ada entri ACL aktif (sesuai konfigurasi)")
                        : "Chain/rule WAN ACL belum lengkap"));

        String ifaceRaw = (r.tr069Iface == null ? "" : r.tr069Iface).replace("\u0000", "").trim();
        Matcher im = Pattern.compile("tr069_wan\\s*=\\s*([A-Za-z0-9_.-]+)").matcher(ifaceRaw);
        String iface = im.find() ? im.group(1) : "ppp0";
        String tr069 = r.tr069 == null ? "" : r.tr069;
        boolean trOk = Pattern.compile("-i\\s+" + Pattern.quote(iface) + "\\b[^\\n]*--dport\\s+" + p.tr069Port + "\\b[^\\n]*-j\\s+ACCEPT").matcher(tr069).find();
        list.add(new CheckItem("tr069", "TR-069 ACS connection request", trOk,
                trOk ? "ACCEPT -i " + iface + " port " + p.tr069Port + " terpasang" : "Rule ACCEPT -i " + iface + " port " + p.tr069Port + " belum ada"));

        boolean ifaceOk = ifaceRaw.contains("tr069_wan=" + iface);
        list.add(new CheckItem("tr069Iface", "File /fhconf/l3_TR069_ifname", ifaceOk,
                ifaceOk ? "Berisi tr069_wan=" + iface : "Isi tidak sesuai: " + (ifaceRaw.isEmpty() ? "(kosong)" : ifaceRaw)));
        return list;
    }

    private static VerifyRaw runVerifyCommands(RootShell root) throws IOException {
        VerifyRaw r = new VerifyRaw();
        r.hookMd5 = root.exec("md5sum /fhconf/ppp/ip-up 2>&1", 8000);
        r.ls = root.exec("ls -l /fhconf/ppp/ip-up 2>&1", 8000);
        r.localAccessCtrl = root.exec("cat /fhconf/local_access_ctrl 2>&1", 8000);
        r.webAni = root.exec("iptables -S input_ext_access_web_ani 2>&1", 8000);
        r.wanAcl = root.exec("iptables -S input_ext_ds_acl 2>&1", 8000);
        r.l3Info = root.exec("ls -l /fhconf/l3_advance.dat 2>&1; wc -c /fhconf/l3_advance.dat 2>&1", 8000);
        r.aclHeader = root.exec("dd if=/fhconf/l3_advance.dat bs=1 skip=16022 count=3 2>/dev/null | hexdump -v -e '1/1 \"%u \"' 2>&1; echo", 8000);
        r.tr069 = root.exec("iptables -S input_tr069_access 2>&1", 8000);
        r.tr069Iface = root.exec("cat /fhconf/l3_TR069_ifname 2>&1", 8000);
        r.ipupLog = root.exec("tail -n 5 /fhconf/ipup_hook.log 2>&1", 8000);
        return r;
    }

    // ---------------------------------------------------------------------
    // Operations
    // ---------------------------------------------------------------------

    private static DeviceInfo readDeviceInfo(WebClient web) throws IOException {
        Resp page = web.getPage("/state/deviceInfor.asp", null);
        return parseDeviceInfo(page.body);
    }

    public static OperationResult checkModem(AssetManager am, String host, String adminPassword, Logger log) {
        OperationResult res = new OperationResult();
        WebClient web = new WebClient(host);
        try {
            Profile p = loadDefaultProfile(am);
            log.progress("check", "running", "Cek modem");
            log.log("Menghubungi ONU di " + host + " ...");
            String pw = (adminPassword == null || adminPassword.isEmpty()) ? p.defaultAdminPassword : adminPassword;
            web.login(p.loginUser, pw);
            log.log("Login berhasil. Membaca informasi perangkat ...");
            DeviceInfo d = readDeviceInfo(web);
            res.device = d;
            if (matchesProfile(p, d)) {
                res.profileId = p.id;
                res.profileName = p.displayName;
                log.log("Profil cocok: " + p.displayName + ".");
            } else {
                log.log("Build ini belum ada di daftar profil yang didukung. Jangan pasang patch.");
            }
            res.ok = true;
            web.logout();
            return res;
        } catch (Exception e) {
            web.logout();
            res.error = e.getMessage();
            if (e instanceof FiberException) res.code = ((FiberException) e).code;
            log.log("ERROR: " + e.getMessage());
            return res;
        }
    }

    private static void waitDownThenUp(String host, Profile p, boolean expectDebugPort, Logger log) throws IOException {
        long start = System.currentTimeMillis();
        long timeout = p.rebootTimeoutMs;
        boolean sawDown = false;
        while (System.currentTimeMillis() - start < Math.min(timeout, 30000)) {
            boolean p80 = portOpen(host, 80, 700);
            boolean p27 = expectDebugPort && portOpen(host, p.debugPort, 700);
            if (!p80 && (!expectDebugPort || !p27)) { sawDown = true; break; }
            sleep(500);
        }
        long deadline = System.currentTimeMillis() + Math.max(10000, timeout - (System.currentTimeMillis() - start));
        long lastNotify = 0;
        while (System.currentTimeMillis() < deadline) {
            if (expectDebugPort) {
                if (portOpen(host, p.debugPort, 900)) return;
            } else if (portOpen(host, 80, 900)) {
                try {
                    WebClient w = new WebClient(host);
                    Resp r = w.get("/login_inter.asp", null, 3000);
                    if (r.status == 200) return;
                } catch (Exception ignored) {}
            }
            long now = System.currentTimeMillis();
            if (log != null && now - lastNotify > 8000) {
                lastNotify = now;
                long sec = (now - start) / 1000;
                log.progress("reboot", "running", "Menunggu ONU restart (" + sec + "s) — sambungkan kembali Wi-Fi ONU bila terputus");
                if (sec >= 8 && (sec % 24) < 8) {
                    log.log("Masih menunggu ONU... (" + sec + "s). Jika memakai Wi-Fi, sambungkan kembali ke SSID ONU bila terputus.");
                }
            }
            sleep(1000);
        }
        if (expectDebugPort) {
            throw new FiberException("Root shell debug (port " + p.debugPort + ") tidak terbuka setelah reboot. Jika memakai Wi-Fi, pastikan HP tersambung kembali ke SSID ONU; jika tetap gagal, pakai kabel LAN lalu ulangi.");
        }
        throw new FiberException("Web ONU tidak kembali tersedia setelah reboot. Jika memakai Wi-Fi, sambungkan kembali ke SSID ONU; jika tetap gagal, pakai kabel LAN lalu ulangi.");
    }

    private static class Session {
        final String host;
        final Profile p;
        final Logger log;
        final WebClient web;
        RootShell root = null;
        Session(String host, Profile p, Logger log) {
            this.host = host; this.p = p; this.log = log; this.web = new WebClient(host);
        }
    }

    private static void cleanupDebug(Session s, List<String> warnings) {
        if (s.root == null) return;
        String cleanupCmd = "rm -f /fhconf/" + s.p.markerFile + " /fhconf/fiberfix.config /fhconf/cfg_tmp.config /tmp/fiberfix_* /fhconf/root_debug 2>/dev/null; " +
                "i=0; while iptables -C INPUT -i " + s.p.debugIface + " -p tcp --dport " + s.p.debugPort + " -j ACCEPT 2>/dev/null && [ $i -lt 5 ]; do " +
                "iptables -D INPUT -i " + s.p.debugIface + " -p tcp --dport " + s.p.debugPort + " -j ACCEPT; i=$((i+1)); done";
        try {
            String out = s.root.exec(cleanupCmd, 6000);
            s.log.log("Cleanup file/rule debug: " + (out.trim().isEmpty() ? "ok" : out.trim()));
        } catch (Exception e) {
            s.log.log("Cleanup warning: " + e.getMessage());
        }
        String killCmd = "kill -9 $(ps | grep 'busybox telnetd -p " + s.p.debugPort + "' | grep -v grep | awk '{print $1}') 2>/dev/null";
        try { s.root.writeRaw(killCmd + "\n"); } catch (Exception ignored) {}
        sleep(450);
        try { s.root.close(); } catch (Exception ignored) {}
        s.root = null;
        sleep(700);
        if (portOpen(s.host, s.p.debugPort, 900)) {
            try {
                RootShell sh = RootShell.open(s.host, s.p.debugPort);
                sh.writeRaw(killCmd + "\n");
                sleep(350);
                sh.close();
                sleep(700);
            } catch (Exception ignored) {}
            if (portOpen(s.host, s.p.debugPort, 900)) {
                warnings.add("Port debug " + s.p.debugPort + " masih terbuka setelah cleanup.");
                s.log.log("PERINGATAN: port debug " + s.p.debugPort + " masih terbuka.");
            }
        }
    }

    private static OperationResult bootstrapOperation(AssetManager am, String host, String adminPassword, String mode, Logger log) {
        OperationResult res = new OperationResult();
        res.mode = mode;
        Session s = null;
        try {
            log.log("Memuat profil ...");
            Profile p = loadDefaultProfile(am);
            s = new Session(host, p, log);
            log.progress("login", "running", "Login admin");
            s.web.login(p.loginUser, adminPassword);
            log.log("Login web berhasil.");
            DeviceInfo d = readDeviceInfo(s.web);
            res.device = d;
            if (!matchesProfile(p, d)) {
                throw new FiberException("Build perangkat tidak cocok dengan profil " + p.displayName + ". Terdeteksi: " + d.model + " / " + d.software);
            }
            log.log("Perangkat: " + d.model + " / " + d.software + " (serial " + (d.serial == null || d.serial.isEmpty() ? "?" : d.serial) + ")");
            log.progress("login", "ok", "Login berhasil");
            log.progress("device", "ok", d.model + " " + d.software);

            String debugHook = buildDebugHook(p.hookContent, p);
            ConfigUpload cfg = makeConfigUpload(Arrays.asList(
                    new FileEntry("ppp/ip-up", debugHook.getBytes(StandardCharsets.UTF_8), 0755),
                    new FileEntry(p.markerFile, "1\n".getBytes(StandardCharsets.UTF_8), 0644)
            ));
            log.log("Menyiapkan bootstrap debug (tar.gz " + cfg.gzLength + " B, CRC " + Integer.toHexString(cfg.crc) + ").");
            log.progress("bootstrap", "running", "Upload konfigurasi bootstrap");
            Resp up = s.web.uploadConfig(cfg.data, p.configFile, p, null);
            if (!(up.status == 200 && (up.body + up.raw).toLowerCase(Locale.ROOT).contains("success"))) {
                throw new FiberException("Upload konfigurasi bootstrap gagal (HTTP " + up.status + "): " + up.body.substring(0, Math.min(160, up.body.length())));
            }
            log.log("Upload bootstrap diterima. ONU akan reboot otomatis ...");
            log.progress("bootstrap", "ok", "Bootstrap terkirim, menunggu reboot");
            log.progress("reboot", "running", "Menunggu ONU reboot & root shell — jika Wi-Fi putus, sambungkan kembali ke SSID ONU");
            waitDownThenUp(host, p, true, log);
            log.progress("reboot", "ok", "ONU kembali online, root shell siap");
            log.log("Menghubungkan root shell sementara ...");
            s.root = RootShell.open(host, p.debugPort);
            String uid = s.root.exec("id 2>&1", 6000);
            log.log("Root shell: " + uid.replaceAll("\\s+", " ").trim());
            if (!uid.contains("uid=0")) throw new FiberException("Root shell terbuka tetapi bukan uid 0.");
            log.progress("debug", "ok", "Root shell sementara aktif");

            log.progress("upload", "running", "Upload hook final");
            byte[] hookBytes = p.hookContent.getBytes(StandardCharsets.UTF_8);
            String expectedMd5 = md5Hex(hookBytes);
            s.root.uploadFile("/tmp/fiberfix_ip-up.hook", p.hookContent);
            String upMd5 = s.root.exec("md5sum /tmp/fiberfix_ip-up.hook 2>&1", 8000);
            if (!upMd5.toLowerCase(Locale.ROOT).contains(expectedMd5)) throw new FiberException("Checksum hook hasil upload tidak cocok.");
            log.log("Upload hook OK (md5 " + expectedMd5 + ").");
            log.progress("upload", "ok", "Checksum cocok");

            log.progress("install", "running", "Memasang hook final & menjalankan");
            String installOut = s.root.exec(
                    "mkdir -p /fhconf/ppp; cp -f /tmp/fiberfix_ip-up.hook /fhconf/ppp/ip-up.fftmp; " +
                            "chmod 755 /fhconf/ppp/ip-up.fftmp; mv -f /fhconf/ppp/ip-up.fftmp /fhconf/ppp/ip-up; sync; " +
                            "sh /fhconf/ppp/ip-up ppp0 2>&1; echo __INSTALL_RC=$?", 12000);
            log.log("Install output: " + installOut.replaceAll("\\s+", " ").trim());
            if (installOut.contains("__INSTALL_RC=") && !installOut.contains("__INSTALL_RC=0")) {
                throw new FiberException("Hook dijalankan tetapi mengembalikan exit code non-zero.");
            }
            log.progress("install", "ok", "Hook final terpasang");

            log.progress("verify", "running", "Memverifikasi rule");
            VerifyRaw raw = runVerifyCommands(s.root);
            List<CheckItem> checks = parseVerifyOutputs(raw, p);
            res.checks = checks;
            boolean allOk = true;
            for (CheckItem c : checks) {
                log.log((c.ok ? "OK" : "GAGAL") + " - " + c.label + ": " + c.detail);
                if (!c.ok) allOk = false;
            }
            if (!allOk) {
                StringBuilder bad = new StringBuilder();
                for (CheckItem c : checks) if (!c.ok) { if (bad.length() > 0) bad.append(", "); bad.append(c.label); }
                throw new FiberException("Verifikasi pasca-install gagal: " + bad);
            }
            log.progress("verify", "ok", "Semua rule terverifikasi");
            res.ok = true;
            return res;
        } catch (Exception e) {
            res.error = e.getMessage();
            if (e instanceof FiberException) res.code = ((FiberException) e).code;
            if (s != null) s.log.log("ERROR: " + e.getMessage());
            return res;
        } finally {
            if (s != null) {
                log.progress("cleanup", "running", "Membersihkan akses debug");
                try {
                    cleanupDebug(s, res.warnings);
                    log.progress("cleanup", "ok", res.warnings.isEmpty() ? "Akses debug ditutup" : "Selesai dengan peringatan");
                } catch (Exception e) {
                    res.warnings.add("Cleanup error: " + e.getMessage());
                    log.progress("cleanup", "fail", "Cleanup bermasalah");
                }
                try { s.web.logout(); } catch (Exception ignored) {}
                log.log("Selesai.");
            }
        }
    }

    public static OperationResult installPatch(AssetManager am, String host, String adminPassword, Logger log) {
        return bootstrapOperation(am, host, adminPassword, "install", log);
    }

    public static OperationResult verifyPatch(AssetManager am, String host, String adminPassword, Logger log) {
        return bootstrapOperation(am, host, adminPassword, "verify", log);
    }

    public static OperationResult rollbackPatch(AssetManager am, String host, String adminPassword, Logger log) {
        OperationResult res = new OperationResult();
        WebClient web = new WebClient(host);
        try {
            Profile p = loadDefaultProfile(am);
            log.progress("login", "running", "Login admin");
            web.login(p.loginUser, adminPassword);
            log.log("Login web berhasil.");
            DeviceInfo d = readDeviceInfo(web);
            res.device = d;
            if (!matchesProfile(p, d)) throw new FiberException("Build perangkat tidak cocok dengan profil.");
            log.progress("login", "ok", "Login berhasil");
            ConfigUpload cfg = makeConfigUpload(Arrays.asList(new FileEntry("ppp/ip-up", p.factoryHookContent.getBytes(StandardCharsets.UTF_8), 0755)));
            log.progress("rollback", "running", "Upload hook bawaan");
            Resp up = web.uploadConfig(cfg.data, p.configFile, p, null);
            if (!(up.status == 200 && (up.body + up.raw).toLowerCase(Locale.ROOT).contains("success"))) {
                throw new FiberException("Upload rollback gagal (HTTP " + up.status + "): " + up.body.substring(0, Math.min(160, up.body.length())));
            }
            log.log("Rollback diterima. ONU reboot otomatis ...");
            log.progress("rollback", "ok", "Hook bawaan dikirim");
            log.progress("reboot", "running", "Menunggu ONU kembali online — jika Wi-Fi putus, sambungkan kembali ke SSID ONU");
            waitDownThenUp(host, p, false, log);
            log.progress("reboot", "ok", "ONU kembali online");
            res.ok = true;
            log.log("Rollback selesai. Hook /fhconf/ppp/ip-up sudah kembali ke bawaan pabrik.");
            return res;
        } catch (Exception e) {
            res.error = e.getMessage();
            if (e instanceof FiberException) res.code = ((FiberException) e).code;
            log.log("ERROR: " + e.getMessage());
            return res;
        } finally {
            web.logout();
        }
    }

    public static OperationResult rebootOnu(AssetManager am, String host, String adminPassword, Logger log) {
        OperationResult res = new OperationResult();
        WebClient web = new WebClient(host);
        try {
            Profile p = loadDefaultProfile(am);
            log.progress("login", "running", "Login admin");
            web.login(p.loginUser, adminPassword);
            log.log("Login web berhasil.");
            log.progress("login", "ok", "Login berhasil");
            Resp page = web.get("/management/reboot.asp", "http://" + host + "/tomenu.html", 8000);
            if (page.status != 200) throw new FiberException("Halaman reboot tidak bisa dibuka (HTTP " + page.status + ").");
            String token = parseToken(page.body);
            if (token.isEmpty()) throw new FiberException("Token CSRF reboot tidak ditemukan.");
            log.progress("reboot", "running", "Mengirim perintah restart");
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Content-Type", "application/x-www-form-urlencoded");
            h.put("Referer", "http://" + host + "/management/reboot.asp");
            Resp rb = web.request("POST", "/goform/reboot", ("n/a&x-csrftoken=" + token).getBytes(StandardCharsets.UTF_8), h, 8000);
            if (!(rb.status == 200 && rb.body.contains("0"))) {
                throw new FiberException("Perintah reboot ditolak ONU (HTTP " + rb.status + ").");
            }
            log.log("Perintah reboot diterima. Menunggu ONU restart ...");
            log.progress("reboot", "ok", "ONU sedang restart");
            log.progress("wait", "running", "Menunggu ONU online kembali — jika Wi-Fi putus, sambungkan kembali ke SSID ONU");
            waitDownThenUp(host, p, false, log);
            log.progress("wait", "ok", "ONU kembali online");
            res.ok = true;
            log.log("Restart ONU selesai. Web ONU sudah tersedia kembali.");
            return res;
        } catch (Exception e) {
            res.error = e.getMessage();
            if (e instanceof FiberException) res.code = ((FiberException) e).code;
            log.log("ERROR: " + e.getMessage());
            return res;
        } finally {
            web.logout();
        }
    }
}
