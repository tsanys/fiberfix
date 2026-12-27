package id.fiberfix.teknisi;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** WAN, route, HTTPS, remote control, and SSID over the HG6243C admin UI. */
public class Provision {

    public static class Wan {
        public String index = "";
        public String name = "";
        public String routeName = "";
        public String serviceName = "";
        public String connectionName = "";
        public String ipModeName = "";
        public String vlan = "";
        public String priority = "";
        public String username = "";
        public String linkState = "";
        public String ip = "";
        public String mask = "";
        public String gateway = "";
        public String dns = "";
        public boolean connected;
        public boolean nat;
        public int serviceType = -1;
        public int connectionType = -1;
    }

    public static class Wifi {
        public int index;
        public String ssid = "";
        public String authMode = "";
        public String encrypType = "";
        public boolean hidden;
    }

    public static class Snapshot {
        public List<Wan> wans = new ArrayList<>();
        public boolean routeEnabled;
        public String routeWan = "";
        public boolean httpsEnabled;
        public boolean remoteEnabled;
        public List<Wifi> wifi = new ArrayList<>();
        public String token = "";
        public boolean pppoeUp;
        public boolean remoteReady;
        public int wifiMax = 1;
        public Wan active;

        String routeNameOfActive() {
            if (active == null) return "";
            if (active.routeName != null && !active.routeName.isEmpty()) return active.routeName;
            return active.name == null ? "" : active.name;
        }
    }

    public static class Result {
        public boolean ok;
        public String error;
        public boolean verifyDeferred;
        public Snapshot service;
        public FiberFixEngine.OperationResult patch;
    }

    private static String decode(String s) {
        if (s == null) return "";
        return s.replace("axs@o", ".")
                .replace("&#32;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"");
    }

    private static String jsAssign(String html, String name) {
        Matcher m = Pattern.compile("(?:var\\s+)?" + Pattern.quote(name) + "\\s*=\\s*(['\"])([\\s\\S]*?)\\1").matcher(html == null ? "" : html);
        return m.find() ? decode(m.group(2)) : "";
    }

    private static List<String> splitPipe(String s) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        String[] parts = s.split("\\|", -1);
        int end = parts.length;
        if (end > 0 && parts[end - 1].isEmpty()) end--;
        for (int i = 0; i < end; i++) out.add(parts[i]);
        return out;
    }

    private static String serviceName(int mode) {
        switch (mode) {
            case 0: return "TR069";
            case 1: return "INTERNET";
            case 2: return "TR069_INTERNET";
            case 3: return "Other";
            case 4: return "VOIP";
            case 5: return "VOIP_INTERNET";
            case 16: return "TR069_VOIP";
            case 17: return "TR069_VOIP_INTERNET";
            default: return String.valueOf(mode);
        }
    }

    private static boolean isIpv4(String s) {
        return s != null && s.matches("(?:\\d{1,3}\\.){3}\\d{1,3}") && !"0.0.0.0".equals(s);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }

    private static void add(StringBuilder body, String k, String v) {
        if (body.length() > 0) body.append('&');
        body.append(enc(k)).append('=').append(enc(v));
    }

    private static FiberFixEngine.Resp postGoform(FiberFixEngine.WebClient web, String path, String body, String referer) throws IOException {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/x-www-form-urlencoded");
        h.put("Referer", referer);
        return web.request("POST", path, body.getBytes("UTF-8"), h, 20000);
    }

