package com.alfredo.astromili;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.*;
import android.util.Range;
import android.util.Size;
import android.view.*;
import android.widget.*;
import com.alfredo.astromili.core.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    // ---------- colores ----------
    static final int BG = 0xFF070A14, PANEL = 0xE60D1222, CARD = 0xFF151B30, ACCENT = 0xFF7C5CFF, ACCENT2 = 0xFF39D0FF,
            TXT = 0xFFE8ECF5, SUB = 0xFF8C96B4, OK = 0xFF35D07F, WARN = 0xFFFFB547;

    // ---------- ajustes ----------
    static final int M_SKY = 0, M_TRAILS = 1, M_NORMAL = 2;
    int mode, durMin, delaySec, shutterIdx, isoIdx, awbIdx, srScale, burstN;
    float focusDiopt; boolean useDarks, denoise, savePng, night, hiRes;
    boolean[] steps = {true, true, true, true, true};
    SharedPreferences prefs;

    // ---------- cámara ----------
    CameraManager cm; CameraDevice dev; CameraCaptureSession session; ImageReader reader;
    CameraCharacteristics chars; String camId;
    HandlerThread camThread; Handler camH; final Handler ui = new Handler(Looper.getMainLooper());
    ExecutorService worker = Executors.newSingleThreadExecutor();
    boolean manual, manualFocus; int hwLevel, sensorOri = 90;
    long expMin = 1_000_000L, expMax = 100_000_000L, maxFrameDur = 0; int isoMin = 100, isoMax = 800; float minFocus = 0f;
    int[] awbModes = {CameraMetadata.CONTROL_AWB_MODE_AUTO};
    Size yuvSize, prevSize; Surface prevSurface;
    long[] shutterOpts; int[] isoOpts;

    // ---------- estado de captura ----------
    static final int P_NONE = 0, P_DARK = 1, P_LIGHT = 2, P_BURST = 3;
    volatile int phase = P_NONE; volatile boolean cancel;
    volatile int inFlight = 0, freeSlots = 2, captured = 0, stacked = 0, aligned = 0, darkGot = 0;
    static final int DARK_N = 6;
    long lightStart, lightDurMs;
    Stacker stacker; float[] darkSum; float[] master; List<StarAligner.Star> refStars; Transform lastT = Transform.IDENTITY;
    boolean alignOn; Bitmap beforeBmp; List<float[]> burst = new ArrayList<>();
    int W, H;

    // ---------- vistas ----------
    FrameLayout root; TextureView tex; TextView info, badge, bigTimer, statusTxt, shutterLbl, isoLbl, focusLbl;
    LinearLayout panel, astroBox, normalBox, advBox, overlay, resultBox, stageList; ProgressBar prog;
    Button startBtn, cancelBtn; SeekBar shutterSeek, isoSeek, focusSeek; CompareView compare; TextView resultInfo;
    TextView[] stageRows = new TextView[5]; Uri lastUri; List<TextView[]> chipGroups = new ArrayList<>();
    TextView modeHint;

    // =====================================================================
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        prefs = getSharedPreferences("astro", MODE_PRIVATE);
        loadPrefs();
        cm = (CameraManager) getSystemService(CAMERA_SERVICE);
        buildUi();
        applyNight();
    }

    void loadPrefs() {
        mode = prefs.getInt("mode", M_SKY); durMin = prefs.getInt("dur", 2); delaySec = prefs.getInt("delay", 5);
        shutterIdx = prefs.getInt("sh", 99); isoIdx = prefs.getInt("iso", -1); awbIdx = prefs.getInt("awb", 0);
        focusDiopt = prefs.getFloat("focus", 0f); useDarks = prefs.getBoolean("darks", false); denoise = prefs.getBoolean("dn", true);
        savePng = prefs.getBoolean("png", false); night = prefs.getBoolean("night", false); hiRes = prefs.getBoolean("hi", false);
        srScale = prefs.getInt("sr", 4); burstN = prefs.getInt("burst", 4);
        for (int i = 0; i < 5; i++) steps[i] = prefs.getBoolean("st" + i, true);
    }
    void savePrefs() {
        SharedPreferences.Editor e = prefs.edit();
        e.putInt("mode", mode).putInt("dur", durMin).putInt("delay", delaySec).putInt("sh", shutterIdx).putInt("iso", isoIdx)
         .putInt("awb", awbIdx).putFloat("focus", focusDiopt).putBoolean("darks", useDarks).putBoolean("dn", denoise)
         .putBoolean("png", savePng).putBoolean("night", night).putBoolean("hi", hiRes).putInt("sr", srScale).putInt("burst", burstN);
        for (int i = 0; i < 5; i++) e.putBoolean("st" + i, steps[i]);
        e.apply();
    }

    @Override protected void onResume() {
        super.onResume();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            List<String> p = new ArrayList<>(); p.add(Manifest.permission.CAMERA);
            if (Build.VERSION.SDK_INT < 29) p.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            requestPermissions(p.toArray(new String[0]), 1);
            return;
        }
        startCam();
    }
    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] g) {
        if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) startCam();
        else info.setText("Necesito permiso de cámara para funcionar. Actívalo en Ajustes > Apps > AstroMili.");
    }
    @Override protected void onPause() {
        if (phase != P_NONE) { cancel = true; phase = P_NONE; }
        closeCam();
        super.onPause();
    }

    // =====================================================================
    // UI
    int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    GradientDrawable round(int color, float r) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(r)); return g; }
    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(sp); t.setTextColor(color); if (bold) t.setTypeface(Typeface.DEFAULT_BOLD); return t;
    }
    LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout.LayoutParams lp(int w, int h, float wt) { return new LinearLayout.LayoutParams(w, h, wt); }

    interface IntCb { void on(int i); }
    LinearLayout chips(String label, String[] opts, int sel, IntCb cb) {
        LinearLayout box = col();
        if (label != null) { TextView l = text(label, 13, SUB, true); l.setPadding(dp(2), dp(8), 0, dp(4)); box.addView(l); }
        LinearLayout r = row(); box.addView(r);
        final TextView[] tv = new TextView[opts.length]; chipGroups.add(tv);
        for (int i = 0; i < opts.length; i++) {
            final int k = i;
            TextView t = text(opts[i], 15, TXT, true); t.setGravity(Gravity.CENTER); t.setMinHeight(dp(48));
            t.setPadding(dp(6), dp(6), dp(6), dp(6));
            LinearLayout.LayoutParams p = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1); p.setMargins(dp(3), 0, dp(3), 0);
            r.addView(t, p); tv[i] = t;
            t.setOnClickListener(v -> { if (phase != P_NONE) return; selectChip(tv, k); cb.on(k); savePrefs(); });
        }
        selectChip(tv, sel);
        return box;
    }
    void selectChip(TextView[] tv, int k) {
        for (int i = 0; i < tv.length; i++) { tv[i].setBackground(round(i == k ? ACCENT : CARD, 14)); tv[i].setTextColor(i == k ? 0xFFFFFFFF : TXT); }
    }
    Switch sw(String s, boolean on, IntCb cb) {
        Switch w = new Switch(this); w.setText(s); w.setTextColor(TXT); w.setTextSize(15); w.setChecked(on); w.setMinHeight(dp(46));
        w.setOnCheckedChangeListener((b, c) -> { cb.on(c ? 1 : 0); savePrefs(); }); return w;
    }
    Button bigBtn(String s, int color) {
        Button b = new Button(this); b.setText(s); b.setTextSize(19); b.setTextColor(0xFFFFFFFF); b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false); b.setBackground(round(color, 28)); b.setMinHeight(dp(60)); return b;
    }

    void buildUi() {
        root = new FrameLayout(this); root.setBackgroundColor(BG);
        LinearLayout main = col(); root.addView(main, new FrameLayout.LayoutParams(-1, -1));

        // barra superior
        LinearLayout top = row(); top.setPadding(dp(14), dp(10), dp(14), dp(6));
        TextView title = text("✦ AstroMili", 22, TXT, true);
        top.addView(title, lp(0, -2, 1));
        badge = text("Foto real, sin IA", 12, OK, true); badge.setPadding(dp(10), dp(5), dp(10), dp(5)); badge.setBackground(round(0x2235D07F, 12));
        top.addView(badge);
        main.addView(top);

        // vista previa 3:4
        FrameLayout pv = new FrameLayout(this);
        tex = new TextureView(this);
        pv.addView(tex, new FrameLayout.LayoutParams(-1, -1));
        info = text("Abriendo cámara…", 12, SUB, false); info.setPadding(dp(10), dp(6), dp(10), dp(6)); info.setBackgroundColor(0x99000000);
        pv.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        main.addView(pv, lp(-1, 0, 1));

        // panel
        ScrollView sv = new ScrollView(this); sv.setFillViewport(false);
        panel = col(); panel.setPadding(dp(12), dp(8), dp(12), dp(12)); panel.setBackgroundColor(PANEL);
        sv.addView(panel);
        main.addView(sv, lp(-1, -2, 0));
        sv.getLayoutParams().height = (int) (getResources().getDisplayMetrics().heightPixels * 0.46f);

        panel.addView(chips(null, new String[]{"🌌 Cielo", "✨ Estelas", "📷 Normal"}, mode, i -> { mode = i; onModeChanged(); }));
        modeHint = text("", 13, SUB, false); modeHint.setPadding(dp(4), dp(8), dp(4), 0); panel.addView(modeHint);

        startBtn = bigBtn("▶  INICIAR", ACCENT);
        LinearLayout.LayoutParams sp = lp(-1, -2, 0); sp.setMargins(0, dp(10), 0, dp(4));
        panel.addView(startBtn, sp);
        startBtn.setOnClickListener(v -> onStartPressed());

        // --- astro ---
        astroBox = col(); panel.addView(astroBox);
        astroBox.addView(chips("Duración total", new String[]{"2 min", "6 min", "8 min"}, durMin == 8 ? 2 : durMin == 6 ? 1 : 0, i -> durMin = new int[]{2, 6, 8}[i]));
        astroBox.addView(chips("Retraso al iniciar (para no mover el cel)", new String[]{"3 s", "5 s", "10 s"}, delaySec == 10 ? 2 : delaySec == 3 ? 0 : 1, i -> delaySec = new int[]{3, 5, 10}[i]));

        shutterLbl = text("", 13, SUB, true); shutterLbl.setPadding(dp(2), dp(10), 0, 0); astroBox.addView(shutterLbl);
        shutterSeek = new SeekBar(this); astroBox.addView(shutterSeek, lp(-1, dp(44), 0));
        isoLbl = text("", 13, SUB, true); isoLbl.setPadding(dp(2), dp(6), 0, 0); astroBox.addView(isoLbl);
        isoSeek = new SeekBar(this); astroBox.addView(isoSeek, lp(-1, dp(44), 0));

        LinearLayout fr = row();
        focusLbl = text("", 13, SUB, true); fr.addView(focusLbl, lp(0, -2, 1));
        Button inf = new Button(this); inf.setText("∞ Infinito"); inf.setAllCaps(false); inf.setTextColor(0xFFFFFFFF); inf.setBackground(round(CARD, 14));
        fr.addView(inf, lp(-2, dp(46), 0)); fr.setPadding(0, dp(8), 0, 0);
        astroBox.addView(fr);
        focusSeek = new SeekBar(this); focusSeek.setMax(1000); astroBox.addView(focusSeek, lp(-1, dp(44), 0));
        inf.setOnClickListener(v -> { focusDiopt = 0; focusSeek.setProgress(0); updateFocusLbl(); savePrefs(); updatePreview(); });

        astroBox.addView(chips("Balance de blancos", new String[]{"Auto", "Día", "Nublado", "Foco", "Fluor."}, awbIdx, i -> { awbIdx = i; updatePreview(); }));
        astroBox.addView(sw("Cuadros oscuros (quita ruido del sensor, tapas la lente unos segundos)", useDarks, c -> useDarks = c == 1));
        astroBox.addView(sw("Reducir ruido al final", denoise, c -> denoise = c == 1));
        astroBox.addView(sw("Alta resolución (≈5 MP, más lenta)", hiRes, c -> { hiRes = c == 1; closeCam(); startCam(); }));

        // --- normal ---
        normalBox = col(); panel.addView(normalBox);
        TextView nt = text("Pasos (prende o apaga cada uno):", 13, SUB, true); nt.setPadding(dp(2), dp(8), 0, dp(2)); normalBox.addView(nt);
        String[] sn = {"1. Limpia (junta varias fotos y quita ruido)", "2. Recupera luz (sombras y cielo quemado)",
                "3. Agranda con IA (en el cel, sin internet)", "4. Afila solo donde debe (sin halos)", "5. Colorea (vibrancia y contraste)"};
        for (int i = 0; i < 5; i++) { final int k = i; normalBox.addView(sw(sn[i], steps[i], c -> { steps[k] = c == 1; refreshBadge(); })); }
        normalBox.addView(chips("Agrandar con IA", new String[]{"4x (rápido)", "2x (más fiel, lento)"}, srScale == 2 ? 1 : 0, i -> srScale = i == 0 ? 4 : 2));
        normalBox.addView(chips("Fotos en ráfaga para limpiar", new String[]{"3", "4", "6"}, burstN == 3 ? 0 : burstN == 6 ? 2 : 1, i -> burstN = new int[]{3, 4, 6}[i]));
        TextView ai = text("Con el paso 3 la foto se marca \"Mejorada con IA\" (la IA puede inventar detalle fino). Sin el paso 3 es 100% real.", 12, WARN, false);
        ai.setPadding(dp(4), dp(8), dp(4), 0); normalBox.addView(ai);

        // --- comunes ---
        advBox = col(); panel.addView(advBox);
        advBox.addView(sw("Guardar también PNG (máxima calidad)", savePng, c -> savePng = c == 1));
        advBox.addView(sw("Visión nocturna (pantalla roja)", night, c -> { night = c == 1; applyNight(); }));
        TextView cred = text("AstroMili 1.0 • Fotos guardadas en Galería › Pictures › AstroCam", 11, SUB, false);
        cred.setPadding(dp(4), dp(12), 0, 0); advBox.addView(cred);

        // overlay de captura
        overlay = col(); overlay.setGravity(Gravity.CENTER); overlay.setBackgroundColor(0xCC000000); overlay.setPadding(dp(24), dp(24), dp(24), dp(24));
        bigTimer = text("", 64, TXT, true); bigTimer.setGravity(Gravity.CENTER); overlay.addView(bigTimer);
        statusTxt = text("", 16, TXT, false); statusTxt.setGravity(Gravity.CENTER); statusTxt.setPadding(0, dp(10), 0, dp(16)); overlay.addView(statusTxt);
        prog = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); prog.setMax(1000);
        overlay.addView(prog, lp(-1, dp(14), 0));
        stageList = col(); stageList.setPadding(0, dp(14), 0, 0); overlay.addView(stageList);
        for (int i = 0; i < 5; i++) { stageRows[i] = text("", 15, SUB, false); stageRows[i].setPadding(0, dp(4), 0, dp(4)); stageList.addView(stageRows[i]); }
        cancelBtn = bigBtn("✕  Cancelar", 0xFF3A2A40);
        LinearLayout.LayoutParams cp = lp(-1, -2, 0); cp.setMargins(0, dp(22), 0, 0); overlay.addView(cancelBtn, cp);
        cancelBtn.setOnClickListener(v -> doCancel());
        overlay.setVisibility(View.GONE);
        overlay.setClickable(true);
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        // resultado
        resultBox = col(); resultBox.setBackgroundColor(BG); resultBox.setClickable(true);
        compare = new CompareView(this);
        resultBox.addView(compare, lp(-1, 0, 1));
        resultInfo = text("", 13, TXT, false); resultInfo.setPadding(dp(14), dp(10), dp(14), dp(6)); resultBox.addView(resultInfo);
        LinearLayout rb = row(); rb.setPadding(dp(10), dp(4), dp(10), dp(14));
        Button again = bigBtn("Nueva foto", ACCENT), open = bigBtn("Ver en galería", CARD);
        LinearLayout.LayoutParams h1 = lp(0, -2, 1); h1.setMargins(dp(4), 0, dp(4), 0);
        rb.addView(again, h1); LinearLayout.LayoutParams h2 = lp(0, -2, 1); h2.setMargins(dp(4), 0, dp(4), 0); rb.addView(open, h2);
        resultBox.addView(rb);
        again.setOnClickListener(v -> { resultBox.setVisibility(View.GONE); compare.set(null, null); beforeBmp = null; });
        open.setOnClickListener(v -> {
            if (lastUri == null) return;
            try { Intent it = new Intent(Intent.ACTION_VIEW); it.setDataAndType(lastUri, "image/*"); it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); startActivity(it); }
            catch (Exception e) { toast("No encontré app de galería"); }
        });
        resultBox.setVisibility(View.GONE);
        root.addView(resultBox, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);

        shutterSeek.setOnSeekBarChangeListener(new SeekL(p -> { shutterIdx = p; updateLabels(); updatePreview(); savePrefs(); }));
        isoSeek.setOnSeekBarChangeListener(new SeekL(p -> { isoIdx = p; updateLabels(); updatePreview(); savePrefs(); }));
        focusSeek.setOnSeekBarChangeListener(new SeekL(p -> { focusDiopt = minFocus * (p / 1000f) * (p / 1000f); updateFocusLbl(); updatePreview(); savePrefs(); }));
        tex.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { startCam(); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {}
            public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });
        onModeChanged();
    }

    static class SeekL implements SeekBar.OnSeekBarChangeListener {
        final IntCb cb; SeekL(IntCb c) { cb = c; }
        public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) cb.on(p); }
        public void onStartTrackingTouch(SeekBar s) {} public void onStopTrackingTouch(SeekBar s) {}
    }

    void onModeChanged() {
        boolean astro = mode != M_NORMAL;
        astroBox.setVisibility(astro ? View.VISIBLE : View.GONE);
        normalBox.setVisibility(astro ? View.GONE : View.VISIBLE);
        if (mode == M_SKY) modeHint.setText("Estrellas y Vía Láctea. Pon el cel fijo (tripié o recargado). Apila muchas tomas, las alinea solito y quita ruido.");
        else if (mode == M_TRAILS) modeHint.setText("Estelas de estrellas o luces de carros. Cel fijo. Junta lo más brillante de cada toma.");
        else modeHint.setText("Foto de día o de noche normal. Toma una ráfaga corta y la mejora en 5 pasos.");
        startBtn.setText(astro ? "▶  INICIAR" : "📷  TOMAR FOTO");
        refreshBadge();
        updatePreview();
    }
    void refreshBadge() {
        boolean aiOn = mode == M_NORMAL && steps[2];
        badge.setText(aiOn ? "Mejorada con IA" : "Foto real, sin IA");
        badge.setTextColor(aiOn ? WARN : OK); badge.setBackground(round(aiOn ? 0x22FFB547 : 0x2235D07F, 12));
    }

    void applyNight() {
        if (night) {
            ColorMatrix m = new ColorMatrix(new float[]{0.30f, 0.59f, 0.11f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0});
            Paint p = new Paint(); p.setColorFilter(new ColorMatrixColorFilter(m));
            root.setLayerType(View.LAYER_TYPE_HARDWARE, p);
        } else root.setLayerType(View.LAYER_TYPE_NONE, null);
        WindowManager.LayoutParams a = getWindow().getAttributes(); a.screenBrightness = night ? 0.08f : -1f; getWindow().setAttributes(a);
    }

    void toast(String s) { ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show()); }

    static String fmtExp(long ns) {
        double s = ns / 1e9;
        if (s >= 1) return (s == Math.floor(s) ? String.valueOf((int) s) : String.format(Locale.US, "%.1f", s)) + " s";
        return "1/" + Math.round(1 / s) + " s";
    }
    void updateLabels() {
        if (shutterOpts == null) return;
        if (!manual) { shutterLbl.setText("Obturador: automático (tu cámara no deja manual)"); isoLbl.setText("ISO: automático"); return; }
        shutterIdx = Math.max(0, Math.min(shutterIdx, shutterOpts.length - 1));
        if (isoIdx < 0 || isoIdx >= isoOpts.length) isoIdx = defaultIso();
        shutterLbl.setText("Obturador por toma: " + fmtExp(shutterOpts[shutterIdx]) + "   (máx. de tu cámara: " + fmtExp(expMax) + ")");
        isoLbl.setText("ISO: " + isoOpts[isoIdx] + "   (" + isoMin + "–" + isoMax + ")");
        shutterSeek.setProgress(shutterIdx); isoSeek.setProgress(isoIdx);
    }
    int defaultIso() { int best = 0; for (int i = 0; i < isoOpts.length; i++) if (isoOpts[i] <= 1600) best = i; return best; }
    void updateFocusLbl() {
        if (!manualFocus) { focusLbl.setText("Enfoque: fijo/automático"); return; }
        focusLbl.setText(focusDiopt <= 0.0001f ? "Enfoque: ∞ infinito" : String.format(Locale.US, "Enfoque: %.2f m", 1f / focusDiopt));
    }

    // =====================================================================
    // CÁMARA
    void startCam() {
        if (dev != null || !tex.isAvailable() || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        if (camThread == null) { camThread = new HandlerThread("cam"); camThread.start(); camH = new Handler(camThread.getLooper()); }
        try {
            pickCamera();
            reader = ImageReader.newInstance(yuvSize.getWidth(), yuvSize.getHeight(), ImageFormat.YUV_420_888, 4);
            reader.setOnImageAvailableListener(this::onImage, camH);
            SurfaceTexture st = tex.getSurfaceTexture(); st.setDefaultBufferSize(prevSize.getWidth(), prevSize.getHeight());
            prevSurface = new Surface(st);
            fitPreview();
            cm.openCamera(camId, new CameraDevice.StateCallback() {
                public void onOpened(CameraDevice d) { dev = d; createSession(); }
                public void onDisconnected(CameraDevice d) { d.close(); dev = null; }
                public void onError(CameraDevice d, int e) { d.close(); dev = null; ui.post(() -> info.setText("Error de cámara " + e + ". Cierra otras apps de cámara y vuelve a abrir.")); }
            }, camH);
        } catch (SecurityException e) { info.setText("Sin permiso de cámara");
        } catch (Exception e) { info.setText("No pude abrir la cámara: " + e.getMessage()); }
    }

    void pickCamera() throws Exception {
        String best = null; long bestExp = -1;
        for (String id : cm.getCameraIdList()) {
            CameraCharacteristics c = cm.getCameraCharacteristics(id);
            Integer f = c.get(CameraCharacteristics.LENS_FACING);
            if (f == null || f != CameraCharacteristics.LENS_FACING_BACK) continue;
            Range<Long> r = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
            long e = r == null ? 0 : r.getUpper();
            if (best == null || e > bestExp) { best = id; bestExp = e; }
        }
        if (best == null) best = cm.getCameraIdList()[0];
        camId = best; chars = cm.getCameraCharacteristics(camId);
        Integer hl = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL); hwLevel = hl == null ? 0 : hl;
        int[] caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        manual = false;
        if (caps != null) for (int c : caps) if (c == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) manual = true;
        Range<Long> er = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
        Range<Integer> ir = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
        Long mfd = chars.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION);
        if (er == null || ir == null) manual = false;
        if (er != null) { expMin = er.getLower(); expMax = er.getUpper(); }
        if (ir != null) { isoMin = ir.getLower(); isoMax = ir.getUpper(); }
        maxFrameDur = mfd == null ? expMax : mfd;
        if (maxFrameDur > 0 && expMax > maxFrameDur) expMax = maxFrameDur;
        Float mf = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        minFocus = mf == null ? 0f : mf; manualFocus = manual && minFocus > 0f;
        Integer so = chars.get(CameraCharacteristics.SENSOR_ORIENTATION); sensorOri = so == null ? 90 : so;
        int[] aw = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES); if (aw != null) awbModes = aw;

        // opciones de obturador: pasos fijos hasta el máximo real del sensor
        long[] cand = {1_000_000_000L / 30, 1_000_000_000L / 15, 1_000_000_000L / 8, 1_000_000_000L / 4, 1_000_000_000L / 2, 1_000_000_000L,
                2_000_000_000L, 4_000_000_000L, 8_000_000_000L, 15_000_000_000L, 30_000_000_000L};
        List<Long> so2 = new ArrayList<>();
        for (long c : cand) if (c >= expMin && c < expMax * 0.97) so2.add(c);
        so2.add(expMax);
        shutterOpts = new long[so2.size()]; for (int i = 0; i < so2.size(); i++) shutterOpts[i] = so2.get(i);
        int[] icand = {50, 100, 200, 400, 800, 1600, 3200, 6400, 12800};
        List<Integer> io = new ArrayList<>();
        for (int c : icand) if (c >= isoMin && c <= isoMax) io.add(c);
        if (io.isEmpty() || io.get(io.size() - 1) < isoMax) io.add(isoMax);
        isoOpts = new int[io.size()]; for (int i = 0; i < io.size(); i++) isoOpts[i] = io.get(i);

        StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] ys = map.getOutputSizes(ImageFormat.YUV_420_888);
        long cap = hiRes ? 5_200_000L : 3_200_000L;
        yuvSize = null;
        for (Size s : ys) { long a = (long) s.getWidth() * s.getHeight(); if (a > cap) continue;
            boolean four3 = Math.abs(s.getWidth() * 3 - s.getHeight() * 4) < s.getWidth() / 50;
            if (yuvSize == null) { yuvSize = s; continue; }
            boolean b43 = Math.abs(yuvSize.getWidth() * 3 - yuvSize.getHeight() * 4) < yuvSize.getWidth() / 50;
            long ba = (long) yuvSize.getWidth() * yuvSize.getHeight();
            if ((four3 && !b43) || (four3 == b43 && a > ba)) yuvSize = s; }
        if (yuvSize == null) yuvSize = ys[ys.length - 1];
        Size[] ps = map.getOutputSizes(SurfaceTexture.class);
        prevSize = ps[0]; long pbest = -1; double ar = (double) yuvSize.getWidth() / yuvSize.getHeight();
        for (Size s : ps) { long a = (long) s.getWidth() * s.getHeight(); if (a > 1920L * 1440) continue;
            if (Math.abs((double) s.getWidth() / s.getHeight() - ar) > 0.02) continue;
            if (a > pbest) { pbest = a; prevSize = s; } }

        String lvl = hwLevel == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY ? "LEGACY" : hwLevel == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED ? "LIMITED"
                : hwLevel == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL ? "FULL" : hwLevel == 3 ? "LEVEL_3" : "EXTERNAL";
        final String msg = "Cámara " + camId + " • nivel " + lvl + " • " + (manual ? "manual ✓" : "sin manual (modo auto)")
                + " • obturador máx " + fmtExp(expMax) + " • ISO " + isoMin + "–" + isoMax + " • " + yuvSize.getWidth() + "×" + yuvSize.getHeight();
        ui.post(() -> {
            info.setText(msg);
            shutterSeek.setMax(shutterOpts.length - 1); isoSeek.setMax(Math.max(0, isoOpts.length - 1));
            shutterSeek.setEnabled(manual); isoSeek.setEnabled(manual); focusSeek.setEnabled(manualFocus);
            if (minFocus > 0) focusSeek.setProgress((int) (Math.sqrt(Math.min(1f, focusDiopt / minFocus)) * 1000));
            updateLabels(); updateFocusLbl();
        });
    }

    void fitPreview() {
        // La vista previa vertical: ancho completo, alto = ancho * (w/h del sensor)
        ui.post(() -> {
            View parent = (View) tex.getParent();
            int pw = parent.getWidth(), ph = parent.getHeight();
            if (pw == 0) { fitPreview(); return; }
            double ar = (double) prevSize.getWidth() / prevSize.getHeight();
            int w = pw, h = (int) (pw * ar);
            if (h > ph) { h = ph; w = (int) (ph / ar); }
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, Gravity.CENTER);
            tex.setLayoutParams(p);
        });
    }

    void createSession() {
        try {
            dev.createCaptureSession(Arrays.asList(prevSurface, reader.getSurface()), new CameraCaptureSession.StateCallback() {
                public void onConfigured(CameraCaptureSession s) { session = s; updatePreview(); }
                public void onConfigureFailed(CameraCaptureSession s) { ui.post(() -> info.setText("No se pudo configurar la cámara")); }
            }, camH);
        } catch (Exception e) { ui.post(() -> info.setText("Error: " + e.getMessage())); }
    }

    void closeCam() {
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        session = null;
        if (dev != null) { dev.close(); dev = null; }
        if (reader != null) { reader.close(); reader = null; }
    }

    int awbMode() {
        int[] want = {CameraMetadata.CONTROL_AWB_MODE_AUTO, CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT, CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
                CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT, CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT};
        int m = want[Math.max(0, Math.min(awbIdx, 4))];
        for (int a : awbModes) if (a == m) return m;
        return CameraMetadata.CONTROL_AWB_MODE_AUTO;
    }

    /** Ajustes manuales comunes (astro). exp en ns. */
    void applyManual(CaptureRequest.Builder b, long exp) {
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
        b.set(CaptureRequest.CONTROL_AWB_MODE, awbMode());
        if (manual) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp);
            b.set(CaptureRequest.SENSOR_SENSITIVITY, isoOpts[Math.max(0, Math.min(isoIdx, isoOpts.length - 1))]);
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, Math.max(exp, 0));
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
            Range<Integer> comp = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            if (comp != null) b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, comp.getUpper());
            Range<Integer>[] fps = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if (fps != null && fps.length > 0) { Range<Integer> lo = fps[0]; for (Range<Integer> r : fps) if (r.getLower() < lo.getLower() || (r.getLower().equals(lo.getLower()) && r.getUpper() < lo.getUpper())) lo = r; b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, lo); }
        }
        if (manualFocus) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF);
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE, focusDiopt);
        }
        b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
    }

    void updatePreview() {
        final CameraCaptureSession s = session;
        if (s == null || dev == null || phase != P_NONE || camH == null) return;
        camH.post(() -> {
            try {
                CaptureRequest.Builder b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                b.addTarget(prevSurface);
                if (mode != M_NORMAL && manual) {
                    long e = Math.min(shutterOpts[Math.min(shutterIdx, shutterOpts.length - 1)], 200_000_000L); // vista previa nocturna ≤ 1/5 s
                    applyManual(b, e);
                } else {
                    b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
                    b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                    if (mode != M_NORMAL) applyManual(b, 0);
                }
                s.setRepeatingRequest(b.build(), null, camH);
            } catch (Exception e) { ui.post(() -> info.setText("Vista previa: " + e.getMessage())); }
        });
    }

    // =====================================================================
    // CAPTURA
    void onStartPressed() {
        if (session == null) { toast("La cámara aún no está lista"); return; }
        if (phase != P_NONE) return;
        savePrefs(); cancel = false;
        if (mode == M_NORMAL) { startBurst(); return; }
        if (useDarks) {
            dialog("Cuadros oscuros", "Tapa la lente por completo (con tu dedo o la tapa) y toca LISTO. Tomaré " + DARK_N + " fotos oscuras.", () -> startDarks());
        } else countdown();
    }

    void dialog(String t, String m, Runnable ok) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(t).setMessage(m)
                .setPositiveButton("LISTO", (d, w) -> ok.run()).setNegativeButton("Cancelar", null).show();
    }

    void showOverlay(boolean stages) {
        overlay.setVisibility(View.VISIBLE); stageList.setVisibility(stages ? View.VISIBLE : View.GONE);
        cancelBtn.setEnabled(true); prog.setProgress(0);
    }

    void startDarks() {
        showOverlay(false);
        bigTimer.setText("🌑"); statusTxt.setText("Tomando cuadros oscuros… no destapes la lente");
        darkGot = 0; darkSum = null; master = null;
        beginCapture(P_DARK);
    }

    void countdown() {
        showOverlay(false);
        final int[] left = {delaySec};
        statusTxt.setText("Suelta el cel… empezamos en");
        Runnable tick = new Runnable() { public void run() {
            if (cancel) { endCapture(); return; }
            if (left[0] <= 0) { startLights(); return; }
            bigTimer.setText(String.valueOf(left[0])); left[0]--; ui.postDelayed(this, 1000);
        }};
        tick.run();
    }

    void startLights() {
        W = yuvSize.getWidth(); H = yuvSize.getHeight();
        try { stacker = new Stacker(W, H, mode == M_SKY ? Stacker.Mode.SIGMA : Stacker.Mode.MAX); }
        catch (OutOfMemoryError e) { toast("Sin memoria: apaga Alta resolución"); endCapture(); return; }
        captured = stacked = aligned = 0; refStars = null; lastT = Transform.IDENTITY; alignOn = mode == M_SKY; beforeBmp = null;
        lightDurMs = durMin * 60_000L; lightStart = SystemClock.elapsedRealtime();
        statusTxt.setText("Capturando…"); bigTimer.setText("00:00");
        beginCapture(P_LIGHT);
        ui.post(timerTick);
    }

    final Runnable timerTick = new Runnable() { public void run() {
        if (phase != P_LIGHT) return;
        long el = SystemClock.elapsedRealtime() - lightStart;
        bigTimer.setText(String.format(Locale.US, "%02d:%02d", el / 60000, (el / 1000) % 60));
        prog.setProgress((int) Math.min(1000, el * 1000 / lightDurMs));
        String al = mode != M_SKY ? "" : (refStars == null ? "\nBuscando estrellas…" : alignOn ? "\nAlineadas: " + aligned + " (estrellas de referencia: " + refStars.size() + ")" : "\nPocas estrellas: se apila sin alinear");
        statusTxt.setText("de " + durMin + ":00 min\nTomas: " + captured + " • Apiladas: " + stacked
                + "\nPor toma: " + (manual ? fmtExp(shutterOpts[shutterIdx]) + " • ISO " + isoOpts[isoIdx] : "auto") + al);
        ui.postDelayed(this, 300);
    }};

    void beginCapture(int p) {
        freeSlots = 2; inFlight = 0; phase = p;
        camH.post(() -> {
            try { session.stopRepeating(); } catch (Exception ignored) {}
            requestNext();
        });
    }

    CaptureRequest.Builder stillReq() throws CameraAccessException {
        CaptureRequest.Builder b = dev.createCaptureRequest(manual ? CameraDevice.TEMPLATE_MANUAL : CameraDevice.TEMPLATE_STILL_CAPTURE);
        b.addTarget(reader.getSurface()); b.addTarget(prevSurface);
        applyManual(b, shutterOpts[Math.min(shutterIdx, shutterOpts.length - 1)]);
        return b;
    }

    /** En el hilo de cámara. */
    void requestNext() {
        if (cancel || session == null || (phase != P_DARK && phase != P_LIGHT)) return;
        if (inFlight > 0 || freeSlots <= 0) return;
        if (phase == P_LIGHT && SystemClock.elapsedRealtime() - lightStart >= lightDurMs) { finishLights(); return; }
        if (phase == P_DARK && darkGot + (2 - freeSlots) >= DARK_N) return;
        try {
            inFlight++;
            session.capture(stillReq().build(), new CameraCaptureSession.CaptureCallback() {
                public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r, CaptureFailure f) { inFlight = 0; camH.postDelayed(() -> requestNext(), 100); }
            }, camH);
        } catch (Exception e) { inFlight = 0; toast("Error al capturar: " + e.getMessage()); ui.post(this::endCapture); }
    }

    static final class Yuv { byte[] y, u, v; int yRow, uvRow, uvPix, w, h; }

    static Yuv copy(Image img) {
        Yuv o = new Yuv(); Image.Plane[] p = img.getPlanes();
        o.w = img.getWidth(); o.h = img.getHeight();
        o.y = bytes(p[0].getBuffer()); o.yRow = p[0].getRowStride();
        o.u = bytes(p[1].getBuffer()); o.v = bytes(p[2].getBuffer()); o.uvRow = p[1].getRowStride(); o.uvPix = p[1].getPixelStride();
        return o;
    }
    static byte[] bytes(ByteBuffer b) { b.rewind(); byte[] a = new byte[b.remaining()]; b.get(a); return a; }

    void onImage(ImageReader r) {
        Image img;
        try { img = r.acquireNextImage(); } catch (Exception e) { return; }
        if (img == null) return;
        int p = phase;
        if (p == P_NONE || cancel) { img.close(); return; }
        if (p == P_BURST) {
            synchronized (burst) { if (burst.size() + burstPending >= burstN) { img.close(); return; } burstPending++; }
            final Yuv y = copy(img); img.close();
            worker.submit(() -> { float[] f = toRgb(y); boolean done;
                synchronized (burst) { burst.add(f); burstPending--; done = burst.size() == burstN; }
                if (done) ui.post(this::burstDone); });
            return;
        }
        final Yuv y = copy(img); img.close();
        inFlight = 0; freeSlots--;
        if (p == P_LIGHT) captured++;
        worker.submit(() -> {
            try {
                if (p == P_DARK) processDark(y); else processLight(y);
            } catch (OutOfMemoryError e) { cancel = true; toast("Sin memoria. Apaga \"Alta resolución\" e intenta de nuevo."); ui.post(this::endCapture); }
            catch (Throwable t) { toast("Error: " + t); }
            camH.post(() -> { freeSlots++; requestNext(); });
        });
        requestNext();
    }

    float[] toRgb(Yuv y) {
        float[] f = new float[y.w * y.h * 3];
        ImageOps.yuvToRgb(y.y, y.yRow, y.u, y.v, y.uvRow, y.uvPix, y.w, y.h, 1, f);
        return f;
    }

    void processDark(Yuv y) {
        float[] f = toRgb(y);
        if (darkSum == null) darkSum = new float[f.length];
        for (int i = 0; i < f.length; i++) darkSum[i] += f[i];
        darkGot++;
        ui.post(() -> { statusTxt.setText("Cuadro oscuro " + darkGot + " de " + DARK_N); prog.setProgress(darkGot * 1000 / DARK_N); });
        if (darkGot == DARK_N) {
            master = darkSum; darkSum = null; float inv = 1f / DARK_N;
            for (int i = 0; i < master.length; i++) master[i] *= inv;
            camH.post(() -> phase = P_NONE);
            ui.post(() -> {
                overlay.setVisibility(View.GONE);
                dialog("¡Listo!", "Ya puedes destapar la lente. Toca LISTO y suelta el cel.", this::countdown);
            });
        }
    }

    void processLight(Yuv y) {
        float[] f = toRgb(y); y.y = y.u = y.v = null;
        if (master != null && master.length == f.length) ImageOps.subtractDark(f, master);
        ImageOps.removeHotPixels(f, W, H, 35f);
        if (beforeBmp == null) {
            int[] dv = ImageOps.develop(f, W, H, mode == M_SKY, false);
            beforeBmp = makeBitmap(dv, W, H, 2);
        }
        Transform t = null;
        if (alignOn) {
            List<StarAligner.Star> st = StarAligner.detect(StarAligner.luminance(f, W * H), W, H, 40);
            if (refStars == null) {
                refStars = st; t = Transform.IDENTITY;
                if (st.size() < 8) alignOn = false;
            } else {
                Transform e = StarAligner.estimate(refStars, st, lastT, Math.max(W, H) / 8.0);
                if (e != null) { lastT = e; aligned++; }
                t = lastT;
            }
        }
        stacker.add(f, t);
        stacked++;
    }

    int burstPending = 0;

    /** Hilo de cámara: se acabó el tiempo. Espera a que el trabajador termine y revela. */
    void finishLights() {
        phase = P_NONE;
        ui.post(() -> { statusTxt.setText("Revelando la foto… (" + stacked + " tomas)"); bigTimer.setText("⏳"); cancelBtn.setEnabled(false); });
        worker.submit(this::developAstro);
    }

    void developAstro() {
        try {
            if (cancel || stacker == null || stacker.frames() == 0) { ui.post(this::endCapture); return; }
            float[] res = stacker.result(); int frames = stacker.frames(); stacker = null; boolean usedDark = master != null; master = null;
            int[] dv = ImageOps.develop(res, W, H, mode == M_SKY, denoise && mode == M_SKY); res = null;
            Bitmap bmp = makeBitmap(dv, W, H, 1); dv = null;
            String kind = mode == M_SKY ? "Cielo" : "Estelas";
            String desc = "Foto real, sin IA • AstroMili " + kind + " • " + frames + " tomas apiladas";
            String name = "AstroMili_" + kind + "_" + stamp();
            Uri u = Saver.save(this, bmp, name, false, desc);
            if (savePng) Saver.save(this, bmp, name, true, desc);
            lastUri = u;
            String al = mode == M_SKY ? (alignOn ? " • alineadas " + aligned + "/" + Math.max(0, frames - 1) : " • sin alinear (pocas estrellas)") : "";
            showResult(beforeBmp, bmp, "✅ Guardada en Galería › AstroCam\n" + desc + al + (usedDark ? " • con cuadros oscuros" : "")
                    + "\nDesliza la línea: izquierda = 1 sola toma, derecha = apilado.");
        } catch (OutOfMemoryError e) { toast("Sin memoria al revelar. Apaga Alta resolución."); ui.post(this::endCapture);
        } catch (Exception e) { toast("No se pudo guardar: " + e.getMessage()); ui.post(this::endCapture); }
    }

    static String stamp() { return new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()); }

    /** ARGB en orientación del sensor → Bitmap vertical (gira según el sensor) reducido por 'sub'. */
    Bitmap makeBitmap(int[] argb, int w, int h, int sub) {
        int[] wh = new int[2];
        int[] r = ImageOps.rotate(argb, w, h, sensorOri, wh);
        Bitmap b = Bitmap.createBitmap(r, wh[0], wh[1], Bitmap.Config.ARGB_8888);
        if (sub > 1) { Bitmap s = Bitmap.createScaledBitmap(b, wh[0] / sub, wh[1] / sub, true); b.recycle(); return s; }
        return b;
    }

    void showResult(Bitmap before, Bitmap after, String txt) {
        ui.post(() -> {
            endCapture();
            compare.set(before, after); resultInfo.setText(txt); resultBox.setVisibility(View.VISIBLE);
        });
    }

    volatile boolean normalBusy;
    void doCancel() {
        cancel = true;
        if (normalBusy) { statusTxt.setText("Deteniendo…"); return; }
        if (phase == P_LIGHT && stacked > 0) {
            // Cancelar a medias: se revela lo que ya se juntó
            cancel = false;
            camH.post(this::finishLights);
            return;
        }
        endCapture();
    }

    void endCapture() {
        phase = P_NONE; ui.removeCallbacks(timerTick);
        overlay.setVisibility(View.GONE);
        cancel = false;
        updatePreview();
    }

    // =====================================================================
    // FOTO NORMAL
    void startBurst() {
        showOverlay(true);
        bigTimer.setText("📷"); statusTxt.setText("No te muevas… tomando " + burstN + " fotos");
        for (int i = 0; i < 5; i++) setStage(i, steps[i] ? 0 : -1);
        synchronized (burst) { burst.clear(); } burstPending = 0;
        W = yuvSize.getWidth(); H = yuvSize.getHeight();
        camH.post(() -> {
            try {
                CaptureRequest.Builder b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                b.addTarget(prevSurface); b.addTarget(reader.getSurface());
                b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
                b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                phase = P_BURST;
                session.setRepeatingRequest(b.build(), null, camH);
            } catch (Exception e) { toast("Error: " + e.getMessage()); ui.post(this::endCapture); }
        });
    }

    static final String[] STAGE = {"Limpia", "Recupera luz", "Agranda con IA", "Afila solo donde debe", "Colorea y exporta en alta"};
    void setStage(int i, int st) { // -1 apagado, 0 pendiente, 1 trabajando, 2 listo
        ui.post(() -> {
            String ic = st < 0 ? "⏸" : st == 0 ? "○" : st == 1 ? "⏳" : "✅";
            stageRows[i].setText(ic + "  " + (i + 1) + ". " + STAGE[i] + (st < 0 ? " (apagado)" : ""));
            stageRows[i].setTextColor(st == 1 ? ACCENT2 : st == 2 ? OK : SUB);
        });
    }

    void burstDone() {
        phase = P_NONE; updatePreview();
        statusTxt.setText("Procesando…"); bigTimer.setText("⚙️");
        worker.submit(this::processNormal);
    }

    void processNormal() {
        normalBusy = true;
        try {
            float[][] fr; synchronized (burst) { fr = burst.toArray(new float[0][]); burst.clear(); }
            int w = W, h = H;
            beforeBmp = makeBitmap(PhotoOps.toArgb(fr[0], w * h), w, h, 1);
            // 1) Limpia
            float[] img;
            if (steps[0]) { setStage(0, 1); img = PhotoOps.mergeBurst(fr, w, h, 28f); fr = null; img = PhotoOps.edgeDenoise(img, w, h, 10f); setStage(0, 2); }
            else { img = fr[0]; fr = null; }
            if (cancel) { ui.post(this::endCapture); return; }
            // 2) Recupera luz
            if (steps[1]) { setStage(1, 1); PhotoOps.recoverLight(img, w, h, 1f); setStage(1, 2); }
            if (cancel) { ui.post(this::endCapture); return; }
            // 3) Agranda con IA (por mosaicos)
            int[] argb; int ow = w, oh = h; String aiTag = ""; boolean aiOff = !steps[2];
            if (steps[2]) {
                setStage(2, 1);
                int maxIn = srScale == 4 ? 900 : 1600;
                int dbg = getIntent().getIntExtra("sr_max", 0); if (dbg > 0) maxIn = dbg; // solo para pruebas
                float[] base = img;
                ui.post(() -> cancelBtn.setText("⏭  Saltar IA"));
                int lw = w, lh = h;
                if (Math.max(w, h) > maxIn) { double s = (double) maxIn / Math.max(w, h); lw = (int) (w * s); lh = (int) (h * s); img = PhotoOps.resize(img, w, h, lw, lh); }
                final long t0 = SystemClock.elapsedRealtime();
                try (TfliteSr sr = new TfliteSr(this)) {
                    argb = Upscaler.upscale(img, lw, lh, sr, srScale == 4 ? 1 : 2, 5, (d, t) -> {
                        if (d % 8 == 0 || d == t) {
                            long el = SystemClock.elapsedRealtime() - t0, eta = d > 0 ? el * (t - d) / d / 1000 : 0;
                            ui.post(() -> { prog.setProgress(d * 1000 / t); statusTxt.setText("IA: pedazo " + d + " de " + t + " • faltan ~" + eta + " s"); });
                        }
                        return !cancel;
                    });
                }
                ui.post(() -> cancelBtn.setText("✕  Cancelar"));
                if (argb == null) { // saltó la IA: sigue con la foto real
                    cancel = false; argb = PhotoOps.toArgb(base, w * h); aiOff = true; setStage(2, -1);
                } else { ow = lw * srScale; oh = lh * srScale; aiTag = " • ESRGAN " + srScale + "x en el cel"; setStage(2, 2); }
                img = null; base = null;
            } else { argb = PhotoOps.toArgb(img, w * h); img = null; }
            // 4) Afila
            if (steps[3]) { setStage(3, 1); PhotoOps.sharpenMasked(argb, ow, oh, !aiOff ? 0.7f : 1.2f); setStage(3, 2); }
            // 5) Colorea y exporta
            setStage(4, steps[4] ? 1 : -1);
            if (steps[4]) PhotoOps.colorGrade(argb, 0.35f, 0.22f);
            Bitmap bmp = makeBitmap(argb, ow, oh, 1); argb = null;
            String desc = (!aiOff ? "Mejorada con IA" : "Foto real, sin IA") + " • AstroMili Normal" + aiTag;
            String name = "AstroMili_Normal_" + stamp() + (!aiOff ? "_IA" : "");
            lastUri = Saver.save(this, bmp, name, false, desc);
            if (savePng) Saver.save(this, bmp, name, true, desc);
            if (steps[4]) setStage(4, 2);
            showResult(beforeBmp, bmp, "✅ Guardada en Galería › AstroCam (" + bmp.getWidth() + "×" + bmp.getHeight() + ")\n" + desc
                    + "\nDesliza la línea para comparar antes / después.");
        } catch (OutOfMemoryError e) { toast("Sin memoria. Prueba IA 4x o apaga un paso."); ui.post(this::endCapture);
        } catch (Throwable e) { toast("Error: " + e.getMessage()); ui.post(this::endCapture);
        } finally { normalBusy = false; }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        worker.shutdownNow();
        if (camThread != null) camThread.quitSafely();
    }
}
