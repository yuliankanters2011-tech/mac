package nl.tentfinder.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import nl.tentfinder.app.BeaconDetector.AutoMatchResult;
import nl.tentfinder.app.BeaconDetector.BeaconRecord;
import nl.tentfinder.app.BeaconDetector.ConfidenceTier;
import nl.tentfinder.app.BeaconDetector.RawAdvertisement;

public class MainActivity extends Activity {
    private static final int REQ_PERMS = 71;
    private static final long STALE_DEVICE_MS = 45_000L;
    private static final long TARGET_STALE_MS = 8_000L;
    private static final long LIST_THROTTLE_MS = 350L;
    private static final long NEAR_PAIR_DURATION_MS = 9_000L;

    private static final int FILTER_ALL_SMART = 0;
    private static final int FILTER_BEACONS_ONLY = 1;
    private static final int FILTER_HIGH_ONLY = 2;

    private final int bg = Color.rgb(13, 18, 36);
    private final int panel = Color.rgb(25, 32, 57);
    private final int panelAlt = Color.rgb(33, 42, 74);
    private final int muted = Color.rgb(161, 172, 197);
    private final int accent = Color.rgb(126, 107, 255);
    private final int mint = Color.rgb(83, 226, 190);
    private final int amber = Color.rgb(255, 193, 94);
    private final int softBorder = Color.argb(65, 161, 172, 197);

    private BluetoothLeScanner scanner;
    private BluetoothAdapter adapter;
    private boolean scanning = false;
    private boolean nearPairing = false;
    private long scanStartedAt = 0L;
    private long nearPairStartedAt = 0L;
    private long lastListRenderAt = 0L;
    private boolean listRenderPending = false;
    private long lastLocationRequest = 0L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, BeaconRecord> beacons = new LinkedHashMap<>();
    private final Set<String> ignoredAutoAddresses = new HashSet<>();
    private final ArrayList<Integer> rssiHistory = new ArrayList<>();

    private SharedPreferences prefs;
    private ScrollView scroll;
    private LinearLayout root;
    private LinearLayout list;
    private LinearLayout bannerCard;
    private TextView bannerTitle;
    private TextView bannerSub;
    private TextView bannerPrimaryBtn;
    private TextView bannerSecondaryBtn;

    private TextView scanButton;
    private TextView nearPairButton;
    private TextView selectedBadge;
    private TextView selectedTitle;
    private TextView selectedMeta;
    private TextView signalValue;
    private TextView signalLabel;
    private TextView lastSeen;
    private TextView locText;
    private TextView hint;
    private TextView filterButton;
    private TextView autoDetectButton;
    private TextView alertButton;
    private TextView statsText;
    private TextView scanDurationButton;
    private EditText searchBox;
    private Radar radar;
    private SignalGraph signalGraph;

    private String targetAddress = "";
    private String targetName = "";
    private String targetAlias = "";
    private String targetFingerprint = "";
    private String savedLocation = "";
    private String searchQuery = "";
    private String autoSelectedNote = "";
    private BeaconRecord currentSuggestion = null;

    private int targetRssi = -100;
    private int scanSeconds = 60;
    private int filterMode = FILTER_ALL_SMART;
    private long targetSeenAt = 0L;
    private long lastAlertAt = 0L;
    private boolean nearAlert = false;
    private boolean autoDetect = true;
    private boolean targetWasAutoSelected = false;

    private final Runnable stopScanRunnable = () -> {
        if (scanning) {
            stopScan();
        }
    };

    private final Runnable listRefreshRunnable = () -> {
        listRenderPending = false;
        lastListRenderAt = System.currentTimeMillis();
        updateList();
    };

