package id.fiberfix.teknisi;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.provider.Settings;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int C_BG = Color.parseColor("#F2EFE7");
    private static final int C_SURFACE = Color.parseColor("#FFFDF8");
    private static final int C_NAVY = Color.parseColor("#142C3E");
    private static final int C_INK = Color.parseColor("#172A38");
    private static final int C_MUTED = Color.parseColor("#687780");
    private static final int C_LINE = Color.parseColor("#DDD7C9");
    private static final int C_TEAL = Color.parseColor("#0F6B5C");
    private static final int C_AMBER = Color.parseColor("#C76A12");
    private static final int C_RED = Color.parseColor("#A83232");
    private static final int C_GREEN = Color.parseColor("#1F7A4D");
    private static final int C_SOFT_GREEN = Color.parseColor("#E8F5EC");
    private static final int C_SOFT_RED = Color.parseColor("#FDECEB");
    private static final int C_SOFT_AMBER = Color.parseColor("#FFF2DF");
    private static final int C_SOFT_NEUTRAL = Color.parseColor("#E9E4D7");

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private FiberFixEngine.Profile profile;
    private FiberFixEngine.DeviceInfo device;
    private boolean busy = false;
    private boolean checkOk = false;

    private EditText hostInput;
    private EditText passInput;
    private EditText ssidInput, ssidPass;
    private Button btnDefault, btnCheck, btnInstall, btnVerify, btnRestart, btnRollback;
    private Button btnInspect, btnAddWan, btnRemote, btnSsid, btnField, btnUpdate, btnTestWan;
    private Updater.UpdateInfo updateInfo;
    private boolean updating = false;
    private String pendingApkPath;
    private long lastUpdateLog = 0;
    private TextView serviceText, remoteText, ssidText, wanDetailText, wanDetailTitle, wanTestResult;
    private LinearLayout wanListContainer;
    private Spinner ssidSpinner;
    private Provision.Snapshot lastSnapshot;
    private List<Provision.Wan> shownWans = new ArrayList<>();
    private String selectedWan;
    private int selectedSsid = 1;
    private boolean populating;
    private boolean remoteReady;
    private TextView infoModel, infoSoftware, infoHardware, infoSerial, infoPon, infoState;
    private TextView compatChip, compatNote, connChip, connAdvice, checkMsg, statusText, verifyChip, warningBox;
    private String connType = "unknown";
    private LinearLayout verifyList;
    private LinearLayout verifyCard;
    private TextView logView;
    private ScrollView logScroll;

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable rounded(int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView cardTitle(String s) {
        TextView t = text(s, 16, C_INK, true);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        c.setBackground(rounded(C_SURFACE, 14, C_LINE, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private Button makeButton(String label, int bg, int fg, int strokeColor) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(rounded(bg, 10, strokeColor, strokeColor == 0 ? 0 : 1));
        b.setMinHeight(dp(48));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        b.setLayoutParams(lp);
        b.setStateListAnimator(null);
        return b;
    }

    private Button makeSmallButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setTextColor(C_MUTED);
        b.setBackground(rounded(Color.TRANSPARENT, 8, C_LINE, 1));
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        b.setMinimumHeight(dp(30));
        b.setMinimumWidth(dp(60));
        b.setStateListAnimator(null);
        return b;
    }

    private EditText labeled(LinearLayout parent, String label, boolean password) {
        TextView l = text(label, 12, C_MUTED, true);
        l.setPadding(0, dp(8), 0, dp(4));
        parent.addView(l);
        EditText e = makeInput("", password);
        parent.addView(e);
        return e;
    }

    private void showService(Provision.Snapshot s) {
        if (s == null) return;
        remoteReady = s.remoteReady;
        selectedWan = s.wans.isEmpty() ? null : s.wans.get(0).index;
        StringBuilder sb = new StringBuilder();
        sb.append("WAN internet: ").append(s.wans.isEmpty() ? "belum ada" : "ada").append('\n');
        sb.append("PPPoE: ").append(s.pppoeUp && s.active != null ? "terhubung " + s.active.ip : "belum dapat IP");
        serviceText.setText(sb.toString());

        StringBuilder rb = new StringBuilder();
        rb.append("Route: ").append(s.routeEnabled ? "aktif" : "mati");
        if (!s.routeWan.isEmpty()) rb.append(" → ").append(s.routeWan);
        rb.append("\nHTTPS: ").append(s.httpsEnabled ? "aktif" : "mati");
        rb.append("\nRemote control: ").append(s.remoteEnabled ? "aktif" : "mati");
        remoteText.setText(rb.toString());

        StringBuilder wb = new StringBuilder();
        if (s.wifi.isEmpty()) {
            wb.append("SSID belum terbaca.");
        } else {
            wb.append("SSID terpasang: ");
            for (int i = 0; i < s.wifi.size(); i++) {
                if (i > 0) wb.append(", ");
                wb.append(s.wifi.get(i).ssid);
            }
        }
        ssidText.setText(wb.toString());

        lastSnapshot = s;
        shownWans = new ArrayList<>(s.wans);
        Provision.Wan current = null;
        for (Provision.Wan w : shownWans) if (selectedWan != null && selectedWan.equals(w.index)) current = w;
        if (current == null && !shownWans.isEmpty()) {
            current = s.active != null ? s.active : shownWans.get(0);
            selectedWan = current.index;
        }
        if (shownWans.isEmpty()) selectedWan = null;
        renderWanList();
        populating = true;
        if (ssidSpinner != null) {
            List<String> labels = new ArrayList<>();
            for (int i = 1; i <= s.wifiMax; i++) {
                Provision.Wifi cur = null;
                for (Provision.Wifi w : s.wifi) if (w.index == i) cur = w;
                labels.add("SSID " + i + (cur != null && !cur.ssid.isEmpty() ? " — " + cur.ssid : ""));
            }
            ArrayAdapter<String> sa = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
            sa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            ssidSpinner.setAdapter(sa);
            selectedSsid = Math.max(1, Math.min(selectedSsid, s.wifiMax));
            ssidSpinner.setSelection(selectedSsid - 1);
            applySsidSelection(selectedSsid - 1);
        }
        populating = false;
        if (ssidSpinner != null && ssidSpinner.getSelectedItemPosition() >= 0) applySsidSelection(ssidSpinner.getSelectedItemPosition());
    }

    private void renderWanList() {
        if (wanListContainer == null) return;
        wanListContainer.removeAllViews();
        for (Provision.Wan w : shownWans) {
            boolean selected = selectedWan != null && selectedWan.equals(w.index);
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(dp(10), dp(10), dp(10), dp(10));
            item.setBackground(rounded(selected ? Color.parseColor("#F3FAF7") : C_SURFACE, 10,
                    selected ? C_TEAL : C_LINE, selected ? 2 : 1));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ilp.bottomMargin = dp(8);
            item.setLayoutParams(ilp);
            TextView title = text((w.name.isEmpty() ? "WAN " + w.index : w.name) + " · " + (w.connected ? w.ip : (w.linkState.isEmpty() ? "belum terhubung" : w.linkState)), 14, C_INK, true);
            item.addView(title);
            TextView sub = text(w.serviceName + " " + w.connectionName + " " + w.ipModeName + " · VLAN " + w.vlan + "/" + w.priority + (w.username.isEmpty() ? "" : " · " + w.username), 11, C_MUTED, false);
            sub.setPadding(0, dp(2), 0, dp(6));
            item.addView(sub);
            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            Button edit = makeSmallButton("Edit");
            edit.setBackground(rounded(C_SURFACE, 8, C_LINE, 1));
            edit.setTextColor(C_INK);
            Button del = makeSmallButton("Hapus");
            del.setBackground(rounded(C_SURFACE, 8, Color.parseColor("#D8B5B5"), 1));
            del.setTextColor(C_RED);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(78), dp(38));
            blp.rightMargin = dp(8);
            edit.setLayoutParams(blp);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(78), dp(38));
            del.setLayoutParams(dlp);
            edit.setOnClickListener(v -> openWanDialog(w));
            del.setOnClickListener(v -> confirmThenRun("Hapus WAN?", "WAN " + (w.name.isEmpty() ? "index " + w.index : w.name) + " (VLAN " + w.vlan + ") akan dihapus. Internet pada VLAN itu terputus.", "Hapus", () -> {
                selectedWan = null;
                runProvision("Hapus WAN", () -> Provision.delete(host(), passInput.getText().toString(), profile, w.index, makeLogger()));
            }));
            actions.addView(edit);
            actions.addView(del);
            item.addView(actions);
            final Provision.Wan clickWan = w;
            item.setOnClickListener(v -> {
                selectedWan = clickWan.index;
                renderWanList();
                showWanDetail(clickWan);
                statusText.setText("Detail WAN " + (clickWan.name.isEmpty() ? clickWan.index : clickWan.name) + " ditampilkan.");
            });
            wanListContainer.addView(item);
        }
        Provision.Wan current = null;
        for (Provision.Wan w : shownWans) if (selectedWan != null && selectedWan.equals(w.index)) current = w;
        showWanDetail(current);
    }

    private void showWanDetail(Provision.Wan w) {
        if (wanDetailTitle == null) return;
        if (w == null) {
            wanDetailTitle.setVisibility(View.GONE);
            wanDetailText.setVisibility(View.GONE);
            btnTestWan.setVisibility(View.GONE);
            wanTestResult.setVisibility(View.GONE);
            return;
        }
        wanDetailTitle.setVisibility(View.VISIBLE);
        wanDetailTitle.setText("Detail WAN — " + (w.name.isEmpty() ? "WAN " + w.index : w.name));
        StringBuilder d = new StringBuilder();
        d.append("Status: ").append(w.connected ? "Terhubung" : (w.linkState.isEmpty() ? "Belum terhubung" : w.linkState)).append('\n');
        d.append("PPPoE: ").append("PPPoE".equals(w.ipModeName) ? (w.connected ? "Terhubung — IP " + w.ip : "Belum dapat IP") : "—").append('\n');
        d.append("IP Address: ").append(w.ip == null || w.ip.isEmpty() ? "—" : w.ip).append('\n');
        d.append("Netmask: ").append(w.mask == null || w.mask.isEmpty() ? "—" : w.mask).append('\n');
        d.append("Gateway: ").append(w.gateway == null || w.gateway.isEmpty() ? "—" : w.gateway).append('\n');
        d.append("DNS: ").append(w.dns == null || w.dns.isEmpty() ? "—" : w.dns).append('\n');
        d.append("Tipe: ").append(w.serviceName).append(" · ").append(w.connectionName).append(" · ").append(w.ipModeName).append('\n');
        d.append("VLAN / Priority: ").append(w.vlan).append(" / ").append(w.priority).append('\n');
        d.append("Username PPPoE: ").append(w.username.isEmpty() ? "—" : w.username).append('\n');
        d.append("MTU: ").append(w.mtu.isEmpty() ? "—" : w.mtu).append('\n');
        d.append("NAT: ").append(w.nat ? "Aktif" : "Mati").append('\n');
        d.append("Uptime: ").append(w.uptime.isEmpty() ? "—" : w.uptime).append('\n');
        d.append("Bind LAN: ").append(w.lanBind.isEmpty() ? "—" : w.lanBind).append('\n');
        d.append("Bind SSID: ").append(w.ssidBind.isEmpty() ? "—" : w.ssidBind);
        wanDetailText.setText(d.toString());
        wanDetailText.setVisibility(View.VISIBLE);
        btnTestWan.setVisibility(View.VISIBLE);
        btnTestWan.setEnabled(!busy);
        wanTestResult.setVisibility(View.GONE);
    }

    private void openWanDialog(Provision.Wan existing) {
        if (busy || !checkOk) return;
        final boolean editing = existing != null;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(4));
        EditText user = labeled(box, "Username PPPoE", false);
        EditText pass = labeled(box, "Password PPPoE" + (editing ? " (kosongkan = tidak diubah)" : ""), true);
        EditText vlan = labeled(box, "VLAN (1–4094)", false);
        vlan.setInputType(InputType.TYPE_CLASS_NUMBER);
        EditText pri = labeled(box, "Priority (0–7)", false);
        pri.setInputType(InputType.TYPE_CLASS_NUMBER);
        EditText mtu = labeled(box, "MTU (1280–1500)", false);
        mtu.setInputType(InputType.TYPE_CLASS_NUMBER);
        CheckBox nat = new CheckBox(this);
        nat.setText("NAT aktif");
        nat.setTextColor(C_INK);
        nat.setChecked(editing ? existing.nat : true);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(8);
        nat.setLayoutParams(nlp);
        box.addView(nat);
        TextView note = text(editing ? "Password dikosongkan = pakai password lama. LAN/SSID bind dan tipe WAN dipertahankan." : "WAN baru: INTERNET / Route / PPPoE, NAT + DNS aktif, bind LAN 1–4 + SSID 1.", 11, C_MUTED, false);
        note.setPadding(0, dp(8), 0, 0);
        box.addView(note);
        if (editing) {
            user.setText(existing.username == null ? "" : existing.username);
            vlan.setText(existing.vlan == null ? "" : existing.vlan);
            pri.setText(existing.priority == null || existing.priority.isEmpty() ? "0" : existing.priority);
            mtu.setText(existing.mtu == null || existing.mtu.isEmpty() ? "1492" : existing.mtu);
        } else {
            pri.setText("0");
            mtu.setText("1492");
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(editing ? "Edit WAN" : "Tambah WAN PPPoE")
                .setView(scroll)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Simpan", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String u = user.getText().toString().trim();
            String p = pass.getText().toString();
            String vl = vlan.getText().toString().trim();
            String pr = pri.getText().toString().trim();
            String mt = mtu.getText().toString().trim();
            try {
                Provision.validateWanFields(u, p, vl, pr, mt, nat.isChecked(), editing);
            } catch (Exception e) {
                showNote(checkMsg, e.getMessage(), 2);
                Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                return;
            }
            dialog.dismiss();
            if (editing) {
                runProvision("Edit WAN", () -> Provision.edit(host(), passInput.getText().toString(), profile, existing.index, u, p, vl, pr, mt, nat.isChecked(), makeLogger()));
            } else {
                runProvision("Tambah WAN", () -> Provision.add(host(), passInput.getText().toString(), profile, u, p, vl, pr, mt, nat.isChecked(), makeLogger()));
            }
        }));
        dialog.show();
    }

    private void runTestWan() {
        if (busy || !checkOk || selectedWan == null) return;
        final String index = selectedWan;
        setBusy(true, "Tes internet WAN…");
        appendLog("=== Tes Internet WAN ===");
        wanTestResult.setVisibility(View.VISIBLE);
        wanTestResult.setText("Menguji ping 8.8.8.8 lewat WAN...");
        executor.execute(() -> {
            Provision.Result res;
            try {
                res = Provision.testWan(host(), passInput.getText().toString(), profile, index, makeLogger());
            } catch (Exception e) {
                res = new Provision.Result();
                res.error = e.getMessage();
            }
            Provision.Result done = res;
            runOnUiThread(() -> {
                String out = done.pingOutput != null && !done.pingOutput.isEmpty() ? done.pingOutput : (done.error == null ? "Tes internet gagal." : done.error);
                wanTestResult.setText(out);
                wanTestResult.setVisibility(View.VISIBLE);
                if (done.ok) {
                    statusText.setText("Tes internet berhasil.");
                    showNote(checkMsg, "Tes internet berhasil: WAN merespons ping 8.8.8.8.", 0);
                } else {
                    statusText.setText("Tes internet gagal.");
                    showNote(checkMsg, done.error == null ? "Tes internet gagal." : done.error, 2);
                }
                setBusy(false, null);
            });
        });
    }

    private void applySsidSelection(int pos) {
        if (populating || lastSnapshot == null || pos < 0) return;
        int idx = pos + 1;
        if (idx > lastSnapshot.wifiMax) return;
        selectedSsid = idx;
        String name = "";
        for (Provision.Wifi w : lastSnapshot.wifi) if (w.index == idx) name = w.ssid;
        ssidInput.setText(name);
        ssidPass.setText("");
    }

    private void runProvision(String label, java.util.concurrent.Callable<Provision.Result> job) {
        if (busy || !checkOk) return;
        setBusy(true, label + "…");
        appendLog("=== " + label + " ===");
        executor.execute(() -> {
            Provision.Result res;
            try {
                res = job.call();
            } catch (Exception e) {
                res = new Provision.Result();
                res.error = e.getMessage();
            }
            Provision.Result done = res;
            runOnUiThread(() -> {
                if (done.service != null) showService(done.service);
                if (done.ok) {
                    statusText.setText(label + " selesai.");
                    showNote(checkMsg, label + " selesai.", 0);
                } else {
                    statusText.setText(label + " gagal.");
                    showNote(checkMsg, done.error == null ? "Gagal. Lihat log." : done.error, 2);
                }
                setBusy(false, null);
            });
        });
    }

    private void runField() {
        if (busy || !checkOk) return;
        setBusy(true, "Menyiapkan lalu patch…");
        appendLog("=== Siapkan & Patch ===");
        final String host = host();
        final String pw = passInput.getText().toString();
        final String ssid = ssidInput.getText().toString();
        final String ssidPw = ssidPass.getText().toString();
        final int ssidNo = selectedSsid;
        executor.execute(() -> {
            FiberFixEngine.Logger log = makeLogger();
            Provision.Result prep = new Provision.Result();
            FiberFixEngine.WebClient web = new FiberFixEngine.WebClient(host);
            try {
                web.login(profile.loginUser, pw);
                log.log("Login web berhasil.");
                Provision.Snapshot snap = Provision.read(web);
                if (!snap.pppoeUp) {
                    throw new FiberFixEngine.FiberException("PPPoE belum terhubung. Tambah atau perbaiki WAN dulu lewat Cek WAN.");
                }
                Provision.configureRemote(web, snap, log);
                prep.service = Provision.read(web);
                if (!prep.service.remoteReady) throw new FiberFixEngine.FiberException("Akses remote belum lengkap. Patch tidak dijalankan.");
                prep.ok = true;
            } catch (Exception e) {
                prep.error = e.getMessage();
                log.log("ERROR: " + e.getMessage());
            } finally {
                web.logout();
            }
            FiberFixEngine.OperationResult patch = null;
            Provision.Result ssidResult = null;
            if (prep.ok) {
                patch = FiberFixEngine.installPatch(getAssets(), host, pw, log);
                if (patch != null && patch.ok && !ssid.trim().isEmpty()) {
                    log.log("Patch selesai. Mengatur SSID sebagai langkah terakhir.");
                    ssidResult = Provision.ssid(host, pw, profile, ssidNo, ssid, ssidPw, log);
                }
            }
            Provision.Result shown = prep;
            Provision.Result ssidShown = ssidResult;
            FiberFixEngine.OperationResult patched = patch;
            runOnUiThread(() -> {
                if (shown.service != null) showService(shown.service);
                if (ssidShown != null && ssidShown.service != null) showService(ssidShown.service);
                if (patched != null && patched.checks != null && !patched.checks.isEmpty()) renderVerify(patched.checks, patched.warnings);
                if (patched != null && patched.ok) {
                    if (ssidShown != null && !ssidShown.ok) {
                        statusText.setText("Patch selesai, SSID gagal.");
                        showNote(checkMsg, "Patch selesai, tetapi pengaturan SSID gagal: " + (ssidShown.error == null ? "lihat log" : ssidShown.error), 2);
                    } else {
                        statusText.setText(ssidShown != null ? "Siapkan, Patch & SSID selesai." : "Siapkan & Patch selesai.");
                        showNote(checkMsg, ssidShown != null ? "WAN, remote, patch, dan SSID selesai." : "WAN, remote, dan patch selesai.", 0);
                    }
                } else {
                    statusText.setText("Siapkan & Patch gagal.");
                    showNote(checkMsg, shown.error != null ? shown.error : (patched != null && patched.error != null ? patched.error : "Gagal. Lihat log."), 2);
                }
                setBusy(false, null);
            });
        });
    }

    private void updateConnectionType() {
        String type = "unknown";
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network n = cm.getActiveNetwork();
                NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
                if (caps != null) {
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) type = "lan";
                    else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) type = "wifi";
                    else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) type = "cellular";
                    else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) type = "other";
                }
            }
        } catch (Exception ignored) {}
        connType = type;
        if (connChip != null) {
            String label = "Koneksi: —";
            int bg = C_SOFT_NEUTRAL, fg = Color.parseColor("#4B5B64");
            if ("lan".equals(type)) { label = "LAN (stabil)"; bg = C_SOFT_GREEN; fg = C_GREEN; }
            else if ("wifi".equals(type)) { label = "Wi-Fi (bisa putus)"; bg = C_SOFT_AMBER; fg = Color.parseColor("#85510F"); }
            else if ("cellular".equals(type)) { label = "Data seluler"; bg = C_SOFT_RED; fg = C_RED; }
            else if ("other".equals(type)) { label = "Jaringan lain"; bg = C_SOFT_AMBER; fg = Color.parseColor("#85510F"); }
            connChip.setText(label);
            connChip.setTextColor(fg);
            connChip.setBackground(rounded(bg, 20, 0, 0));
        }
        if (connAdvice == null) return;
        if ("wifi".equals(type)) {
            showNote(connAdvice, "Terhubung lewat Wi-Fi. Saat ONU reboot, SSID ONU hilang dan proses bisa gagal jika HP tidak tersambung kembali. Untuk Patch/Restart/Rollback/Set SSID sebaiknya pakai kabel LAN (USB-C Ethernet) ke port ONU.", 1);
        } else if ("cellular".equals(type)) {
            showNote(connAdvice, "Terhubung lewat data seluler. Sambungkan ke LAN atau Wi-Fi ONU agar 192.168.1.1 bisa dijangkau.", 2);
        } else if ("other".equals(type)) {
            showNote(connAdvice, "Koneksi ke ONU lewat jaringan lain. Pastikan VPN tidak mengganggu akses ke 192.168.1.1.", 1);
        } else {
            hideNote(connAdvice);
        }
    }

    private String wifiWarning() {
        updateConnectionType();
        if ("wifi".equals(connType)) {
            return "\n\nPERINGATAN: HP terhubung lewat Wi-Fi. Saat ONU reboot, Wi-Fi ONU hilang; tetap di dekat ONU dan sambungkan kembali ke SSID ONU bila terputus, atau pakai LAN/USB-C Ethernet untuk hasil paling stabil.";
        }
        if ("cellular".equals(connType)) return "\n\nPERINGATAN: HP tidak terhubung ke jaringan ONU (data seluler).";
        return "";
    }

    private EditText makeInput(String value, boolean password) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setTextSize(15);
        e.setTextColor(C_INK);
        e.setSingleLine(true);
        e.setBackground(rounded(Color.WHITE, 9, C_LINE, 1));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        else e.setInputType(InputType.TYPE_CLASS_TEXT);
        return e;
    }

    private TextView addInfoRow(LinearLayout parent, String label) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(4), 0, dp(4));
        TextView l = text(label, 12, C_MUTED, true);
        l.setLayoutParams(new LinearLayout.LayoutParams(dp(120), LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView v = text("—", 13, C_INK, true);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(l);
        row.addView(v);
        parent.addView(row);
        return v;
    }

    private void showNote(TextView tv, String msg, int kind) {
        int bg = C_SOFT_GREEN, fg = C_GREEN, stroke = Color.parseColor("#C9E0DA");
        if (kind == 1) { bg = C_SOFT_AMBER; fg = Color.parseColor("#85510F"); stroke = Color.parseColor("#EFD3A7"); }
        if (kind == 2) { bg = C_SOFT_RED; fg = Color.parseColor("#8B2A2A"); stroke = Color.parseColor("#EFC3C3"); }
        tv.setBackground(rounded(bg, 9, stroke, 1));
        tv.setTextColor(fg);
        tv.setText(msg);
        tv.setVisibility(View.VISIBLE);
    }

    private void hideNote(TextView tv) { tv.setVisibility(View.GONE); }

    private void setChip(TextView tv, String msg, int kind) {
        int bg = C_SOFT_NEUTRAL, fg = Color.parseColor("#4B5B64");
        if (kind == 1) { bg = C_SOFT_GREEN; fg = C_GREEN; }
        if (kind == 2) { bg = C_SOFT_RED; fg = C_RED; }
        if (kind == 3) { bg = C_SOFT_AMBER; fg = C_AMBER; }
        tv.setText(msg);
        tv.setTextColor(fg);
        tv.setBackground(rounded(bg, 20, 0, 0));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setContentView(buildUi());

        try {
            profile = FiberFixEngine.loadDefaultProfile(getAssets());
            passInput.setText(profile.defaultAdminPassword);
            String ver = "?";
            try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
            appendLog("FiberFix Teknisi v" + ver + " siap. Profil tersedia: " + profile.displayName);
            appendLog("Hubungkan HP ke Wi-Fi/LAN ONU, pastikan password admin benar, lalu klik Cek Modem.");
        } catch (Exception e) {
            appendLog("ERROR memuat profil: " + e.getMessage());
        }
        updateButtons();
        updateConnectionType();
        renderUpdateButton();
        executor.execute(() -> {
            final Updater.UpdateInfo info = Updater.checkForUpdate(getApplicationContext());
            runOnUiThread(() -> {
                updateInfo = info;
                if (info.ok && info.hasUpdate) {
                    appendLog("Update tersedia: v" + info.latestVersion + " (terpasang v" + info.currentVersion + "). Klik tombol Update di kanan atas.");
                }
                renderUpdateButton();
            });
        });
    }

    private void renderUpdateButton() {
        if (btnUpdate == null) return;
        btnUpdate.setEnabled(!updating);
        if (updating) {
            btnUpdate.setText("Mengupdate…");
            btnUpdate.setTextColor(Color.parseColor("#CBD7DD"));
            btnUpdate.setBackground(rounded(Color.parseColor("#223F52"), 10, Color.parseColor("#587182"), 1));
        } else if (updateInfo != null && updateInfo.hasUpdate) {
            btnUpdate.setText("Update v" + updateInfo.latestVersion);
            btnUpdate.setTextColor(Color.parseColor("#1A1A1A"));
            btnUpdate.setBackground(rounded(C_AMBER, 10, C_AMBER, 0));
        } else {
            btnUpdate.setText("Cek Update");
            btnUpdate.setTextColor(C_NAVY);
            btnUpdate.setBackground(rounded(Color.parseColor("#F5F2E8"), 10, Color.parseColor("#F5F2E8"), 0));
        }
        btnUpdate.setAlpha(updating ? 0.6f : 1f);
    }

    private void onUpdateButton() {
        if (updating) return;
        if (updateInfo != null && updateInfo.hasUpdate) {
            confirmThenRun("Update ke v" + updateInfo.latestVersion + "?",
                    "APK akan diunduh, dicek SHA-256, lalu installer Android terbuka. Setujui install untuk memperbarui aplikasi.",
                    "Update Sekarang", this::startUpdate);
            return;
        }
        checkUpdate(true);
    }

    private void checkUpdate(boolean manual) {
        if (updating) return;
        btnUpdate.setEnabled(false);
        btnUpdate.setText("Cek Update…");
        appendLog("Cek update aplikasi...");
        executor.execute(() -> {
            final Updater.UpdateInfo info = Updater.checkForUpdate(getApplicationContext());
            runOnUiThread(() -> {
                updateInfo = info;
                if (!info.ok) {
                    if (manual) {
                        appendLog("Cek update gagal: " + (info.error == null ? "tidak diketahui" : info.error));
                        showNote(checkMsg, "Cek update gagal: " + (info.error == null ? "tidak diketahui" : info.error), 2);
                    }
                } else if (info.hasUpdate) {
                    appendLog("Update tersedia: v" + info.latestVersion + " (terpasang v" + info.currentVersion + ").");
                    if (manual) showNote(checkMsg, "Update v" + info.latestVersion + " tersedia. Klik tombol Update di kanan atas.", 0);
                } else {
                    appendLog("Aplikasi sudah versi terbaru (v" + info.currentVersion + ").");
                    if (manual) showNote(checkMsg, "Aplikasi sudah versi terbaru (v" + info.currentVersion + ").", 0);
                }
                renderUpdateButton();
            });
        });
    }

    private void startUpdate() {
        if (updating || updateInfo == null || !updateInfo.hasUpdate) return;
        updating = true;
        lastUpdateLog = 0;
        renderUpdateButton();
        appendLog("=== Mulai update ke v" + updateInfo.latestVersion + " ===");
        final Updater.UpdateInfo info = updateInfo;
        executor.execute(() -> {
            try {
                File apk = Updater.downloadVerified(getApplicationContext(), info, (phase, percent, received, total) -> {
                    if ("verify".equals(phase)) {
                        runOnUiThread(() -> appendLog("Memverifikasi checksum SHA-256 APK..."));
                    } else if ("download".equals(phase)) {
                        long now = System.currentTimeMillis();
                        if (now - lastUpdateLog > 1500 || percent == 100) {
                            lastUpdateLog = now;
                            runOnUiThread(() -> appendLog("Mengunduh APK update… " + percent + "%"));
                        }
                    }
                });
                runOnUiThread(() -> {
                    updating = false;
                    renderUpdateButton();
                    appendLog("Update siap dipasang: " + apk.getName());
                    showNote(checkMsg, "Update siap. Installer Android akan terbuka; setujui install untuk memperbarui.", 0);
                    installApk(apk.getAbsolutePath());
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    updating = false;
                    renderUpdateButton();
                    appendLog("Update gagal: " + e.getMessage());
                    showNote(checkMsg, "Update gagal: " + e.getMessage(), 2);
                });
            }
        });
    }

    private void installApk(String apkPath) {
        File f = new File(apkPath);
        if (!f.isFile()) {
            showNote(checkMsg, "File APK update tidak ditemukan.", 2);
            return;
        }
        if (!getPackageManager().canRequestPackageInstalls()) {
            pendingApkPath = apkPath;
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
                startActivity(i);
                showNote(checkMsg, "Izinkan install dari sumber tidak dikenal untuk FiberFix Teknisi, lalu kembali ke aplikasi.", 1);
            } catch (Exception e) {
                showNote(checkMsg, "Buka Settings → Izinkan install dari sumber tidak dikenal untuk FiberFix Teknisi.", 1);
            }
            return;
        }
        try {
            Uri uri = Uri.parse("content://" + Updater.AUTHORITY + "/" + Uri.encode(f.getName()));
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            i.setClipData(ClipData.newRawUri("APK", uri));
            startActivity(i);
        } catch (Exception e) {
            showNote(checkMsg, "Gagal membuka installer: " + e.getMessage(), 2);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateConnectionType();
        if (pendingApkPath != null && getPackageManager().canRequestPackageInstalls()) {
            String p = pendingApkPath;
            pendingApkPath = null;
            installApk(p);
        }
    }

    private View buildUi() {
        ScrollView outer = new ScrollView(this);
        outer.setBackgroundColor(C_BG);
        outer.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(C_NAVY);
        header.setPadding(dp(18), dp(16), dp(18), dp(14));
        LinearLayout headerTop = new LinearLayout(this);
        headerTop.setOrientation(LinearLayout.HORIZONTAL);
        headerTop.setGravity(Gravity.CENTER_VERTICAL);
        TextView logo = text("FF", 18, Color.parseColor("#1A1A1A"), true);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(rounded(C_AMBER, 12, 0, 0));
        logo.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
        headerTop.addView(logo);
        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        tlp.leftMargin = dp(12);
        titleBox.setLayoutParams(tlp);
        TextView appTitle = text("FiberFix Teknisi", 21, Color.parseColor("#F5F2E8"), true);
        appTitle.setSingleLine(true);
        titleBox.addView(appTitle);
        TextView appSub = text("WAN, akses remote, dan patch ONU", 11, Color.parseColor("#CBD7DD"), false);
        appSub.setSingleLine(true);
        titleBox.addView(appSub);
        headerTop.addView(titleBox);
        header.addView(headerTop);
        btnUpdate = makeButton("Cek Update", Color.parseColor("#223F52"), Color.parseColor("#F5F2E8"), Color.parseColor("#587182"));
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        ulp.topMargin = dp(12);
        btnUpdate.setLayoutParams(ulp);
        btnUpdate.setMinimumHeight(dp(40));
        btnUpdate.setTextSize(12);
        btnUpdate.setPadding(dp(12), 0, dp(12), 0);
        btnUpdate.setOnClickListener(v -> onUpdateButton());
        header.addView(btnUpdate);
        root.addView(header);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(14), dp(14), dp(20));
        root.addView(content);

        // Connection card
        LinearLayout conn = card();
        LinearLayout connHead = new LinearLayout(this);
        connHead.setOrientation(LinearLayout.HORIZONTAL);
        connHead.setGravity(Gravity.CENTER_VERTICAL);
        connHead.addView(cardTitle("1. Cek Modem"));
        connHead.addView(new View(this) {{ setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1)); }});
        connChip = text("Koneksi: —", 11, Color.parseColor("#4B5B64"), true);
        connChip.setPadding(dp(10), dp(5), dp(10), dp(5));
        connChip.setBackground(rounded(C_SOFT_NEUTRAL, 20, 0, 0));
        connHead.addView(connChip);
        conn.addView(connHead);
        TextView connSub = text("Sambungkan HP ke Wi-Fi / LAN ONU sebelum memulai. LAN lebih stabil untuk proses patch.", 12, C_MUTED, false);
        connSub.setPadding(0, dp(2), 0, dp(10));
        conn.addView(connSub);

        conn.addView(text("IP ONU", 12, Color.parseColor("#3F5059"), true));
        hostInput = makeInput("192.168.1.1", false);
        conn.addView(hostInput);

        TextView pl = text("Password Admin", 12, Color.parseColor("#3F5059"), true);
        pl.setPadding(0, dp(8), 0, 0);
        conn.addView(pl);
        LinearLayout passRow = new LinearLayout(this);
        passRow.setOrientation(LinearLayout.HORIZONTAL);
        passInput = makeInput("", true);
        passInput.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        passInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        passInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) { runCheck(); return true; }
            return false;
        });
        btnDefault = makeSmallButton("Default");
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(78), dp(44));
        dlp.leftMargin = dp(6);
        btnDefault.setLayoutParams(dlp);
        btnDefault.setOnClickListener(v -> {
            if (profile != null) {
                passInput.setText(profile.defaultAdminPassword);
                showNote(checkMsg, "Password default " + profile.displayName + " diisi.", 0);
            }
        });
        passRow.addView(passInput);
        passRow.addView(btnDefault);
        conn.addView(passRow);

        btnCheck = makeButton("Cek Modem", C_TEAL, Color.WHITE, Color.parseColor("#0B5448"));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        clp.topMargin = dp(10);
        btnCheck.setLayoutParams(clp);
        btnCheck.setOnClickListener(v -> runCheck());
        conn.addView(btnCheck);

        connAdvice = text("", 12, Color.parseColor("#85510F"), false);
        connAdvice.setPadding(dp(12), dp(10), dp(12), dp(10));
        connAdvice.setVisibility(View.GONE);
        LinearLayout.LayoutParams calp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        calp.topMargin = dp(8);
        connAdvice.setLayoutParams(calp);
        conn.addView(connAdvice);

        checkMsg = text("", 12, C_GREEN, false);
        checkMsg.setPadding(dp(12), dp(10), dp(12), dp(10));
        checkMsg.setVisibility(View.GONE);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(10);
        checkMsg.setLayoutParams(nlp);
        conn.addView(checkMsg);
        content.addView(conn);

        // Device card
        LinearLayout dev = card();
        LinearLayout devHead = new LinearLayout(this);
        devHead.setOrientation(LinearLayout.HORIZONTAL);
        devHead.setGravity(Gravity.CENTER_VERTICAL);
        devHead.addView(cardTitle("Informasi Perangkat"));
        compatChip = text("Belum dicek", 12, Color.parseColor("#4B5B64"), true);
        compatChip.setPadding(dp(10), dp(5), dp(10), dp(5));
        compatChip.setBackground(rounded(C_SOFT_NEUTRAL, 20, 0, 0));
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        compatChip.setLayoutParams(chipLp);
        devHead.addView(new View(this) {{ setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1)); }});
        devHead.addView(compatChip);
        dev.addView(devHead);
        TextView devSub = text("Terbaca otomatis setelah Cek Modem.", 12, C_MUTED, false);
        devSub.setPadding(0, dp(2), 0, dp(8));
        dev.addView(devSub);
        infoModel = addInfoRow(dev, "Model");
        infoSoftware = addInfoRow(dev, "Software");
        infoHardware = addInfoRow(dev, "Hardware");
        infoSerial = addInfoRow(dev, "Serial / ONT ID");
        infoPon = addInfoRow(dev, "PON Type");
        infoState = addInfoRow(dev, "Status ONU");
        compatNote = text("", 12, C_GREEN, false);
        compatNote.setPadding(dp(12), dp(10), dp(12), dp(10));
        compatNote.setVisibility(View.GONE);
        LinearLayout.LayoutParams cnlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cnlp.topMargin = dp(8);
        compatNote.setLayoutParams(cnlp);
        dev.addView(compatNote);
        content.addView(dev);

        // 2. Cek WAN
        LinearLayout wan = card();
        wan.addView(cardTitle("2. Cek WAN"));
        TextView wanSub = text("Klik WAN untuk detail IP, netmask, gateway, DNS, dan tes internet. Tambah/Edit memakai dialog; tombol Hapus ada di tiap WAN.", 12, C_MUTED, false);
        wanSub.setPadding(0, dp(2), 0, dp(8));
        wan.addView(wanSub);
        serviceText = text("Belum dibaca. Tekan Cek WAN setelah Cek Modem.", 12, C_INK, false);
        serviceText.setPadding(dp(10), dp(8), dp(10), dp(8));
        serviceText.setBackground(rounded(Color.parseColor("#F8F5EC"), 10, C_LINE, 1));
        wan.addView(serviceText);
        wanListContainer = new LinearLayout(this);
        wanListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlclp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wlclp.topMargin = dp(8);
        wanListContainer.setLayoutParams(wlclp);
        wan.addView(wanListContainer);
        btnInspect = makeButton("Cek WAN", C_TEAL, Color.WHITE, Color.parseColor("#0B5448"));
        btnAddWan = makeButton("Tambah WAN", C_SURFACE, C_INK, C_LINE);
        btnInspect.setOnClickListener(v -> runProvision("Cek WAN", () -> Provision.inspect(host(), passInput.getText().toString(), profile, makeLogger())));
        btnAddWan.setOnClickListener(v -> openWanDialog(null));
        wan.addView(btnInspect);
        wan.addView(btnAddWan);
        wanDetailTitle = text("Detail WAN", 14, C_INK, true);
        wanDetailTitle.setPadding(0, dp(10), 0, dp(4));
        wanDetailTitle.setVisibility(View.GONE);
        wan.addView(wanDetailTitle);
        wanDetailText = text("", 12, C_INK, false);
        wanDetailText.setPadding(dp(10), dp(10), dp(10), dp(10));
        wanDetailText.setBackground(rounded(Color.parseColor("#F8F5EC"), 10, C_LINE, 1));
        wanDetailText.setVisibility(View.GONE);
        wan.addView(wanDetailText);
        btnTestWan = makeButton("Tes Internet (ping 8.8.8.8)", C_TEAL, Color.WHITE, Color.parseColor("#0B5448"));
        btnTestWan.setVisibility(View.GONE);
        btnTestWan.setOnClickListener(v -> runTestWan());
        wan.addView(btnTestWan);
        wanTestResult = text("", 12, Color.parseColor("#CFE2DB"), false);
        wanTestResult.setTypeface(Typeface.MONOSPACE);
        wanTestResult.setPadding(dp(10), dp(10), dp(10), dp(10));
        wanTestResult.setBackground(rounded(Color.parseColor("#101C25"), 10, 0, 0));
        wanTestResult.setVisibility(View.GONE);
        wan.addView(wanTestResult);
        content.addView(wan);

        // 3. Akses Remote
        LinearLayout remote = card();
        remote.addView(cardTitle("3. Akses Remote"));
        TextView remoteSub = text("Arahkan default route ke WAN yang PPPoE-nya sudah naik, lalu aktifkan HTTPS dan remote control.", 12, C_MUTED, false);
        remoteSub.setPadding(0, dp(2), 0, dp(8));
        remote.addView(remoteSub);
        remoteText = text("Belum dibaca. Klik Cek WAN dulu.", 12, C_INK, false);
        remoteText.setPadding(dp(10), dp(8), dp(10), dp(8));
        remoteText.setBackground(rounded(Color.parseColor("#F8F5EC"), 10, C_LINE, 1));
        remote.addView(remoteText);
        btnRemote = makeButton("Siapkan Remote", C_TEAL, Color.WHITE, Color.parseColor("#0B5448"));
        btnRemote.setOnClickListener(v -> confirmThenRun("Siapkan akses remote?", "Default route diarahkan ke WAN yang sedang dapat IP, lalu HTTPS dan remote control diaktifkan. ONU tidak di-reboot.", "Siapkan", () -> runProvision("Siapkan Remote", () -> Provision.remote(host(), passInput.getText().toString(), profile, makeLogger()))));
        remote.addView(btnRemote);
        TextView remoteHint = text("Tombol ini ditahan jika belum ada WAN INTERNET yang PPPoE-nya mendapat IP.", 11, C_MUTED, false);
        remote.addView(remoteHint);
        content.addView(remote);

        // 4. Patch ONU
        LinearLayout act = card();
        act.addView(cardTitle("4. Patch ONU"));
        TextView actSub = text("Pasang hook setelah akses remote siap, lalu verifikasi rule atau rollback bila perlu.", 12, C_MUTED, false);
        actSub.setPadding(0, dp(2), 0, dp(10));
        act.addView(actSub);

        btnInstall = makeButton("Pasang Patch", C_TEAL, Color.WHITE, Color.parseColor("#0B5448"));
        btnVerify = makeButton("Verifikasi Rule", C_SURFACE, C_INK, C_LINE);
        btnRestart = makeButton("Restart ONU", C_SURFACE, C_INK, C_LINE);
        btnRollback = makeButton("Rollback", C_SURFACE, C_RED, Color.parseColor("#D8B5B5"));
        btnField = makeButton("Siapkan Remote & Pasang Patch", C_SURFACE, C_INK, C_LINE);
        btnField.setOnClickListener(v -> confirmThenRun("Siapkan lalu pasang patch?", "Pastikan WAN PPPoE sudah ada dan dapat IP. Route, HTTPS, dan remote control diaktifkan. Lalu patch, dan SSID terakhir. ONU reboot saat patch." + wifiWarning(), "Lanjutkan", this::runField));
        btnInstall.setOnClickListener(v -> {
            if (!remoteReady) {
                showNote(checkMsg, "Patch ditahan. Jalankan Cek Layanan dan Siapkan Remote dulu. PPPoE harus dapat IP, route, HTTPS, dan remote control harus aktif.", 2);
                statusText.setText("Patch ditahan: akses remote belum siap.");
                return;
            }
            confirmThenRun(
                "Pasang Patch FiberFix?",
                "Akses remote sudah siap. ONU akan REBOOT otomatis (±1–2 menit), lalu hook dipasang supaya pengaturan remote tidak hilang." + wifiWarning(),
                "Pasang Patch",
                () -> runOperation("install", "Memasang patch…"));
        });
        btnVerify.setOnClickListener(v -> confirmThenRun(
                "Verifikasi Rule?",
                "Verifikasi memasang ulang hook final lewat bootstrap sementara dan ONU akan REBOOT otomatis (±1–2 menit)." + wifiWarning(),
                "Verifikasi",
                () -> runOperation("verify", "Memverifikasi rule…")));
        btnRestart.setOnClickListener(v -> confirmThenRun(
                "Restart ONU?",
                "ONU akan di-reboot lewat web admin. Koneksi internet & Wi-Fi terputus sementara (±1–2 menit)." + wifiWarning(),
                "Restart",
                () -> runOperation("reboot", "Mengirim perintah restart…")));
        btnRollback.setOnClickListener(v -> confirmThenRun(
                "Rollback ke hook bawaan?",
                "Hook /fhconf/ppp/ip-up dikembalikan ke bawaan pabrik dan ONU akan REBOOT otomatis (±1–2 menit). Rule firewall akan hilang setelah reboot." + wifiWarning(),
                "Rollback",
                () -> runOperation("rollback", "Melakukan rollback…")));
        act.addView(btnInstall);
        act.addView(btnVerify);
        act.addView(btnRestart);
        act.addView(btnRollback);
        act.addView(btnField);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(0, dp(4), 0, 0);
        View dot = new View(this);
        dot.setBackground(rounded(Color.parseColor("#9BA7AD"), 10, 0, 0));
        dot.setLayoutParams(new LinearLayout.LayoutParams(dp(8), dp(8)));
        statusText = text("Siap.", 12, Color.parseColor("#43545D"), false);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stlp.leftMargin = dp(8);
        statusText.setLayoutParams(stlp);
        statusRow.addView(dot);
        statusRow.addView(statusText);
        act.addView(statusRow);
        content.addView(act);

        // 5. Set SSID
        LinearLayout wifiCard = card();
        wifiCard.addView(cardTitle("5. Set SSID"));
        TextView wifiSub = text("Opsional. Ubah SSID 2.4 GHz utama setelah patch terpasang.", 12, C_MUTED, false);
        wifiSub.setPadding(0, dp(2), 0, dp(8));
        wifiCard.addView(wifiSub);
        ssidText = text("Belum dibaca.", 12, C_INK, false);
        ssidText.setPadding(dp(10), dp(8), dp(10), dp(8));
        ssidText.setBackground(rounded(Color.parseColor("#F8F5EC"), 10, C_LINE, 1));
        wifiCard.addView(ssidText);
        LinearLayout ssidSelectRow = new LinearLayout(this);
        ssidSelectRow.setOrientation(LinearLayout.HORIZONTAL);
        ssidSelectRow.setGravity(Gravity.CENTER_VERTICAL);
        ssidSelectRow.setBackground(rounded(Color.WHITE, 9, C_LINE, 1));
        ssidSelectRow.setMinimumHeight(dp(48));
        ssidSelectRow.setPadding(dp(6), dp(2), dp(12), dp(2));
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        srlp.topMargin = dp(8);
        ssidSelectRow.setLayoutParams(srlp);
        ssidSpinner = new Spinner(this);
        ssidSpinner.setBackground(null);
        ssidSpinner.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams sslp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        ssidSpinner.setLayoutParams(sslp);
        ssidSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) { applySsidSelection(position); }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        TextView ssidArrow = text("▾", 17, C_MUTED, true);
        ssidArrow.setGravity(Gravity.CENTER);
        ssidArrow.setPadding(dp(10), 0, dp(4), 0);
        ssidArrow.setOnClickListener(v -> ssidSpinner.performClick());
        ssidSelectRow.addView(ssidSpinner);
        ssidSelectRow.addView(ssidArrow);
        wifiCard.addView(ssidSelectRow);
        ssidInput = labeled(wifiCard, "Nama SSID", false);
        ssidPass = labeled(wifiCard, "Password Wi-Fi (wajib diisi ulang)", true);
        btnSsid = makeButton("Set SSID", C_SURFACE, C_INK, C_LINE);
        btnSsid.setOnClickListener(v -> confirmThenRun("Ubah SSID " + selectedSsid + "?", "SSID " + selectedSsid + " menjadi \"" + ssidInput.getText() + "\". Password Wi-Fi wajib diisi ulang. Wi-Fi bisa putus sebentar." + wifiWarning() + "\nSetelah SSID diganti, sambungkan ke SSID baru dengan password baru untuk melanjutkan.", "Set SSID", () -> runProvision("Set SSID", () -> Provision.ssid(host(), passInput.getText().toString(), profile, selectedSsid, ssidInput.getText().toString(), ssidPass.getText().toString(), makeLogger()))));
        wifiCard.addView(btnSsid);
        TextView wifiHint = text("Daftar SSID mengikuti dukungan ONU. Password Wi-Fi wajib 8–63 karakter.", 11, C_MUTED, false);
        wifiCard.addView(wifiHint);
        content.addView(wifiCard);

        // Verify card
        verifyCard = card();
        verifyCard.setVisibility(View.GONE);
        LinearLayout verHead = new LinearLayout(this);
        verHead.setOrientation(LinearLayout.HORIZONTAL);
        verHead.setGravity(Gravity.CENTER_VERTICAL);
        verHead.addView(cardTitle("Hasil Verifikasi"));
        verifyChip = text("—", 12, Color.parseColor("#4B5B64"), true);
        verifyChip.setPadding(dp(10), dp(5), dp(10), dp(5));
        verifyChip.setBackground(rounded(C_SOFT_NEUTRAL, 20, 0, 0));
        verHead.addView(new View(this) {{ setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1)); }});
        verHead.addView(verifyChip);
        verifyCard.addView(verHead);
        TextView verSub = text("Pemeriksaan rule firewall dan hook di dalam ONU.", 12, C_MUTED, false);
        verSub.setPadding(0, dp(2), 0, dp(8));
        verifyCard.addView(verSub);
        verifyList = new LinearLayout(this);
        verifyList.setOrientation(LinearLayout.VERTICAL);
        verifyCard.addView(verifyList);
        warningBox = text("", 12, Color.parseColor("#85510F"), false);
        warningBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        warningBox.setVisibility(View.GONE);
        verifyCard.addView(warningBox);
        content.addView(verifyCard);

        // Log card
        LinearLayout logCard = card();
        LinearLayout logHead = new LinearLayout(this);
        logHead.setOrientation(LinearLayout.HORIZONTAL);
        logHead.setGravity(Gravity.CENTER_VERTICAL);
        logHead.addView(cardTitle("Log Proses"));
        logHead.addView(new View(this) {{ setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1)); }});
        Button btnCopy = makeSmallButton("Copy");
        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("FiberFix Log", logView.getText().toString()));
            Toast.makeText(this, "Log disalin ke clipboard", Toast.LENGTH_SHORT).show();
        });
        Button btnClear = makeSmallButton("Clear");
        btnClear.setOnClickListener(v -> logView.setText(""));
        logHead.addView(btnCopy);
        View spacer = new View(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(6), 1);
        spacer.setLayoutParams(slp);
        logHead.addView(spacer);
        logHead.addView(btnClear);
        logCard.addView(logHead);

        logScroll = new ScrollView(this);
        LinearLayout.LayoutParams lslp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(190));
        lslp.topMargin = dp(8);
        logScroll.setLayoutParams(lslp);
        logScroll.setBackground(rounded(Color.parseColor("#101C25"), 10, 0, 0));
        logScroll.setPadding(dp(12), dp(10), dp(12), dp(10));
        logView = new TextView(this);
        logView.setTextSize(11);
        logView.setTextColor(Color.parseColor("#CFE2DB"));
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logScroll.addView(logView);
        logCard.addView(logScroll);
        content.addView(logCard);

        outer.addView(root);
        return outer;
    }

    private void confirmThenRun(String title, String body, String okLabel, Runnable action) {
        if (busy) return;
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(body)
                .setNegativeButton("Batal", null)
                .setPositiveButton(okLabel, (d, w) -> action.run())
                .show();
    }

    private FiberFixEngine.Logger makeLogger() {
        return new FiberFixEngine.Logger() {
            @Override public void log(String msg) { runOnUiThread(() -> appendLog(msg)); }
            @Override public void progress(String step, String status, String detail) {
                runOnUiThread(() -> {
                    if ("running".equals(status)) statusText.setText((detail == null || detail.isEmpty() ? step : detail) + "…");
                    else if ("ok".equals(status)) statusText.setText(detail == null || detail.isEmpty() ? "OK" : detail);
                    else if ("fail".equals(status)) statusText.setText(detail == null || detail.isEmpty() ? "Gagal" : detail);
                });
            }
        };
    }

    private String host() {
        String h = hostInput.getText().toString().trim();
        return h.isEmpty() ? "192.168.1.1" : h;
    }

    private void setBusy(boolean b, String label) {
        busy = b;
        hostInput.setEnabled(!b);
        passInput.setEnabled(!b);
        btnDefault.setEnabled(!b);
        btnCheck.setEnabled(!b);
        if (b) statusText.setText(label == null ? "Sedang bekerja…" : label);
        updateButtons();
    }

    private void updateButtons() {
        boolean op = checkOk && !busy;
        btnInstall.setEnabled(op);
        btnVerify.setEnabled(op);
        btnRestart.setEnabled(op);
        btnRollback.setEnabled(op);
        if (btnInspect != null) {
            btnInspect.setEnabled(op);
            btnAddWan.setEnabled(op);
            if (btnTestWan != null) btnTestWan.setEnabled(op && selectedWan != null);
            btnRemote.setEnabled(op);
            btnSsid.setEnabled(op);
            btnField.setEnabled(op);
        }
        float alpha = op ? 1f : 0.45f;
        btnInstall.setAlpha(alpha);
        btnVerify.setAlpha(alpha);
        btnRestart.setAlpha(alpha);
        btnRollback.setAlpha(alpha);
        if (btnInspect != null) {
            btnInspect.setAlpha(alpha);
            btnAddWan.setAlpha(alpha);
            if (btnTestWan != null) btnTestWan.setAlpha(alpha);
            btnRemote.setAlpha(alpha);
            btnSsid.setAlpha(alpha);
            btnField.setAlpha(alpha);
        }
    }

    private String time() {
        return new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date());
    }

    private void appendLog(String msg) {
        if (logView == null) return;
        logView.append("[" + time() + "] " + msg + "\n");
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void runCheck() {
        if (busy) return;
        String pw = passInput.getText().toString();
        if (pw.isEmpty()) {
            showNote(checkMsg, "Isi password admin ONU terlebih dahulu.", 2);
            return;
        }
        hideNote(checkMsg);
        checkOk = false;
        device = null;
        verifyCard.setVisibility(View.GONE);
        updateButtons();
        setBusy(true, "Menghubungi ONU…");
        appendLog("=== Mulai Cek Modem " + host() + " ===");
        final String host = host();
        executor.execute(() -> {
            FiberFixEngine.OperationResult res = FiberFixEngine.checkModem(getAssets(), host, pw, makeLogger());
            runOnUiThread(() -> {
                if (res.ok && res.device != null) {
                    device = res.device;
                    infoModel.setText(emptyDash(device.model));
                    infoSoftware.setText(emptyDash(device.software));
                    infoHardware.setText(emptyDash(device.hardware));
                    infoSerial.setText(emptyDash(device.serial));
                    infoPon.setText(emptyDash(device.ponType));
                    infoState.setText(emptyDash(device.onuState));
                    if (res.profileId != null) {
                        checkOk = true;
                        setChip(compatChip, "Didukung", 1);
                        showNote(compatNote, "Profil cocok: " + res.profileName + ". Patch siap dipasang.", 0);
                        showNote(checkMsg, "Terhubung. " + emptyDash(device.model) + " terdeteksi dengan profil " + res.profileName + ".", 0);
                        statusText.setText("Modem siap. Lanjut ke Cek WAN.");
                    } else {
                        checkOk = false;
                        setChip(compatChip, "Belum didukung", 2);
                        showNote(compatNote, "Build ini belum ada di daftar profil FiberFix. Jangan pasang patch; catat model/software lalu tambahkan profil setelah diuji.", 2);
                        showNote(checkMsg, "Terhubung, tetapi build ONU belum dikenali profil FiberFix. Patch tidak diizinkan.", 2);
                        statusText.setText("Build belum didukung.");
                    }
                } else {
                    checkOk = false;
                    setChip(compatChip, "Gagal", 2);
                    showNote(checkMsg, res.error == null ? "Gagal mengecek modem." : res.error, 2);
                    statusText.setText("Cek modem gagal.");
                }
                setBusy(false, null);
            });
        });
    }

    private String emptyDash(String s) {
        return s == null || s.trim().isEmpty() ? "—" : s;
    }

    private void runOperation(String kind, String busyLabel) {
        if (busy || !checkOk) return;
        final String host = host();
        final String pw = passInput.getText().toString();
        if ("install".equals(kind) || "verify".equals(kind) || "rollback".equals(kind)) {
            verifyCard.setVisibility(View.GONE);
        }
        setBusy(true, busyLabel);
        appendLog("=== Mulai " + ("install".equals(kind) ? "Pasang Patch" : "verify".equals(kind) ? "Verifikasi Rule" : "reboot".equals(kind) ? "Restart ONU" : "Rollback") + " ===");
        executor.execute(() -> {
            FiberFixEngine.OperationResult res;
            if ("install".equals(kind)) res = FiberFixEngine.installPatch(getAssets(), host, pw, makeLogger());
            else if ("verify".equals(kind)) res = FiberFixEngine.verifyPatch(getAssets(), host, pw, makeLogger());
            else if ("reboot".equals(kind)) res = FiberFixEngine.rebootOnu(getAssets(), host, pw, makeLogger());
            else res = FiberFixEngine.rollbackPatch(getAssets(), host, pw, makeLogger());
            runOnUiThread(() -> {
                if (res.checks != null && !res.checks.isEmpty()) renderVerify(res.checks, res.warnings);
                if (res.warnings != null && !res.warnings.isEmpty()) {
                    showNote(warningBox, joinLines(res.warnings), 1);
                    if (res.checks == null || res.checks.isEmpty()) verifyCard.setVisibility(View.VISIBLE);
                } else if (warningBox != null) {
                    hideNote(warningBox);
                }
                if (res.ok) {
                    String okMsg;
                    if ("install".equals(kind)) okMsg = "Patch terpasang dan semua rule terverifikasi.";
                    else if ("verify".equals(kind)) okMsg = "Semua rule firewall dan hook terverifikasi.";
                    else if ("reboot".equals(kind)) okMsg = "Restart selesai. Web ONU sudah tersedia kembali.";
                    else okMsg = "Hook bawaan sudah dikembalikan. Reboot dilakukan otomatis.";
                    statusText.setText(okMsg);
                    showNote(checkMsg, okMsg, 0);
                    appendLog("=== Selesai: SUKSES ===");
                } else {
                    String err = res.error == null ? "Operasi gagal. Periksa log." : res.error;
                    statusText.setText("Operasi gagal.");
                    showNote(checkMsg, err, 2);
                    appendLog("=== Selesai: GAGAL ===");
                }
                setBusy(false, null);
            });
        });
    }

    private String joinLines(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(s);
        }
        return sb.toString();
    }

    private void renderVerify(List<FiberFixEngine.CheckItem> checks, List<String> warnings) {
        verifyCard.setVisibility(View.VISIBLE);
        verifyList.removeAllViews();
        boolean all = true;
        for (FiberFixEngine.CheckItem c : checks) if (!c.ok) all = false;
        setChip(verifyChip, all ? "Semua OK" : "Perlu perhatian", all ? 1 : 2);
        for (FiberFixEngine.CheckItem c : checks) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            row.setBackground(rounded(c.ok ? Color.parseColor("#F2FAF4") : Color.parseColor("#FDF3F2"), 10,
                    c.ok ? Color.parseColor("#BFDCC9") : Color.parseColor("#E6BEBE"), 1));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            row.setLayoutParams(rlp);
            TextView mark = text(c.ok ? "✓" : "!", 13, Color.WHITE, true);
            mark.setGravity(Gravity.CENTER);
            mark.setBackground(rounded(c.ok ? C_GREEN : C_RED, 20, 0, 0));
            mark.setLayoutParams(new LinearLayout.LayoutParams(dp(22), dp(22)));
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            blp.leftMargin = dp(10);
            box.setLayoutParams(blp);
            box.addView(text(c.label, 13, C_INK, true));
            box.addView(text(c.detail, 12, C_MUTED, false));
            row.addView(mark);
            row.addView(box);
            verifyList.addView(row);
        }
        if (warnings != null && !warnings.isEmpty()) showNote(warningBox, joinLines(warnings), 1);
        else hideNote(warningBox);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
