package id.fiberfix.teknisi;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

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
    private Button btnDefault, btnCheck, btnInstall, btnVerify, btnRestart, btnRollback;
    private TextView infoModel, infoSoftware, infoHardware, infoSerial, infoPon, infoState;
    private TextView compatChip, compatNote, checkMsg, statusText, verifyChip, warningBox;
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
            appendLog("FiberFix Teknisi v0.1.0 siap. Profil tersedia: " + profile.displayName);
            appendLog("Hubungkan HP ke Wi-Fi/LAN ONU, pastikan password admin benar, lalu klik Cek Modem.");
        } catch (Exception e) {
            appendLog("ERROR memuat profil: " + e.getMessage());
        }
        updateButtons();
    }

    private View buildUi() {
        ScrollView outer = new ScrollView(this);
        outer.setBackgroundColor(C_BG);
        outer.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setBackgroundColor(C_NAVY);
        header.setPadding(dp(18), dp(18), dp(18), dp(18));
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView logo = text("FF", 18, Color.parseColor("#1A1A1A"), true);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(rounded(C_AMBER, 12, 0, 0));
        logo.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
        header.addView(logo);
        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        tlp.leftMargin = dp(12);
        titleBox.setLayoutParams(tlp);
        titleBox.addView(text("FiberFix Teknisi", 21, Color.parseColor("#F5F2E8"), true));
        titleBox.addView(text("Alat teknisi pemasangan patch ONU FiberHome", 11, Color.parseColor("#CBD7DD"), false));
        header.addView(titleBox);
        root.addView(header);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(14), dp(14), dp(20));
        root.addView(content);

        // Connection card
        LinearLayout conn = card();
        conn.addView(cardTitle("Koneksi ONU"));
        TextView connSub = text("Sambungkan HP ke Wi-Fi / LAN ONU sebelum memulai.", 12, C_MUTED, false);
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

        // Actions card
        LinearLayout act = card();
        act.addView(cardTitle("Tindakan"));
        TextView actSub = text("Pasang, cek, restart, atau rollback patch firewall.", 12, C_MUTED, false);
        actSub.setPadding(0, dp(2), 0, dp(10));
        act.addView(actSub);

        btnInstall = makeButton("1. Pasang Patch", C_TEAL, Color.WHITE, Color.parseColor("#0B5448"));
        btnVerify = makeButton("2. Verifikasi Rule", C_SURFACE, C_INK, C_LINE);
        btnRestart = makeButton("Restart ONU", C_SURFACE, C_INK, C_LINE);
        btnRollback = makeButton("Rollback", C_SURFACE, C_RED, Color.parseColor("#D8B5B5"));
        btnInstall.setOnClickListener(v -> confirmThenRun(
                "Pasang Patch FiberFix?",
                "Aplikasi akan login admin, mengunggah bootstrap, dan ONU akan REBOOT otomatis (±1–2 menit). Setelah online, hook final dipasang, diverifikasi, lalu akses debug ditutup otomatis.",
                "Pasang Patch",
                () -> runOperation("install", "Memasang patch…")));
        btnVerify.setOnClickListener(v -> confirmThenRun(
                "Verifikasi Rule?",
                "Verifikasi memasang ulang hook final lewat bootstrap sementara dan ONU akan REBOOT otomatis (±1–2 menit).",
                "Verifikasi",
                () -> runOperation("verify", "Memverifikasi rule…")));
        btnRestart.setOnClickListener(v -> confirmThenRun(
                "Restart ONU?",
                "ONU akan di-reboot lewat web admin. Koneksi internet & Wi-Fi terputus sementara (±1–2 menit).",
                "Restart",
                () -> runOperation("reboot", "Mengirim perintah restart…")));
        btnRollback.setOnClickListener(v -> confirmThenRun(
                "Rollback ke hook bawaan?",
                "Hook /fhconf/ppp/ip-up dikembalikan ke bawaan pabrik dan ONU akan REBOOT otomatis (±1–2 menit). Rule firewall akan hilang setelah reboot.",
                "Rollback",
                () -> runOperation("rollback", "Melakukan rollback…")));
        act.addView(btnInstall);
        act.addView(btnVerify);
        act.addView(btnRestart);
        act.addView(btnRollback);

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
        float alpha = op ? 1f : 0.45f;
        btnInstall.setAlpha(alpha);
        btnVerify.setAlpha(alpha);
        btnRestart.setAlpha(alpha);
        btnRollback.setAlpha(alpha);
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
                        statusText.setText("Modem siap. Pilih Pasang Patch untuk mulai.");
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