    private final Runnable uiTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!scanning) return;
            long now = System.currentTimeMillis();
            boolean removedAny = pruneStaleBeacons(now);
            if (removedAny) {
                scheduleListUpdate();
            }
            if (nearPairing) {
                long elapsed = now - nearPairStartedAt;
                if (elapsed >= NEAR_PAIR_DURATION_MS) {
                    finishNearFieldPairing();
                } else {
                    evaluateNearFieldStep(elapsed);
                }
            } else {
                evaluateAutoDetection(now);
            }
            renderTarget();
            renderBanner();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(0);
        }

        prefs = getSharedPreferences("tentfinder", MODE_PRIVATE);
        targetAddress = prefs.getString("target", "");
        targetName = prefs.getString("name", "");
        targetAlias = prefs.getString("alias", "");
        targetFingerprint = prefs.getString("fingerprint", "");
        savedLocation = prefs.getString("location", "");
        nearAlert = prefs.getBoolean("nearAlert", false);
        autoDetect = prefs.getBoolean("autoDetect", true);
        scanSeconds = prefs.getInt("scanSeconds", 60);
        if (prefs.contains("filterMode")) {
            filterMode = prefs.getInt("filterMode", FILTER_ALL_SMART);
        } else {
            filterMode = prefs.getBoolean("likelyOnly", false) ? FILTER_BEACONS_ONLY : FILTER_ALL_SMART;
        }

        BluetoothManager manager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = manager == null ? null : manager.getAdapter();
        scanner = null;

        buildUi();
        renderTarget();
        renderBanner();

        if (adapter == null || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            toast("Dit toestel ondersteunt geen Bluetooth LE.");
            return;
        }
        requestPermissionsIfNeeded();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopScan();
        handler.removeCallbacksAndMessages(null);
    }

    private void buildUi() {
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(bg);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(18), dp(20), dp(30));
        scroll.addView(root);
        setContentView(scroll);

        TextView brand = text("TENT FINDER · V2.1", 12, mint, true);
        brand.setLetterSpacing(0.16f);
        root.addView(brand);

        TextView title = text("Vind je\ntafelbordje", 32, Color.WHITE, true);
        title.setPadding(0, dp(6), 0, dp(6));
        root.addView(title);

        TextView sub = text("Automatische BLE-herkenning · RadBeacon RBT-008", 13, muted, false);
        root.addView(sub);

        // Hero radar card
        LinearLayout hero = card();
        hero.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams hp = params(-1, -2);
        hp.topMargin = dp(18);
        root.addView(hero, hp);

        radar = new Radar(this);
        hero.addView(radar, params(-1, dp(164)));

        LinearLayout badgeWrap = new LinearLayout(this);
        badgeWrap.setGravity(Gravity.CENTER);
        selectedBadge = pill("GEEN SELECTIE", muted, Color.argb(40, 161, 172, 197));
        badgeWrap.addView(selectedBadge);
        hero.addView(badgeWrap, params(-1, -2));

        selectedTitle = text("Nog geen bordje gekozen", 18, Color.WHITE, true);
        selectedTitle.setGravity(Gravity.CENTER);
        selectedTitle.setPadding(0, dp(8), 0, 0);
        hero.addView(selectedTitle, params(-1, -2));

        selectedMeta = text("Start zoeken — bordjes worden automatisch herkend", 12, muted, false);
        selectedMeta.setGravity(Gravity.CENTER);
        selectedMeta.setPadding(0, dp(3), 0, 0);
        hero.addView(selectedMeta, params(-1, -2));

        signalValue = text("— dBm", 28, mint, true);
        signalValue.setGravity(Gravity.CENTER);
        signalValue.setPadding(0, dp(6), 0, 0);
        hero.addView(signalValue, params(-1, -2));

        signalLabel = text("AltBeacon · iBeacon · Eddystone · Radius 0x0118", 12, muted, false);
        signalLabel.setGravity(Gravity.CENTER);
        signalLabel.setPadding(0, dp(3), 0, dp(10));
        hero.addView(signalLabel, params(-1, -2));

        TextView trendTitle = text("SIGNAALVERLOOP", 10, muted, true);
        trendTitle.setLetterSpacing(0.1f);
        trendTitle.setGravity(Gravity.CENTER);
        hero.addView(trendTitle, params(-1, -2));

        signalGraph = new SignalGraph(this);
        hero.addView(signalGraph, params(-1, dp(50)));

        // Dynamic auto-detect / suggestion / near-pair banner
        bannerCard = new LinearLayout(this);
        bannerCard.setOrientation(LinearLayout.VERTICAL);
        bannerCard.setPadding(dp(13), dp(11), dp(13), dp(11));
        LinearLayout.LayoutParams bcp = params(-1, -2);
        bcp.topMargin = dp(8);
        bcp.bottomMargin = dp(10);
        bannerCard.setVisibility(View.GONE);
        hero.addView(bannerCard, bcp);

        bannerTitle = text("", 13, Color.WHITE, true);
        bannerCard.addView(bannerTitle, params(-1, -2));
        bannerSub = text("", 11, muted, false);
        bannerSub.setPadding(0, dp(3), 0, 0);
        bannerCard.addView(bannerSub, params(-1, -2));

        LinearLayout bannerActions = new LinearLayout(this);
        bannerActions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bap = params(-1, dp(34));
        bap.topMargin = dp(8);
        bannerCard.addView(bannerActions, bap);

        bannerPrimaryBtn = subtleButton("Kies dit bordje", mint, Color.argb(40, 83, 226, 190));
        bannerPrimaryBtn.setTextSize(12);
        bannerActions.addView(bannerPrimaryBtn, new LinearLayout.LayoutParams(0, -1, 1));

        bannerSecondaryBtn = subtleButton("Negeer", muted, Color.argb(40, 161, 172, 197));
        bannerSecondaryBtn.setTextSize(12);
        LinearLayout.LayoutParams bsp = new LinearLayout.LayoutParams(0, -1, 1);
        bsp.leftMargin = dp(8);
        bannerActions.addView(bannerSecondaryBtn, bsp);

        // Primary action buttons
        scanButton = button("⌕   Start zoeken");
        scanButton.setOnClickListener(v -> toggleScan());
        LinearLayout.LayoutParams sbp = params(-1, dp(50));
        sbp.topMargin = dp(4);
        hero.addView(scanButton, sbp);

        nearPairButton = subtleButton("◎   Koppel dichtbij (houd tegen bordje)", mint, Color.argb(30, 83, 226, 190));
        nearPairButton.setTextSize(13);
        nearPairButton.setOnClickListener(v -> toggleNearFieldPairing());
        LinearLayout.LayoutParams npp = params(-1, dp(42));
        npp.topMargin = dp(8);
        hero.addView(nearPairButton, npp);

        // Scan tools row 1
        LinearLayout scanTools = new LinearLayout(this);
        scanTools.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams stp = params(-1, dp(40));
        stp.topMargin = dp(9);
        hero.addView(scanTools, stp);

        autoDetectButton = subtleButton("", Color.WHITE, panelAlt);
        autoDetectButton.setTextSize(11);
        autoDetectButton.setOnClickListener(v -> toggleAutoDetect());
        scanTools.addView(autoDetectButton, new LinearLayout.LayoutParams(0, -1, 1));

        scanDurationButton = subtleButton("Scan: " + formatDuration(scanSeconds), Color.WHITE, panelAlt);
        scanDurationButton.setTextSize(11);
        scanDurationButton.setOnClickListener(v -> chooseScanDuration());
        LinearLayout.LayoutParams dtp = new LinearLayout.LayoutParams(0, -1, 1);
        dtp.leftMargin = dp(8);
        scanTools.addView(scanDurationButton, dtp);

        // Scan tools row 2
        LinearLayout scanTools2 = new LinearLayout(this);
        scanTools2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams stp2 = params(-1, dp(40));
        stp2.topMargin = dp(8);
        hero.addView(scanTools2, stp2);

        filterButton = subtleButton("", Color.WHITE, panelAlt);
        filterButton.setTextSize(11);
        filterButton.setOnClickListener(v -> cycleFilterMode());
        scanTools2.addView(filterButton, new LinearLayout.LayoutParams(0, -1, 1));

        alertButton = subtleButton("", Color.WHITE, panelAlt);
        alertButton.setTextSize(11);
        alertButton.setOnClickListener(v -> toggleNearAlert());
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, -1, 1);
        alp.leftMargin = dp(8);
        scanTools2.addView(alertButton, alp);

        // Selected beacon actions
        LinearLayout selectedActions = new LinearLayout(this);
        selectedActions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sap = params(-1, dp(40));
        sap.topMargin = dp(14);
        root.addView(selectedActions, sap);

        TextView infoButton = subtleButton("Details", mint, panel);
        infoButton.setTextSize(12);
        infoButton.setOnClickListener(v -> showSelectedDetails());
        selectedActions.addView(infoButton, new LinearLayout.LayoutParams(0, -1, 1));

        TextView renameButton = subtleButton("Hernoem", Color.WHITE, panel);
        renameButton.setTextSize(12);
        renameButton.setOnClickListener(v -> renameBeacon());
        LinearLayout.LayoutParams rnp = new LinearLayout.LayoutParams(0, -1, 1);
        rnp.leftMargin = dp(6);
        selectedActions.addView(renameButton, rnp);

        TextView shareButton = subtleButton("Deel", Color.WHITE, panel);
        shareButton.setTextSize(12);
        shareButton.setOnClickListener(v -> shareBeacon());
        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(0, -1, 1);
        shp.leftMargin = dp(6);
        selectedActions.addView(shareButton, shp);

        TextView forgetButton = subtleButton("Vergeet", Color.rgb(255, 145, 145), panel);
        forgetButton.setTextSize(12);
        forgetButton.setOnClickListener(v -> forgetBeacon());
        LinearLayout.LayoutParams fgp = new LinearLayout.LayoutParams(0, -1, 1);
        fgp.leftMargin = dp(6);
        selectedActions.addView(forgetButton, fgp);

        // Last seen location card
        TextView nearHead = text("LAATST GEZIEN (TELEFOONLOCATIE)", 11, muted, true);
        nearHead.setLetterSpacing(0.12f);
        nearHead.setPadding(0, dp(22), 0, dp(8));
        root.addView(nearHead);

        LinearLayout locCard = card();
        locCard.setOrientation(LinearLayout.VERTICAL);
        root.addView(locCard, params(-1, -2));

        lastSeen = text("Nog niet waargenomen", 15, Color.WHITE, true);
        locCard.addView(lastSeen, params(-1, -2));

        locText = text("Locatie wordt alleen lokaal op deze telefoon bewaard", 12, muted, false);
        locText.setPadding(0, dp(6), 0, 0);
        locCard.addView(locText, params(-1, -2));

        LinearLayout locationActions = new LinearLayout(this);
        LinearLayout.LayoutParams lap = params(-1, dp(38));
        lap.topMargin = dp(11);
        locCard.addView(locationActions, lap);

        TextView mapButton = subtleButton("Open kaart", Color.WHITE, panelAlt);
        mapButton.setTextSize(12);
        mapButton.setOnClickListener(v -> openSavedMap());
        locationActions.addView(mapButton, new LinearLayout.LayoutParams(0, -1, 1));

        TextView clearLocation = subtleButton("Wis locatie", muted, panelAlt);
        clearLocation.setTextSize(12);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -1, 1);
        clp.leftMargin = dp(8);
        locationActions.addView(clearLocation, clp);
        clearLocation.setOnClickListener(v -> clearSavedLocation());

        // Nearby devices list
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(22), 0, dp(8));
        root.addView(row);

        TextView devicesTitle = text("APPARATEN IN DE BUURT", 11, muted, true);
        devicesTitle.setLetterSpacing(0.12f);
        row.addView(devicesTitle, new LinearLayout.LayoutParams(0, -2, 1));

        hint = text("0 gevonden", 11, muted, false);
        row.addView(hint);

        searchBox = new EditText(this);
        searchBox.setSingleLine(true);
        searchBox.setTextSize(14);
        searchBox.setTextColor(Color.WHITE);
        searchBox.setHintTextColor(muted);
        searchBox.setHint("Zoek naam, adres, iBeacon, AltBeacon, nr…");
        searchBox.setPadding(dp(14), 0, dp(14), 0);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(panel);
        sbg.setCornerRadius(dp(14));
        searchBox.setBackground(sbg);
        root.addView(searchBox, params(-1, dp(46)));
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int before, int count) {
                searchQuery = s.toString().toLowerCase(Locale.ROOT).trim();
                updateList();
            }
            @Override public void afterTextChanged(Editable e) {}
        });

        statsText = text("Slim gesorteerd: herkende bordjes bovenaan · lang indrukken voor BLE-details.", 11, muted, false);
        statsText.setPadding(dp(3), dp(8), 0, dp(6));
        root.addView(statsText, params(-1, -2));

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list, params(-1, -2));

        TextView helpButton = subtleButton("Hoe werkt automatische herkenning & privacy?", Color.WHITE, panel);
        helpButton.setTextSize(13);
        LinearLayout.LayoutParams hbp = params(-1, dp(42));
        hbp.topMargin = dp(10);
        root.addView(helpButton, hbp);
        helpButton.setOnClickListener(v -> showHelp());

        TextView note = text(
                "Info: dit bordje heeft geen GPS. De app herkent automatisch RadBeacon/RNTENT-namen, "
                        + "Radius Networks-pakketten (0x0118), AltBeacon, iBeacon en Eddystone, en filtert "
                        + "gewone apparaten (Apple, Samsung, Windows) naar onderen. Zit er een onbekende "
                        + "beacon tussen? Gebruik ‘Koppel dichtbij’ en houd je telefoon vlak tegen het bordje.",
                12, muted, false);
        note.setPadding(dp(2), dp(14), dp(2), 0);
        root.addView(note);

        updateToolLabels();
        updateList();
    }

    private void requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 23) {
            ArrayList<String> req = new ArrayList<>();
            if (Build.VERSION.SDK_INT >= 31) {
                if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                    req.add(Manifest.permission.BLUETOOTH_SCAN);
                }
                if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                    req.add(Manifest.permission.BLUETOOTH_CONNECT);
                }
            } else if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                req.add(Manifest.permission.ACCESS_FINE_LOCATION);
            }
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                req.add(Manifest.permission.ACCESS_FINE_LOCATION);
            }
            if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                req.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            }
            if (!req.isEmpty()) {
                requestPermissions(req.toArray(new String[0]), REQ_PERMS);
            }
        }
    }

    private void updateToolLabels() {
        if (filterButton != null) {
            String label = filterMode == FILTER_BEACONS_ONLY
                    ? "Filter: Bordjes"
                    : filterMode == FILTER_HIGH_ONLY
                    ? "Filter: Zeker"
                    : "Filter: Alles (slim)";
            filterButton.setText(label);
        }
        if (autoDetectButton != null) {
            autoDetectButton.setText("Auto-zoek: " + (autoDetect ? "AAN" : "UIT"));
            autoDetectButton.setTextColor(autoDetect ? mint : muted);
        }
        if (alertButton != null) {
            alertButton.setText("Trilalarm: " + (nearAlert ? "AAN" : "UIT"));
            alertButton.setTextColor(nearAlert ? mint : muted);
        }
        if (scanDurationButton != null) {
            scanDurationButton.setText("Scan: " + formatDuration(scanSeconds));
        }
        if (nearPairButton != null) {
            nearPairButton.setText(nearPairing
                    ? "✕   Stop dichtbij koppelen"
                    : "◎   Koppel dichtbij (houd tegen bordje)");
        }
    }

    private String formatDuration(int seconds) {
        if (seconds >= 60 && seconds % 60 == 0) {
            return (seconds / 60) + " min";
        }
        return seconds + " sec";
    }

    private void cycleFilterMode() {
        filterMode = (filterMode + 1) % 3;
        prefs.edit().putInt("filterMode", filterMode).apply();
        updateToolLabels();
        updateList();
    }

    private void toggleAutoDetect() {
        autoDetect = !autoDetect;
        prefs.edit().putBoolean("autoDetect", autoDetect).apply();
        updateToolLabels();
        if (!autoDetect) {
            currentSuggestion = null;
        }
        renderBanner();
        toast(autoDetect
                ? "Automatische bordjes-herkenning staat AAN."
                : "Automatisch kiezen staat UIT (je ziet nog wel badges).");
    }

    private void chooseScanDuration() {
        final int[] values = {30, 60, 120, 300};
        String[] labels = {"30 seconden", "1 minuut", "2 minuten", "5 minuten"};
        int pick = 1;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == scanSeconds) pick = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Scanduur")
                .setSingleChoiceItems(labels, pick, (d, which) -> {
                    scanSeconds = values[which];
                    prefs.edit().putInt("scanSeconds", scanSeconds).apply();
                    updateToolLabels();
                    d.dismiss();
                    toast("Scanduur aangepast naar " + labels[which] + ".");
                })
                .setNegativeButton("Annuleren", null)
                .show();
    }

    private void toggleNearAlert() {
        nearAlert = !nearAlert;
        prefs.edit().putBoolean("nearAlert", nearAlert).apply();
        updateToolLabels();
        toast(nearAlert
                ? "Trilalarm actief bij sterk signaal (≥ " + BeaconDetector.NEAR_ALERT_RSSI_THRESHOLD + " dBm)."
                : "Trilalarm uit.");
    }

    private void vibrateOnce(long ms) {
        try {
            Vibrator vib = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vib != null && vib.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= 26) {
                    vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    vib.vibrate(ms);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void vibrateNearIfClose() {
        if (!nearAlert) return;
        if (targetRssi < BeaconDetector.NEAR_ALERT_RSSI_THRESHOLD) return;
        long now = System.currentTimeMillis();
        if (now - lastAlertAt < 15_000L) return;
        vibrateOnce(180L);
        lastAlertAt = now;
    }

    private void toggleScan() {
        if (scanning) {
            stopScan();
        } else {
            startScan(false);
        }
    }

    private void toggleNearFieldPairing() {
        if (nearPairing) {
            nearPairing = false;
            updateToolLabels();
            renderBanner();
            toast("Dichtbij koppelen geannuleerd.");
            return;
        }
        nearPairing = true;
        nearPairStartedAt = System.currentTimeMillis();
        currentSuggestion = null;
        targetWasAutoSelected = false;
        autoSelectedNote = "";
        updateToolLabels();
        if (!scanning) {
            if (!startScan(true)) {
                nearPairing = false;
                updateToolLabels();
                return;
            }
        } else {
            beacons.clear();
            updateList();
        }
        renderBanner();
        toast("Houd je telefoon vlak tegen het tafelbordje…");
    }

    private boolean startScan(boolean keepNearPairing) {
        if (adapter == null) {
            toast("Bluetooth niet beschikbaar.");
            return false;
        }
        if (Build.VERSION.SDK_INT >= 31
                && (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)) {
            requestPermissionsIfNeeded();
            toast("Geef Bluetooth-toestemming om te zoeken.");
            return false;
        }
        try {
            if (!adapter.isEnabled()) {
                toast("Zet Bluetooth aan en probeer opnieuw.");
                return false;
            }
        } catch (SecurityException e) {
            requestPermissionsIfNeeded();
            toast("Bluetooth-toestemming ontbreekt.");
            return false;
        }
        if (Build.VERSION.SDK_INT < 31
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissionsIfNeeded();
            toast("Geef locatietoestemming voor Bluetooth-scan.");
            return false;
        }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            toast("Bluetooth-scanner niet beschikbaar.");
            return false;
        }

        handler.removeCallbacks(stopScanRunnable);
        handler.removeCallbacks(uiTickRunnable);

        beacons.clear();
        ignoredAutoAddresses.clear();
        currentSuggestion = null;
        if (!keepNearPairing) {
            nearPairing = false;
        }
        targetSeenAt = 0L;
        targetRssi = -100;
        scanStartedAt = System.currentTimeMillis();
        updateList();

        try {
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();
            scanner.startScan(null, settings, callback);
            scanning = true;
            scanButton.setText("■   Stop zoeken");
            updateToolLabels();
            renderTarget();
            renderBanner();
            handler.postDelayed(stopScanRunnable, scanSeconds * 1000L);
            handler.postDelayed(uiTickRunnable, 1000L);
            return true;
        } catch (SecurityException e) {
            toast("Bluetooth-toestemming ontbreekt.");
            return false;
        } catch (Exception e) {
            // Fallback to default scan settings on devices with quirky BLE stacks
            try {
                scanner.startScan(callback);
                scanning = true;
                scanButton.setText("■   Stop zoeken");
                updateToolLabels();
                renderTarget();
                renderBanner();
                handler.postDelayed(stopScanRunnable, scanSeconds * 1000L);
                handler.postDelayed(uiTickRunnable, 1000L);
                return true;
            } catch (Exception ex) {
                toast("Kan Bluetooth-scan niet starten.");
                return false;
            }
        }
    }

    private void stopScan() {
        handler.removeCallbacks(stopScanRunnable);
        handler.removeCallbacks(uiTickRunnable);
        handler.removeCallbacks(listRefreshRunnable);
        listRenderPending = false;
        try {
            if (scanner != null && scanning) {
                scanner.stopScan(callback);
            }
        } catch (Exception ignored) {
        }
        scanning = false;
        nearPairing = false;
        if (scanButton != null) {
            scanButton.setText("⌕   Start zoeken");
        }
        updateToolLabels();
        renderTarget();
        renderBanner();
        updateList();
    }

    private final ScanCallback callback = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult result) {
            RawAdvertisement adv = extractRawAdvertisement(result);
            if (adv == null) return;
            runOnUiThread(() -> handleAdvertisement(adv));
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            if (results == null || results.isEmpty()) return;
            final List<RawAdvertisement> batch = new ArrayList<>(results.size());
            for (ScanResult r : results) {
                RawAdvertisement adv = extractRawAdvertisement(r);
                if (adv != null) batch.add(adv);
            }
            if (!batch.isEmpty()) {
                runOnUiThread(() -> {
                    for (RawAdvertisement adv : batch) {
                        handleAdvertisement(adv);
                    }
                });
            }
        }

        @Override
        public void onScanFailed(int error) {
            runOnUiThread(() -> {
                stopScan();
                toast("Bluetooth-scan mislukt (code " + error + ").");
            });
        }
    };

    private RawAdvertisement extractRawAdvertisement(ScanResult result) {
        if (result == null || result.getDevice() == null) return null;
        String addr = result.getDevice().getAddress();
        if (addr == null || addr.isEmpty()) return null;

        ScanRecord record = result.getScanRecord();
        String name = record != null ? record.getDeviceName() : null;
        if (name == null || name.trim().isEmpty()) {
            try {
                name = result.getDevice().getName();
            } catch (SecurityException ignored) {
            }
        }

        Map<Integer, byte[]> mfgMap = new LinkedHashMap<>();
        Map<String, byte[]> svcDataMap = new LinkedHashMap<>();
        List<String> svcUuids = new ArrayList<>();
        Integer txPower = null;

        if (record != null) {
            SparseArray<byte[]> sparse = record.getManufacturerSpecificData();
            if (sparse != null) {
                for (int i = 0; i < sparse.size(); i++) {
                    byte[] val = sparse.valueAt(i);
                    if (val != null) {
                        mfgMap.put(sparse.keyAt(i), val);
                    }
                }
            }
            Map<ParcelUuid, byte[]> sData = record.getServiceData();
            if (sData != null) {
                for (Map.Entry<ParcelUuid, byte[]> e : sData.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        svcDataMap.put(e.getKey().getUuid().toString(), e.getValue());
                    }
                }
            }
            List<ParcelUuid> uuids = record.getServiceUuids();
            if (uuids != null) {
                for (ParcelUuid u : uuids) {
                    if (u != null) {
                        svcUuids.add(u.getUuid().toString());
                    }
                }
            }
            int tx = record.getTxPowerLevel();
            if (tx != Integer.MIN_VALUE) {
                txPower = tx;
            }
        }

        Boolean connectable = null;
        if (Build.VERSION.SDK_INT >= 26) {
            connectable = result.isConnectable();
        }

        return new RawAdvertisement(
                addr,
                name,
                result.getRssi(),
                System.currentTimeMillis(),
                connectable,
                txPower,
                mfgMap,
                svcDataMap,
                svcUuids);
    }

    private void handleAdvertisement(RawAdvertisement adv) {
        long now = adv.timestampMs;
        BeaconRecord existing = beacons.get(adv.address);
        BeaconRecord rec = BeaconDetector.merge(existing, adv);
        beacons.put(rec.address, rec);

        // If target beacon rotated its Bluetooth MAC address, re-link via stable beacon ID
        if (!targetAddress.isEmpty()
                && !rec.address.equalsIgnoreCase(targetAddress)
                && !targetFingerprint.isEmpty()
                && targetFingerprint.equals(rec.fingerprint)) {
            targetAddress = rec.address;
            targetName = rec.displayName;
            prefs.edit()
                    .putString("target", targetAddress)
                    .putString("name", targetName)
                    .apply();
            if (!targetAlias.isEmpty()) {
                prefs.edit().putString("alias_" + targetAddress, targetAlias).apply();
            }
            toast("Bordje gevolgd na nieuw Bluetooth-adres (" + shortAddress(targetAddress) + ").");
        }

        if (rec.address.equalsIgnoreCase(targetAddress)) {
            targetSeenAt = now;
            targetRssi = rec.smoothedRssi;
            if (!rec.displayName.equals("Onbekend BLE-apparaat")) {
                targetName = rec.displayName;
            }
            if (!rec.fingerprint.isEmpty() && !rec.fingerprint.equals(targetFingerprint)) {
                targetFingerprint = rec.fingerprint;
                prefs.edit().putString("fingerprint", targetFingerprint).apply();
            }
            rssiHistory.add(targetRssi);
            if (rssiHistory.size() > 30) {
                rssiHistory.remove(0);
            }
            if (signalGraph != null) {
                signalGraph.invalidate();
            }
            renderTarget();
            vibrateNearIfClose();
            if (now - lastLocationRequest > 60_000L) {
                lastLocationRequest = now;
                savePhoneLocation();
            }
        }

        if (nearPairing) {
            evaluateNearFieldStep(now - nearPairStartedAt);
        } else {
            evaluateAutoDetection(now);
        }

        scheduleListUpdate();
    }

    private boolean pruneStaleBeacons(long now) {
        boolean removed = false;
        for (String key : new ArrayList<>(beacons.keySet())) {
            BeaconRecord item = beacons.get(key);
            if (item != null && now - item.lastSeen > STALE_DEVICE_MS) {
                beacons.remove(key);
                removed = true;
                if (currentSuggestion != null && key.equals(currentSuggestion.address)) {
                    currentSuggestion = null;
                }
            }
        }
        return removed;
    }

    private void scheduleListUpdate() {
        long now = System.currentTimeMillis();
        long since = now - lastListRenderAt;
        if (since >= LIST_THROTTLE_MS) {
            handler.removeCallbacks(listRefreshRunnable);
            listRenderPending = false;
            lastListRenderAt = now;
            updateList();
        } else if (!listRenderPending) {
            listRenderPending = true;
            handler.postDelayed(listRefreshRunnable, LIST_THROTTLE_MS - since);
        }
    }

    private void evaluateAutoDetection(long now) {
        if (!autoDetect || !targetAddress.isEmpty() || nearPairing) return;
        AutoMatchResult match = BeaconDetector.evaluateAutoMatch(
                beacons.values(),
                now - scanStartedAt,
                ignoredAutoAddresses);
        if (match == null) {
            if (currentSuggestion != null) {
                currentSuggestion = null;
                renderBanner();
            }
            return;
        }
        if (match.autoSelect) {
            selectBeacon(match.record, true, match.explanation);
            vibrateOnce(90L);
            toast(match.explanation);
        } else {
            currentSuggestion = match.record;
            renderBanner();
        }
    }

    private void evaluateNearFieldStep(long elapsedMs) {
        AutoMatchResult match = BeaconDetector.evaluateNearFieldPair(beacons.values(), elapsedMs, false);
        if (match != null && match.autoSelect) {
            nearPairing = false;
            updateToolLabels();
            selectBeacon(match.record, true, match.explanation + " · " + match.record.displayName);
            vibrateOnce(140L);
            toast("Bordje gekoppeld: " + match.record.displayName);
        } else {
            renderBanner();
        }
    }

    private void finishNearFieldPairing() {
        nearPairing = false;
        updateToolLabels();
        AutoMatchResult match = BeaconDetector.evaluateNearFieldPair(
                beacons.values(), NEAR_PAIR_DURATION_MS, true);
        if (match != null) {
            if (match.autoSelect) {
                selectBeacon(match.record, true, match.explanation);
                vibrateOnce(140L);
                toast("Bordje gekoppeld: " + match.record.displayName);
            } else {
                currentSuggestion = match.record;
                renderBanner();
                toast("Sterkste signaal gevonden — tik om te bevestigen.");
            }
        } else {
            renderBanner();
            toast("Geen bordje vlakbij gevonden. Houd de telefoon dichterbij en probeer opnieuw.");
        }
    }

    private void selectBeacon(BeaconRecord b, boolean wasAuto, String note) {
        targetAddress = b.address;
        targetName = b.displayName;
        targetAlias = prefs.getString("alias_" + targetAddress, "");
        targetFingerprint = b.fingerprint;
        targetRssi = b.smoothedRssi;
        targetSeenAt = b.lastSeen;
        targetWasAutoSelected = wasAuto;
        autoSelectedNote = note == null ? "" : note;
        currentSuggestion = null;

        rssiHistory.clear();
        rssiHistory.add(targetRssi);
        if (signalGraph != null) {
            signalGraph.invalidate();
        }

        prefs.edit()
                .putString("target", targetAddress)
                .putString("name", targetName)
                .putString("alias", targetAlias)
                .putString("fingerprint", targetFingerprint)
                .apply();

        renderTarget();
        renderBanner();
        updateList();
    }

    private void renderBanner() {
        if (bannerCard == null) return;

        if (nearPairing) {
            long elapsed = System.currentTimeMillis() - nearPairStartedAt;
            long remainingSec = Math.max(1L, (NEAR_PAIR_DURATION_MS - elapsed + 999L) / 1000L);
            AutoMatchResult preview = BeaconDetector.evaluateNearFieldPair(beacons.values(), elapsed, false);
            styleBanner(mint, Color.argb(28, 83, 226, 190));
            bannerTitle.setText("◎  Houd telefoon tegen het bordje (" + remainingSec + "s)");
            bannerTitle.setTextColor(mint);
            if (preview != null) {
                bannerSub.setText("Dichtstbij nu: " + preview.record.displayName
                        + " (" + preview.record.smoothedRssi + " dBm · "
                        + preview.record.hits + "×) — min. "
                        + BeaconDetector.NEAR_PAIR_RSSI_THRESHOLD + " dBm nodig.");
                bannerPrimaryBtn.setVisibility(View.VISIBLE);
                bannerPrimaryBtn.setText("Kies deze nu");
                final BeaconRecord pick = preview.record;
                bannerPrimaryBtn.setOnClickListener(v -> {
                    nearPairing = false;
                    updateToolLabels();
                    selectBeacon(pick, false, "");
                    toast("Bordje gekozen: " + pick.displayName);
                });
            } else {
                bannerSub.setText("Nog geen signaal dichtbij ontvangen. Houd je telefoon binnen ~15 cm.");
                bannerPrimaryBtn.setVisibility(View.GONE);
            }
            bannerSecondaryBtn.setText("Annuleer");
            bannerSecondaryBtn.setOnClickListener(v -> toggleNearFieldPairing());
            bannerCard.setVisibility(View.VISIBLE);
            return;
        }

        if (targetWasAutoSelected && !targetAddress.isEmpty()) {
            BeaconRecord active = beacons.get(targetAddress);
            styleBanner(mint, Color.argb(24, 83, 226, 190));
            bannerTitle.setText("✓  " + (autoSelectedNote.isEmpty() ? "Bordje automatisch herkend" : autoSelectedNote));
            bannerTitle.setTextColor(mint);
            String reason = (active != null && !active.reasons.isEmpty())
                    ? active.reasons.get(0) + (active.shortSummary.isEmpty() ? "" : " · " + active.shortSummary)
                    : "Niet jouw bordje? Tik op ‘Andere kiezen’.";
            bannerSub.setText(reason);
            bannerPrimaryBtn.setVisibility(View.VISIBLE);
            bannerPrimaryBtn.setText("Klopt ✓");
            bannerPrimaryBtn.setOnClickListener(v -> {
                targetWasAutoSelected = false;
                autoSelectedNote = "";
                renderBanner();
            });
            bannerSecondaryBtn.setText("Andere kiezen");
            bannerSecondaryBtn.setOnClickListener(v -> {
                ignoredAutoAddresses.add(targetAddress);
                clearTargetSelectionOnly();
                toast("Overgeslagen — kies een ander bordje uit de lijst.");
                if (scroll != null && searchBox != null) {
                    scroll.post(() -> scroll.smoothScrollTo(0, searchBox.getTop() - dp(24)));
                }
            });
            bannerCard.setVisibility(View.VISIBLE);
            return;
        }

        if (currentSuggestion != null && targetAddress.isEmpty()) {
            final BeaconRecord sug = currentSuggestion;
            boolean isHigh = sug.tier == ConfidenceTier.HIGH;
            int color = isHigh ? mint : amber;
            styleBanner(color, isHigh ? Color.argb(24, 83, 226, 190) : Color.argb(24, 255, 193, 94));
            bannerTitle.setText((isHigh ? "Bordje herkend: " : "Mogelijk bordje: ")
                    + sug.displayName + " (" + sug.confidence + "%)");
            bannerTitle.setTextColor(color);
            String extra = sug.shortSummary.isEmpty()
                    ? (sug.reasons.isEmpty() ? sug.address : sug.reasons.get(0))
                    : sug.shortSummary;
            bannerSub.setText(extra + " · " + sug.smoothedRssi + " dBm");
            bannerPrimaryBtn.setVisibility(View.VISIBLE);
            bannerPrimaryBtn.setText("Kies dit bordje");
            bannerPrimaryBtn.setOnClickListener(v -> {
                selectBeacon(sug, false, "");
                toast("Bordje geselecteerd: " + sug.displayName);
            });
            bannerSecondaryBtn.setText("Negeer");
            bannerSecondaryBtn.setOnClickListener(v -> {
                ignoredAutoAddresses.add(sug.address);
                currentSuggestion = null;
                renderBanner();
            });
            bannerCard.setVisibility(View.VISIBLE);
            return;
        }

        bannerCard.setVisibility(View.GONE);
    }

    private void styleBanner(int strokeColor, int fillColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setStroke(dp(1), Color.argb(120, Color.red(strokeColor), Color.green(strokeColor), Color.blue(strokeColor)));
        d.setCornerRadius(dp(14));
        bannerCard.setBackground(d);
    }

    private void renderTarget() {
        if (selectedTitle == null) return;
        boolean has = !targetAddress.isEmpty();
        BeaconRecord live = has ? beacons.get(targetAddress) : null;

        if (!has) {
            stylePill(selectedBadge,
                    scanning ? "AUTO-DETECTIE ACTIEF" : "GEEN SELECTIE",
                    scanning ? mint : muted,
                    scanning ? Color.argb(35, 83, 226, 190) : Color.argb(35, 161, 172, 197));
            selectedTitle.setText(scanning ? "Zoeken naar je bordje…" : "Nog geen bordje gekozen");
            selectedMeta.setText(scanning
                    ? (autoDetect
                    ? "Herkent automatisch RNTENT, Radius 0x0118, AltBeacon, iBeacon & Eddystone"
                    : "Tik hieronder op een apparaat om te kiezen")
                    : "Start een scan of gebruik ‘Koppel dichtbij’");
            signalValue.setText("— dBm");
            signalValue.setTextColor(muted);
            signalLabel.setText("Bluetooth LE nabijheidsradar");
            radar.setStrength(-100, false);
        } else {
            String title = !targetAlias.isEmpty()
                    ? targetAlias
                    : (live != null ? live.displayName : (targetName.isEmpty() ? shortAddress(targetAddress) : targetName));
            selectedTitle.setText(title);

            if (live != null) {
                int pillColor = live.tier == ConfidenceTier.HIGH ? mint
                        : (live.tier == ConfidenceTier.MEDIUM ? amber : muted);
                stylePill(selectedBadge, live.tierBadgeText(), pillColor,
                        Color.argb(35, Color.red(pillColor), Color.green(pillColor), Color.blue(pillColor)));
                selectedMeta.setText(!live.shortSummary.isEmpty()
                        ? live.shortSummary
                        : (!live.reasons.isEmpty() ? live.reasons.get(0) : targetAddress));
            } else {
                stylePill(selectedBadge, "OPGESLAGEN BORDJE", accent, Color.argb(40, 126, 107, 255));
                selectedMeta.setText(shortAddress(targetAddress)
                        + (targetFingerprint.isEmpty() ? "" : " · beacon-ID opgeslagen"));
            }

            boolean stale = targetSeenAt > 0L && (System.currentTimeMillis() - targetSeenAt > TARGET_STALE_MS);
            if (targetRssi <= -100) {
                signalValue.setText("— dBm");
                signalValue.setTextColor(muted);
                signalLabel.setText(scanning ? "Wachten op signaal · " + shortAddress(targetAddress)
                        : "Start zoeken om live signaal te zien · " + shortAddress(targetAddress));
                radar.setStrength(-100, false);
            } else {
                signalValue.setText(targetRssi + " dBm");
                signalValue.setTextColor(stale ? muted : (targetRssi > -58 ? mint : Color.WHITE));
                String proximity = targetRssi > -55 ? "Heel dichtbij"
                        : targetRssi > -68 ? "Dichtbij"
                        : targetRssi > -82 ? "Verder weg"
                        : "Zwak signaal";
                if (stale) {
                    proximity = "Niet meer gezien · " + proximity;
                }
                String distText = (live != null && !Double.isNaN(live.estimatedMeters))
                        ? String.format(Locale.getDefault(), " · ~%.1f m*", live.estimatedMeters)
                        : "";
                signalLabel.setText(proximity + distText + " · " + shortAddress(targetAddress));
                radar.setStrength(targetRssi, !stale && targetRssi > -58);
            }
        }

        lastSeen.setText(savedLocation.isEmpty() ? "Nog niet waargenomen" : savedLocation);
    }

    private void updateList() {
        if (list == null) return;
        list.removeAllViews();

        int highCount = 0;
        int medCount = 0;
        ArrayList<BeaconRecord> visible = new ArrayList<>();

        for (BeaconRecord b : beacons.values()) {
            if (b.tier == ConfidenceTier.HIGH) highCount++;
            else if (b.tier == ConfidenceTier.MEDIUM) medCount++;

            if (filterMode == FILTER_BEACONS_ONLY && b.tier == ConfidenceTier.LOW) continue;
            if (filterMode == FILTER_HIGH_ONLY && b.tier != ConfidenceTier.HIGH) continue;

            if (!searchQuery.isEmpty()) {
                String hay = (b.displayName + " " + b.rawName + " " + b.address + " "
                        + b.shortSummary + " " + b.consumerLabel + " " + b.beaconUuid + " "
                        + b.tentNumberHint).toLowerCase(Locale.ROOT);
                if (!hay.contains(searchQuery)) continue;
            }
            visible.add(b);
        }

        Collections.sort(visible, BeaconDetector.SMART_COMPARATOR);

        int beaconTotal = highCount + medCount;
        if (hint != null) {
            hint.setText(beaconTotal > 0
                    ? beaconTotal + " bordje(s) · " + visible.size() + " getoond"
                    : visible.size() + " gevonden");
        }
        if (statsText != null) {
            statsText.setText(beacons.isEmpty()
                    ? "Slim gesorteerd: herkende bordjes bovenaan · lang indrukken voor BLE-details."
                    : highCount + " zeker · " + medCount + " mogelijk · " + beacons.size()
                    + " totaal · tik = kies · lang = details");
        }

        if (visible.isEmpty()) {
            String msg;
            if (beacons.isEmpty()) {
                msg = scanning ? "Nog geen Bluetooth-apparaten gevonden…" : "Start een scan om apparaten te zien.";
            } else if (filterMode != FILTER_ALL_SMART) {
                msg = "Geen herkende bordjes met dit filter. Tik op ‘Filter’ voor alle " + beacons.size()
                        + " apparaten, of gebruik ‘Koppel dichtbij’.";
            } else {
                msg = "Geen resultaten. Pas je zoektekst aan.";
            }
            TextView empty = text(msg, 13, muted, false);
            empty.setPadding(dp(4), dp(14), dp(4), dp(14));
            list.addView(empty);
            return;
        }

        int shown = 0;
        for (BeaconRecord b : visible) {
            if (shown++ >= 35) break;
            boolean isSelected = b.address.equalsIgnoreCase(targetAddress);
            LinearLayout item = card();
            if (isSelected) {
                GradientDrawable sel = new GradientDrawable();
                sel.setColor(Color.rgb(30, 44, 70));
                sel.setStroke(dp(2), mint);
                sel.setCornerRadius(dp(18));
                item.setBackground(sel);
            } else if (b.tier == ConfidenceTier.HIGH) {
                GradientDrawable hi = new GradientDrawable();
                hi.setColor(panel);
                hi.setStroke(dp(1), Color.argb(120, 83, 226, 190));
                hi.setCornerRadius(dp(18));
                item.setBackground(hi);
            }
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(14), dp(12), dp(14), dp(12));
            LinearLayout.LayoutParams ip = params(-1, -2);
            ip.bottomMargin = dp(8);
            list.addView(item, ip);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            item.addView(col, new LinearLayout.LayoutParams(0, -2, 1));

            // Top row: badge pill
            LinearLayout badgeRow = new LinearLayout(this);
            badgeRow.setOrientation(LinearLayout.HORIZONTAL);
            badgeRow.setGravity(Gravity.CENTER_VERTICAL);
            int bColor = b.tier == ConfidenceTier.HIGH ? mint
                    : (b.tier == ConfidenceTier.MEDIUM ? amber : muted);
            TextView badge = pill(
                    isSelected ? "★ GEKOZEN · " + b.tierBadgeText() : b.tierBadgeText(),
                    isSelected ? mint : bColor,
                    Color.argb(32, Color.red(isSelected ? mint : bColor),
                            Color.green(isSelected ? mint : bColor),
                            Color.blue(isSelected ? mint : bColor)));
            badge.setTextSize(9);
            badgeRow.addView(badge);
            col.addView(badgeRow, params(-1, -2));

            String savedAlias = prefs.getString("alias_" + b.address, "");
            String visibleName = !savedAlias.isEmpty() ? savedAlias : b.displayName;
            TextView nameTv = text(visibleName, 14, b.isLikelyConsumerOnly() ? muted : Color.WHITE, true);
            nameTv.setPadding(0, dp(5), dp(8), 0);
            col.addView(nameTv, params(-1, -2));

            if (!b.shortSummary.isEmpty()) {
                TextView sumTv = text(b.shortSummary, 11, b.tier == ConfidenceTier.HIGH ? mint : muted, false);
                sumTv.setPadding(0, dp(2), dp(8), 0);
                col.addView(sumTv, params(-1, -2));
            }

            TextView addrTv = text(b.address + "  ·  " + b.hits + "×", 10, Color.argb(180, 161, 172, 197), false);
            addrTv.setPadding(0, dp(2), dp(8), 0);
            col.addView(addrTv, params(-1, -2));

            // Right column: RSSI + rough meters
            LinearLayout rightCol = new LinearLayout(this);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            int rssiColor = b.smoothedRssi > -58 ? mint
                    : (b.tier == ConfidenceTier.MEDIUM ? amber : Color.WHITE);
            if (b.isLikelyConsumerOnly()) rssiColor = muted;
            TextView rTv = text(b.smoothedRssi + " dBm", 14, rssiColor, true);
            rightCol.addView(rTv);
            if (!Double.isNaN(b.estimatedMeters)) {
                TextView mTv = text(String.format(Locale.getDefault(), "~%.1f m", b.estimatedMeters), 10, muted, false);
                rightCol.addView(mTv);
            }
            item.addView(rightCol);

            item.setOnClickListener(v -> {
                nearPairing = false;
                updateToolLabels();
                selectBeacon(b, false, "");
                toast("Bordje geselecteerd: " + visibleName);
            });
            item.setOnLongClickListener(v -> {
                showBeaconDetails(b);
                return true;
            });
        }
    }

    private void showSelectedDetails() {
        if (targetAddress.isEmpty()) {
            toast("Kies eerst een bordje of houd een apparaat in de lijst lang ingedrukt.");
            return;
        }
        BeaconRecord live = beacons.get(targetAddress);
        if (live != null) {
            showBeaconDetails(live);
        } else {
            String msg = "Naam: " + (targetAlias.isEmpty() ? targetName : targetAlias)
                    + "\nAdres: " + targetAddress
                    + (targetFingerprint.isEmpty() ? "" : "\nBeacon-ID: " + targetFingerprint)
                    + "\n\nStart een scan om live BLE-pakketgegevens van dit bordje te bekijken.";
            new AlertDialog.Builder(this)
                    .setTitle("Opgeslagen bordje")
                    .setMessage(msg)
                    .setPositiveButton("Sluiten", null)
                    .show();
        }
    }

    private void showBeaconDetails(BeaconRecord b) {
        final String report = buildDebugReport(b);
        TextView tv = new TextView(this);
        tv.setText(report);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(dp(20), dp(14), dp(20), dp(8));
        tv.setTextIsSelectable(true);

        ScrollView sv = new ScrollView(this);
        sv.addView(tv);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(b.displayName)
                .setView(sv)
                .setPositiveButton("Sluiten", null)
                .setNeutralButton("Kopieer info", (d, w) -> {
                    copyToClipboard("Tent Finder BLE-info", report);
                    toast("BLE-gegevens gekopieerd.");
                });

        if (!b.address.equalsIgnoreCase(targetAddress)) {
            builder.setNegativeButton("Kies dit bordje", (d, w) -> {
                selectBeacon(b, false, "");
                toast("Bordje geselecteerd: " + b.displayName);
            });
        }
        builder.show();
    }

    private String buildDebugReport(BeaconRecord b) {
        StringBuilder sb = new StringBuilder();
        sb.append("Weergavenaam: ").append(b.displayName).append('\n');
        if (!b.rawName.isEmpty()) sb.append("BLE-naam:     ").append(b.rawName).append('\n');
        sb.append("Adres (MAC):  ").append(b.address).append('\n');
        sb.append("Matchscore:   ").append(b.confidence).append("% (").append(b.tierBadgeText()).append(")\n");
        sb.append("Signaal:      ").append(b.smoothedRssi).append(" dBm (piek ")
                .append(b.peakRssi).append(" dBm, ").append(b.hits).append("× gezien)\n");
        if (!Double.isNaN(b.estimatedMeters)) {
            sb.append(String.format(Locale.getDefault(), "Afstand*:     ~%.1f m (ruwe RSSI-schatting)\n", b.estimatedMeters));
        }
        if (b.connectable != null) {
            sb.append("Verbindbaar:  ").append(b.connectable ? "Ja" : "Nee (beacon)").append('\n');
        }
        String proto = b.protocolsLabel();
        if (!proto.isEmpty()) sb.append("Protocollen:  ").append(proto).append('\n');
        if (!b.beaconUuid.isEmpty()) sb.append("UUID:         ").append(b.beaconUuid).append('\n');
        if (b.major >= 0) sb.append("Major/Minor:  ").append(b.major).append(" / ").append(b.minor).append('\n');
        if (b.calibratedTxPower1m != null) sb.append("TxPower @1m:  ").append(b.calibratedTxPower1m).append(" dBm\n");
        if (b.mfgReserved != null) sb.append("Mfg reserved: 0x").append(String.format(Locale.ROOT, "%02X", b.mfgReserved)).append('\n');
        if (!b.eddystoneNamespace.isEmpty()) sb.append("ES Namespace: ").append(b.eddystoneNamespace).append('\n');
        if (!b.eddystoneInstance.isEmpty()) sb.append("ES Instance:  ").append(b.eddystoneInstance).append('\n');
        if (!b.eddystoneUrl.isEmpty()) sb.append("ES URL:       ").append(b.eddystoneUrl).append('\n');
        if (b.batteryMv > 0) sb.append(String.format(Locale.ROOT, "Batterij:     %d mV (%.2f V)\n", b.batteryMv, b.batteryMv / 1000.0));
        if (!Double.isNaN(b.temperatureC)) sb.append(String.format(Locale.ROOT, "Temperatuur:  %.1f °C\n", b.temperatureC));
        if (b.tlmUptimeSec >= 0) sb.append("Uptime:       ").append(b.tlmUptimeSec).append(" s\n");
        if (!b.rawMfgHex.isEmpty()) sb.append("Mfg data:     ").append(b.rawMfgHex).append('\n');
        if (!b.primaryServiceHex.isEmpty()) sb.append("Service data: ").append(b.primaryServiceHex).append('\n');
        sb.append("\nRedenen:\n");
        for (String r : b.reasons) {
            sb.append("• ").append(r).append('\n');
        }
        return sb.toString().trim();
    }

    private void copyToClipboard(String label, String content) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, content));
            }
        } catch (Exception ignored) {
        }
    }

    private void openSavedMap() {
        if (!prefs.contains("lat") || !prefs.contains("lon")) {
            toast("Er is nog geen locatie opgeslagen.");
            return;
        }
        try {
            double lat = Double.parseDouble(prefs.getString("lat", "0"));
            double lon = Double.parseDouble(prefs.getString("lon", "0"));
            Uri uri = Uri.parse("geo:" + lat + "," + lon + "?q=" + lat + "," + lon + "(Laatst gezien)");
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception e) {
            toast("Geen kaart-app gevonden of ongeldige locatie.");
        }
    }

    private void clearSavedLocation() {
        savedLocation = "";
        prefs.edit().remove("location").remove("lat").remove("lon").apply();
        lastSeen.setText("Nog niet waargenomen");
        locText.setText("Opgeslagen telefoonlocatie gewist");
        toast("Locatie van deze telefoon gewist.");
    }

    private void renameBeacon() {
        if (targetAddress.isEmpty()) {
            toast("Kies eerst een bordje uit de lijst.");
            return;
        }
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(targetAlias.isEmpty() ? targetName : targetAlias);
        input.setSelection(input.length());
        new AlertDialog.Builder(this)
                .setTitle("Eigen naam voor dit bordje")
                .setMessage("Alleen lokaal op deze telefoon.")
                .setView(input)
                .setNegativeButton("Annuleren", null)
                .setPositiveButton("Bewaar", (d, w) -> {
                    targetAlias = input.getText().toString().trim();
                    prefs.edit()
                            .putString("alias_" + targetAddress, targetAlias)
                            .putString("alias", targetAlias)
                            .apply();
                    renderTarget();
                    updateList();
                })
                .show();
    }

    private void shareBeacon() {
        if (targetAddress.isEmpty()) {
            toast("Kies eerst een bordje.");
            return;
        }
        BeaconRecord live = beacons.get(targetAddress);
        StringBuilder sb = new StringBuilder();
        sb.append("Tent Finder\n");
        sb.append(targetAlias.isEmpty() ? targetName : targetAlias).append('\n');
        sb.append("Adres: ").append(targetAddress).append('\n');
        sb.append("Signaal: ").append(targetRssi <= -100 ? "niet live" : targetRssi + " dBm").append('\n');
        if (live != null) {
            if (!live.protocolsLabel().isEmpty()) {
                sb.append("Protocol: ").append(live.protocolsLabel()).append('\n');
            }
            if (!live.beaconUuid.isEmpty()) {
                sb.append("UUID: ").append(live.beaconUuid)
                        .append(" (").append(live.major).append('/').append(live.minor).append(")\n");
            }
            if (!live.rawMfgHex.isEmpty()) {
                sb.append("Mfg hex: ").append(live.rawMfgHex).append('\n');
            }
        }
        sb.append(savedLocation.isEmpty()
                ? "Geen telefoonlocatie opgeslagen.\n"
                : "Laatst opgeslagen telefoonlocatie: " + savedLocation + "\n");
        sb.append("Let op: locatie is van de telefoon, niet van de beacon.");

        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, sb.toString());
        startActivity(Intent.createChooser(send, "Deel beaconinformatie"));
    }

    private void clearTargetSelectionOnly() {
        prefs.edit()
                .remove("target")
                .remove("name")
                .remove("alias")
                .remove("fingerprint")
                .apply();
        targetAddress = "";
        targetName = "";
        targetAlias = "";
        targetFingerprint = "";
        targetRssi = -100;
        targetSeenAt = 0L;
        targetWasAutoSelected = false;
        autoSelectedNote = "";
        rssiHistory.clear();
        if (signalGraph != null) signalGraph.invalidate();
        renderTarget();
        renderBanner();
        updateList();
    }

    private void forgetBeacon() {
        if (targetAddress.isEmpty()) {
            toast("Er is geen bordje gekozen.");
            return;
        }
        final String oldAddr = targetAddress;
        new AlertDialog.Builder(this)
                .setTitle("Bordje vergeten?")
                .setMessage("De selectie en eigen naam worden verwijderd. De opgeslagen telefoonlocatie blijft staan.")
                .setNegativeButton("Annuleren", null)
                .setPositiveButton("Vergeet", (d, w) -> {
                    prefs.edit().remove("alias_" + oldAddr).apply();
                    ignoredAutoAddresses.add(oldAddr);
                    clearTargetSelectionOnly();
                    toast("Bordje niet meer geselecteerd.");
                })
                .show();
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Slimme herkenning & privacy")
                .setMessage(
                        "• Automatische herkenning: de app leest echte BLE-advertisements uit — ook als een bordje geen naam uitzendt!\n"
                                + "• Zeker bordje (groen, ≥70%): naam zoals RNTENT / RadBeacon / RBT-008 / Flybuy, fabrikantcode Radius Networks (0x0118), of standaard Radius-UUID. Wordt automatisch gekozen als ‘Auto-zoek’ aan staat.\n"
                                + "• Mogelijk bordje (oranje, 40–69%): AltBeacon, iBeacon of Eddystone (UID/URL/TLM incl. batterij & temperatuur). Verschijnt bovenaan als voorstel (of wordt gekozen als er maar één heel dichtbij is).\n"
                                + "• Gewone apparaten (Apple AirPods/iPhone, Samsung, Windows, Google, TV's) krijgen een label en worden naar onderen geschoven.\n"
                                + "• Koppel dichtbij: zendt jouw bordje een heel eigen/onbekend signaal uit? Tik op ‘Koppel dichtbij’ en houd je telefoon ~15 cm tegen het bordje aan.\n"
                                + "• Details: houd een apparaat in de lijst lang ingedrukt (of tik op ‘Details’) om UUID, Major/Minor, batterij en ruwe hex te zien.\n"
                                + "• Trilalarm: trilt maximaal eens per 15 sec zodra het bordje sterk binnenkomt (≥ "
                                + BeaconDetector.NEAR_ALERT_RSSI_THRESHOLD + " dBm).\n"
                                + "• *Afstand is altijd een ruwe RSSI-schatting: muren en lichamen beïnvloeden het signaal sterk.\n"
                                + "• Privacy: alles blijft 100% lokaal op je telefoon; geen account, server of cloud.")
                .setPositiveButton("Begrepen", null)
                .show();
    }

    private void savePhoneLocation() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            locText.setText("Locatie niet toegestaan · signaalsterkte is wel beschikbaar");
            return;
        }
        try {
            LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
            if (lm == null) return;
            Location best = null;
            for (String provider : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(provider);
                if (l != null
                        && System.currentTimeMillis() - l.getTime() < 120_000L
                        && (best == null || l.getTime() > best.getTime())) {
                    best = l;
                }
            }
            if (best != null) {
                saveLocation(best);
            }
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestSingleUpdate(LocationManager.GPS_PROVIDER, new LocationListener() {
                    @Override
                    public void onLocationChanged(Location l) {
                        saveLocation(l);
                    }
                }, Looper.getMainLooper());
            }
        } catch (Exception ignored) {
            locText.setText("Geen telefoonlocatie beschikbaar; nabijheid blijft actief.");
        }
    }

    private void saveLocation(Location l) {
        savedLocation = String.format(Locale.getDefault(), "%.5f, %.5f  ·  %s",
                l.getLatitude(), l.getLongitude(),
                DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(l.getTime())));
        prefs.edit()
                .putString("location", savedLocation)
                .putString("lat", Double.toString(l.getLatitude()))
                .putString("lon", Double.toString(l.getLongitude()))
                .apply();
        runOnUiThread(() -> {
            lastSeen.setText(savedLocation);
            locText.setText("Telefoonpositie toen het bordje werd gezien · Open kaart om te bekijken");
        });
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setPadding(dp(16), dp(15), dp(16), dp(15));
        GradientDrawable d = new GradientDrawable();
        d.setColor(panel);
        d.setCornerRadius(dp(20));
        l.setBackground(d);
        return l;
    }

    private TextView button(String s) {
        TextView t = text(s, 15, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(111, 94, 255), Color.rgb(144, 91, 238)});
        d.setCornerRadius(dp(15));
        t.setBackground(d);
        t.setClickable(true);
        return t;
    }

    private TextView subtleButton(String s, int textColor, int bgColor) {
        TextView t = text(s, 12, textColor, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), 0, dp(8), 0);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bgColor);
        d.setStroke(dp(1), softBorder);
        d.setCornerRadius(dp(12));
        t.setBackground(d);
        t.setClickable(true);
        return t;
    }

    private TextView pill(String s, int textColor, int bgColor) {
        TextView t = text(s, 10, textColor, true);
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(9), dp(3), dp(9), dp(3));
        GradientDrawable d = new GradientDrawable();
        d.setColor(bgColor);
        d.setCornerRadius(dp(99));
        t.setBackground(d);
        return t;
    }

    private void stylePill(TextView t, String label, int textColor, int bgColor) {
        t.setText(label);
        t.setTextColor(textColor);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bgColor);
        d.setCornerRadius(dp(99));
        t.setBackground(d);
    }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private LinearLayout.LayoutParams params(int w, int h) {
        return new LinearLayout.LayoutParams(w < 0 ? w : dp(w), h < 0 ? h : dp(h));
    }

    private int dp(float x) {
        return (int) (x * getResources().getDisplayMetrics().density + 0.5f);
    }

    private String shortAddress(String a) {
        return a.length() > 11 ? a.substring(0, 11) + "…" : a;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == REQ_PERMS) {
            boolean bleOk = Build.VERSION.SDK_INT >= 31
                    ? checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                    : checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            if (bleOk) {
                boolean locationOk = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                toast(locationOk
                        ? "Toestemmingen ingesteld. Start zoeken om je bordje automatisch te vinden."
                        : "Bluetooth zoeken kan; locatie opslaan staat uit.");
            } else {
                toast("Bluetooth-toestemming ontbreekt; de app kan niet zoeken.");
            }
        }
    }

    private class SignalGraph extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        SignalGraph(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float left = dp(12);
            float right = getWidth() - dp(12);
            float top = dp(5);
            float bottom = getHeight() - dp(5);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1));
            p.setColor(Color.argb(45, 170, 183, 220));
            for (int i = 1; i <= 2; i++) {
                float y = top + (bottom - top) * i / 3f;
                c.drawLine(left, y, right, y, p);
            }
            if (rssiHistory.size() < 2) {
                p.setColor(muted);
                c.drawLine(left, (top + bottom) / 2f, right, (top + bottom) / 2f, p);
                return;
            }
            p.setColor(mint);
            p.setStrokeWidth(dp(2));
            Path path = new Path();
            for (int i = 0; i < rssiHistory.size(); i++) {
                float x = left + (right - left) * i / (Math.max(1, rssiHistory.size() - 1));
                float val = Math.max(-100, Math.min(-40, rssiHistory.get(i)));
                float y = bottom - (val + 100f) / 60f * (bottom - top);
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            c.drawPath(path, p);
        }
    }

    private class Radar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private int strength = -100;
        private boolean hot = false;

        Radar(Context c) {
            super(c);
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        }

        void setStrength(int s, boolean isHot) {
            strength = s;
            hot = isHot;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f + dp(2);
            float max = Math.min(getWidth(), getHeight()) * 0.40f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1));
            for (int i = 1; i <= 3; i++) {
                p.setColor(Color.argb(45, 170, 183, 220));
                c.drawCircle(cx, cy, max * i / 3f, p);
            }
            int glow = hot ? mint : accent;
            p.setStyle(Paint.Style.FILL);
            float ratio = Math.max(0.16f, Math.min(1f, (strength + 100f) / 65f));
            p.setColor(Color.argb(36, Color.red(glow), Color.green(glow), Color.blue(glow)));
            c.drawCircle(cx, cy, max * ratio, p);
            p.setColor(glow);
            p.setShadowLayer(dp(18), 0, 0, glow);
            c.drawCircle(cx, cy, dp(17), p);
            p.clearShadowLayer();
            p.setColor(Color.WHITE);
            c.drawCircle(cx, cy, dp(6), p);
            p.setColor(Color.argb(90, Color.red(glow), Color.green(glow), Color.blue(glow)));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            c.drawCircle(cx, cy, max * ratio, p);
            p.setStyle(Paint.Style.FILL);
        }
    }
}