    public static Snapshot read(FiberFixEngine.WebClient web) throws IOException {
        String host = web.host;
        FiberFixEngine.Resp wanPage = web.getPage("/internet/wan_new.asp", "http://" + host + "/tomenu.html");
        FiberFixEngine.Resp statePage = web.getPage("/state/wan_state.asp", "http://" + host + "/tomenu.html");
        FiberFixEngine.Resp routePage = web.getPage("/internet/ipv4_def_route.asp", "http://" + host + "/tomenu.html");
        FiberFixEngine.Resp httpsPage = web.getPage("/security/https_enable.asp", "http://" + host + "/tomenu.html");
        FiberFixEngine.Resp rcPage = web.getPage("/security/remote_control.asp", "http://" + host + "/tomenu.html");
        String token = FiberFixEngine.parseToken(wanPage.body);
        if (token.isEmpty()) token = FiberFixEngine.parseToken(httpsPage.body);
        if (token.isEmpty()) throw new FiberFixEngine.FiberException("Token CSRF tidak ditemukan. Sesi admin mungkin sudah habis.");

        Snapshot snap = new Snapshot();
        snap.token = token;
        snap.wans = parseWan(wanPage.body, statePage.body);
        snap.routeEnabled = "1".equals(jsAssign(routePage.body, "v4_dr_enable"));
        Matcher sel = Pattern.compile("showSelectNodeByValue\\(\\s*v4_dr_wanNode\\s*,\\s*'([^']*)'").matcher(routePage.body);
        if (sel.find()) snap.routeWan = sel.group(1);
        snap.httpsEnabled = "1".equals(jsAssign(httpsPage.body, "https_enalbe_value"));
        Matcher rc = Pattern.compile("value\\s*==\\s*'([01])'").matcher(rcPage.body);
        snap.remoteEnabled = rc.find() && "1".equals(rc.group(1));
        try {
            FiberFixEngine.Resp wifi = postGoform(web, "/goform/wirelessGetSecurity", "n/a&x-csrftoken=" + enc(token), "http://" + host + "/wireless/security.asp");
            if (wifi.status == 200) snap.wifi = parseWifi(wifi.body);
        } catch (Exception ignored) {
        }
        try {
            FiberFixEngine.Resp secPage = web.getPage("/wireless/security.asp", "http://" + host + "/tomenu.html");
            int max = parseInt(jsAssign(secPage.body, "MBSSID_MAX"), 1);
            if (max >= 1) snap.wifiMax = Math.min(8, max);
        } catch (Exception ignored) {
        }
        for (Wan w : snap.wans) {
            if (w.connected && w.connectionType == 1 && (w.serviceType == 1 || w.serviceType == 2 || w.serviceType == 5 || w.serviceType == 17)) {
                snap.active = w;
                snap.pppoeUp = true;
                break;
            }
        }
        snap.remoteReady = snap.pppoeUp && snap.routeEnabled && snap.httpsEnabled && snap.remoteEnabled;
        return snap;
    }

    private static List<Wan> parseWan(String wanHtml, String stateHtml) {
        int size = 0;
        try { size = Integer.parseInt(jsAssign(wanHtml, "wan_size")); } catch (Exception ignored) {}
        List<String> indexes = splitPipe(jsAssign(wanHtml, "wan_Index"));
        List<String> users = splitPipe(jsAssign(wanHtml, "wan_pp_n"));
        List<String> vids = splitPipe(jsAssign(wanHtml, "wanVIDDate"));
        List<String> pris = splitPipe(jsAssign(wanHtml, "wanPriorityDate"));
        List<String> types = splitPipe(jsAssign(wanHtml, "wanTypeDate"));
        List<String> modes = splitPipe(jsAssign(wanHtml, "wanmodeDate"));
        List<String> addrs = splitPipe(jsAssign(wanHtml, "wanaddress_modeDate"));
        List<String> nats = splitPipe(jsAssign(wanHtml, "wanNatDate"));
        Map<String, String> names = new LinkedHashMap<>();
        Matcher nm = Pattern.compile("id=['\"]wan_name_(\\d+)['\"][^>]*>([^<]*)<").matcher(wanHtml);
        while (nm.find()) names.put(nm.group(1), decode(nm.group(2)).trim());
        List<String[]> stateRows = new ArrayList<>();
        Matcher row = Pattern.compile("<tr\\b[^>]*id=['\"]record_\\d+['\"][\\s\\S]*?</tr>").matcher(stateHtml);
        while (row.find()) {
            Matcher cell = Pattern.compile("<td\\b[^>]*>([\\s\\S]*?)</td>").matcher(row.group());
            List<String> cells = new ArrayList<>();
            while (cell.find()) cells.add(decode(cell.group(1).replaceAll("<[^>]+>", "")).replaceAll("\\s+", " ").trim());
            stateRows.add(cells.toArray(new String[0]));
        }
        List<String> gws = splitPipe(jsAssign(stateHtml, "wan_gateway_bufftemp"));
        List<Wan> wans = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            Wan w = new Wan();
            w.index = i < indexes.size() && !indexes.get(i).isEmpty() ? indexes.get(i) : String.valueOf(i);
            int mode = parseInt(i < modes.size() ? modes.get(i) : "", -1);
            int conn = parseInt(i < types.size() ? types.get(i) : "", -1);
            int ipMode = parseInt(i < addrs.size() ? addrs.get(i) : "", -1);
            w.serviceType = mode;
            w.connectionType = conn;
            w.serviceName = serviceName(mode);
            w.connectionName = conn == 0 ? "Bridge" : conn == 1 ? "Route" : "";
            w.ipModeName = ipMode == 2 ? "PPPoE" : ipMode == 1 ? "Static" : ipMode == 0 ? "DHCP" : "";
            w.vlan = i < vids.size() ? vids.get(i) : "";
            w.priority = i < pris.size() ? pris.get(i) : "";
            w.username = i < users.size() ? users.get(i) : "";
            w.nat = i < nats.size() && "1".equals(nats.get(i));
            w.name = names.containsKey(w.index) ? names.get(w.index) : "";
            w.routeName = w.name.replaceFirst("^\\d+_", "");
            String[] st = i < stateRows.size() ? stateRows.get(i) : new String[0];
            if (st.length >= 8) {
                w.linkState = st[1];
                w.ip = st[4];
                w.mask = st[5];
                w.dns = st.length > 6 ? st[6] : "";
            }
            w.gateway = i < gws.size() ? gws.get(i) : "";
            w.connected = w.linkState.toLowerCase(Locale.ROOT).contains("up") && isIpv4(w.ip);
            wans.add(w);
        }
        return wans;
    }

    private static int parseInt(String s, int fallback) {
        try { return Integer.parseInt(s); } catch (Exception e) { return fallback; }
    }

    private static List<Wifi> parseWifi(String body) {
        List<Wifi> out = new ArrayList<>();
        String[] lines = (body == null ? "" : body).split("\n");
        for (int i = 1; i < lines.length; i++) {
            String[] f = lines[i].split("\r", -1);
            if (f.length < 3) continue;
            Wifi w = new Wifi();
            w.index = out.size() + 1;
            w.ssid = f.length > 24 && !f[24].isEmpty() ? f[24] : f[0];
            w.authMode = f[2];
            w.encrypType = f.length > 3 ? f[3] : "";
            w.hidden = f.length > 25 && "1".equals(f[25]);
            if (!w.ssid.isEmpty() || !w.authMode.isEmpty()) out.add(w);
        }
        return out;
    }

    public static void validateWan(String user, String pass, String vlan, String priority) {
        if (user == null || user.trim().isEmpty()) throw new IllegalArgumentException("Username PPPoE wajib diisi.");
        if (user.trim().length() > 64) throw new IllegalArgumentException("Username PPPoE terlalu panjang (maks 64).");
        if (pass == null || pass.isEmpty()) throw new IllegalArgumentException("Password PPPoE wajib diisi.");
        if (pass.length() > 64) throw new IllegalArgumentException("Password PPPoE terlalu panjang (maks 64).");
        int v = parseInt(vlan, -1);
        int p = parseInt(priority, -1);
        if (v < 1 || v > 4094) throw new IllegalArgumentException("VLAN harus angka 1–4094.");
        if (p < 0 || p > 7) throw new IllegalArgumentException("Priority harus angka 0–7.");
    }

    private static void assertNoDuplicate(List<Wan> wans, String vlan) {
        for (Wan w : wans) {
            if (vlan.equals(w.vlan)) {
                throw new IllegalArgumentException("VLAN " + vlan + " sudah dipakai WAN " + (w.name.isEmpty() ? w.index : w.name) + ".");
            }
        }
        int routes = 0;
        for (Wan w : wans) if (w.connectionType == 1) routes++;
        if (routes >= 4) throw new IllegalArgumentException("ONU sudah punya 4 WAN route. Hapus salah satu sebelum menambah.");
        if (wans.size() >= 8) throw new IllegalArgumentException("Daftar WAN sudah penuh (8).");
    }

    public static void addWan(FiberFixEngine.WebClient web, Snapshot snap, String user, String pass, String vlan, String priority) throws IOException {
        validateWan(user, pass, vlan, priority);
        assertNoDuplicate(snap.wans, vlan.trim());
        StringBuilder body = new StringBuilder();
        add(body, "wan_enable", "1");
        add(body, "vlan_enable", "1");
        add(body, "wan_connectionmode", "1");
        add(body, "wan_connectionType", "1");
        add(body, "vlan_mode", "1");
        add(body, "wan_vid", vlan.trim());
        add(body, "wan_priority", priority.trim());
        add(body, "nat_enable", "1");
        add(body, "dns_enable", "1");
        add(body, "wan_mtu", "1492");
        add(body, "wan_feBox", "1");
        add(body, "wan_feBox", "2");
        add(body, "wan_feBox", "4");
        add(body, "wan_feBox", "8");
        add(body, "wan_ssidBox", "1");
        add(body, "ipv6_enable", "1");
        add(body, "ipModel", "2");
        add(body, "pppoeUser", user.trim());
        add(body, "pppoePass", pass);
        add(body, "pppoeOPMode", "0");
        add(body, "pppoeRetryPeriod", "20");
        add(body, "fw_curIndex", "new");
        add(body, "csrftoken", snap.token);
        FiberFixEngine.Resp res = postGoform(web, "/goform/WanTr069Cfg", body.toString(), "http://" + web.host + "/internet/wan_new.asp");
        if (res.status >= 400) throw new FiberFixEngine.FiberException("ONU menolak penambahan WAN (HTTP " + res.status + ").");
    }

    public static void deleteWan(FiberFixEngine.WebClient web, Snapshot snap, String index) throws IOException {
        if (index == null || !index.matches("\\d+")) throw new IllegalArgumentException("Index WAN tidak valid.");
        boolean found = false;
        for (Wan w : snap.wans) if (index.equals(w.index)) found = true;
        if (!found) throw new IllegalArgumentException("WAN index " + index + " tidak ditemukan.");
        StringBuilder body = new StringBuilder();
        add(body, "pf_ID_" + index, index);
        add(body, "pf_removeFlag", index);
        add(body, "csrftoken", snap.token);
        FiberFixEngine.Resp res = postGoform(web, "/goform/WanTr069Delete", body.toString(), "http://" + web.host + "/internet/wan_new.asp");
        if (res.status >= 400) throw new FiberFixEngine.FiberException("ONU menolak penghapusan WAN (HTTP " + res.status + ").");
    }

    public static void configureRemote(FiberFixEngine.WebClient web, Snapshot snap, FiberFixEngine.Logger log) throws IOException {
        if (snap.active == null) throw new FiberFixEngine.FiberException("Tidak ada WAN INTERNET yang PPPoE-nya sudah dapat IP.");
        String wanValue = snap.active.routeName != null && !snap.active.routeName.isEmpty() ? snap.active.routeName : snap.active.name;
        if (!snap.routeEnabled || (snap.routeWan != null && !snap.routeWan.isEmpty() && !snap.routeWan.equals(wanValue) && !snap.routeWan.equals(snap.active.name))) {
            if (log != null) log.log("Mengaktifkan default route ke " + wanValue + ".");
            StringBuilder body = new StringBuilder();
            add(body, "v4_dr_enable", "1");
            add(body, "v4_dr_enableFlag", "1");
            add(body, "v4_dr_wan", wanValue);
            add(body, "csrftoken", snap.token);
            postGoform(web, "/goform/set_v4_def_route", body.toString(), "http://" + web.host + "/internet/ipv4_def_route.asp");
            snap = read(web);
        }
        if (!snap.httpsEnabled) {
            if (log != null) log.log("Mengaktifkan HTTPS.");
            StringBuilder body = new StringBuilder();
            add(body, "https_check", "1");
            add(body, "csrftoken", snap.token);
            postGoform(web, "/goform/setHttpsEnable", body.toString(), "http://" + web.host + "/security/https_enable.asp");
            snap = read(web);
        }
        if (!snap.remoteEnabled) {
            if (log != null) log.log("Mengaktifkan remote control.");
            StringBuilder body = new StringBuilder();
            add(body, "recontrol_check", "1");
            add(body, "csrftoken", snap.token);
            postGoform(web, "/goform/setRemoteControl", body.toString(), "http://" + web.host + "/security/remote_control.asp");
        }
    }

    public static void setSsid(FiberFixEngine.WebClient web, Snapshot snap, int index, String ssid, String wifiPassword) throws IOException {
        String name = ssid == null ? "" : ssid.trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Nama SSID wajib diisi.");
        if (name.length() > 32) throw new IllegalArgumentException("SSID maksimal 32 karakter.");
        if (index < 1 || index > 8) throw new IllegalArgumentException("Index SSID tidak valid.");
        if (wifiPassword == null || wifiPassword.length() < 8 || wifiPassword.length() > 63) {
            throw new IllegalArgumentException("Password Wi-Fi wajib diisi (8–63). ONU tidak mengembalikan password lama.");
        }
        Wifi current = null;
        for (Wifi w : snap.wifi) if (w.index == index) current = w;
        String auth = (wifiPassword != null && !wifiPassword.isEmpty()) ? "WPAPSKWPA2PSK" : (current != null && !current.authMode.isEmpty() ? current.authMode : "WPAPSKWPA2PSK");
        String enc = (wifiPassword != null && !wifiPassword.isEmpty()) ? "AES" : (current != null && !current.encrypType.isEmpty() ? current.encrypType : "AES");
        String cipher = enc.toUpperCase(Locale.ROOT).contains("TKIP") && enc.toUpperCase(Locale.ROOT).contains("AES") ? "2" : "TKIP".equalsIgnoreCase(enc) ? "0" : "1";
        StringBuilder body = new StringBuilder();
        add(body, "ssidIndex", String.valueOf(index));
        add(body, "SSIDEnable", "enable");
        add(body, "ssidName", name);
        add(body, "bssid_num", "1");
        add(body, "security_mode", auth);
        add(body, "security_shared_mode", "NONE".equalsIgnoreCase(enc) ? "None" : enc);
        add(body, "cipher", cipher);
        if (wifiPassword != null && !wifiPassword.isEmpty()) add(body, "passphrase", wifiPassword);
        if (current != null && current.hidden) add(body, "hssid", "1");
        add(body, "csrftoken", snap.token);
        FiberFixEngine.Resp res = postGoform(web, "/goform/APSecurity", body.toString(), "http://" + web.host + "/wireless/security.asp");
        if (res.status >= 400) throw new FiberFixEngine.FiberException("ONU menolak pengaturan SSID (HTTP " + res.status + ").");
    }

    private static Snapshot waitInternet(FiberFixEngine.WebClient web, FiberFixEngine.Logger log) throws IOException {
        long start = System.currentTimeMillis();
        Snapshot last = null;
        while (System.currentTimeMillis() - start < 90000) {
            last = read(web);
            if (last.pppoeUp) return last;
            if (log != null) log.log("PPPoE belum dapat IP. Menunggu...");
            try { Thread.sleep(4000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        return last;
    }

    public static Result inspect(String host, String password, FiberFixEngine.Profile profile, FiberFixEngine.Logger log) {
        Result r = new Result();
        FiberFixEngine.WebClient web = new FiberFixEngine.WebClient(host);
        try {
            web.login(profile.loginUser, password);
            if (log != null) log.log("Login web berhasil.");
            if (log != null) log.log("Membaca WAN, route, HTTPS, remote control, dan SSID...");
            r.service = read(web);
            r.ok = true;
            describe(r.service, log);
        } catch (Exception e) {
            r.error = e.getMessage();
            if (log != null) log.log("ERROR: " + e.getMessage());
        } finally {
            web.logout();
        }
        return r;
    }

    public static void describe(Snapshot s, FiberFixEngine.Logger log) {
        if (log == null || s == null) return;
        if (s.wans.isEmpty()) log.log("Belum ada WAN.");
        for (Wan w : s.wans) {
            log.log("WAN " + (w.name.isEmpty() ? w.index : w.name) + ": " + w.serviceName + " " + w.connectionName + " " + w.ipModeName
                    + " VLAN " + w.vlan + "/" + w.priority
                    + (w.username.isEmpty() ? "" : " user " + w.username)
                    + (w.connected ? " terhubung " + w.ip : " belum terhubung"));
        }
        log.log("Route default: " + (s.routeEnabled ? "aktif" : "mati")
                + (s.routeWan.isEmpty() ? "" : " → " + s.routeWan)
                + ". HTTPS: " + (s.httpsEnabled ? "aktif" : "mati")
                + ". Remote control: " + (s.remoteEnabled ? "aktif" : "mati") + ".");
        if (!s.wifi.isEmpty()) {
            StringBuilder sb = new StringBuilder("SSID: ");
            for (int i = 0; i < s.wifi.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(s.wifi.get(i).ssid);
            }
            log.log(sb.toString());
        }
    }

    public static Result add(String host, String password, FiberFixEngine.Profile profile, String user, String pass, String vlan, String pri, FiberFixEngine.Logger log) {
        Result r = new Result();
        FiberFixEngine.WebClient web = new FiberFixEngine.WebClient(host);
        try {
            validateWan(user, pass, vlan, pri);
            web.login(profile.loginUser, password);
            Snapshot snap = read(web);
            if (log != null) log.log("Menambah WAN INTERNET route PPPoE VLAN " + vlan.trim() + " priority " + pri.trim() + ".");
            addWan(web, snap, user, pass, vlan, pri);
            if (log != null) log.log("Perintah tambah WAN terkirim. Menunggu PPPoE...");
            r.service = waitInternet(web, log);
            r.ok = true;
        } catch (Exception e) {
            r.error = e.getMessage();
            if (log != null) log.log("ERROR: " + e.getMessage());
        } finally {
            web.logout();
        }
        return r;
    }

    public static Result delete(String host, String password, FiberFixEngine.Profile profile, String index, FiberFixEngine.Logger log) {
        Result r = new Result();
        FiberFixEngine.WebClient web = new FiberFixEngine.WebClient(host);
        try {
            web.login(profile.loginUser, password);
            Snapshot snap = read(web);
            String label = index;
            for (Wan w : snap.wans) if (index.equals(w.index)) label = w.name.isEmpty() ? w.index : w.name;
            if (log != null) log.log("Menghapus WAN " + label + ".");
            deleteWan(web, snap, index);
            try { Thread.sleep(1500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            r.service = read(web);
            r.ok = true;
            if (log != null) log.log("Penghapusan WAN selesai.");
        } catch (Exception e) {
            r.error = e.getMessage();
            if (log != null) log.log("ERROR: " + e.getMessage());
        } finally {
            web.logout();
        }
        return r;
    }

    public static Result remote(String host, String password, FiberFixEngine.Profile profile, FiberFixEngine.Logger log) {
        Result r = new Result();
        FiberFixEngine.WebClient web = new FiberFixEngine.WebClient(host);
        try {
            web.login(profile.loginUser, password);
            Snapshot snap = read(web);
            if (!snap.pppoeUp) throw new FiberFixEngine.FiberException("Tidak ada WAN INTERNET route yang PPPoE-nya sudah dapat IP. Tambah/cek WAN dulu.");
            if (log != null) log.log("WAN aktif: " + snap.active.name + " IP " + snap.active.ip + ".");
            configureRemote(web, snap, log);
            try { Thread.sleep(800); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            r.service = read(web);
            if (!r.service.routeEnabled || !r.service.httpsEnabled || !r.service.remoteEnabled) {
                throw new FiberFixEngine.FiberException("ONU belum menerapkan route, HTTPS, atau remote control.");
            }
            r.ok = true;
            if (log != null) log.log("Akses remote siap: route, HTTPS, dan remote control aktif.");
        } catch (Exception e) {
            r.error = e.getMessage();
            if (log != null) log.log("ERROR: " + e.getMessage());
        } finally {
            web.logout();
        }
        return r;
    }

    public static Result ssid(String host, String password, FiberFixEngine.Profile profile, int index, String name, String wifiPassword, FiberFixEngine.Logger log) {
        Result r = new Result();
        FiberFixEngine.WebClient web = new FiberFixEngine.WebClient(host);
        try {
            web.login(profile.loginUser, password);
            Snapshot snap = read(web);
            if (index > snap.wifiMax) throw new IllegalArgumentException("ONU ini hanya mendukung " + snap.wifiMax + " SSID yang bisa diubah.");
            if (log != null) log.log("Mengatur SSID " + index + " menjadi \"" + name.trim() + "\".");
            setSsid(web, snap, index, name, wifiPassword);
            try { Thread.sleep(1200); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            r.ok = true;
            try {
                r.service = read(web);
            } catch (Exception e) {
                r.verifyDeferred = true;
                if (log != null) log.log("Perubahan SSID sudah terkirim, tetapi verifikasi ulang gagal (" + e.getMessage() + "). Ini normal bila HP terhubung lewat Wi-Fi yang baru diganti. Sambungkan ke SSID \"" + name.trim() + "\" dengan password baru, lalu Cek WAN.");
                return r;
            }
            if (log != null) log.log("Pengaturan SSID terkirim.");
        } catch (Exception e) {
            r.error = e.getMessage();
            if (log != null) log.log("ERROR: " + e.getMessage());
        } finally {
            web.logout();
        }
        return r;
    }
}
