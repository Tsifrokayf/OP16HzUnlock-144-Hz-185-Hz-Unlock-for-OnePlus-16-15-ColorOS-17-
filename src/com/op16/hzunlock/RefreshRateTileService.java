package com.op16.hzunlock;

import android.app.Dialog;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Quick Settings Tile ("Частота Гц") for instant refresh rate switching directly from the status bar shade.
 *
 * - Tap (default: TAP_MODE_CYCLE): switches the refresh rate directly inside the tile with zero dialog,
 *   updating the dynamic Hz icon and label immediately and serializing writes safely for rapid taps.
 * - Long-press (ACTION_QS_TILE_PREFERENCES): launches translucent floating RatePickerActivity to pick
 *   any frequency in 1 tap or jump into full SettingsActivity.
 */
public class RefreshRateTileService extends TileService {
    public static final String PREFS_NAME = "op16hz_prefs";
    public static final String PREF_PANEL_IS_AA688 = "panel_is_aa688";
    public static final String PREF_PANEL_IS_AA601 = "panel_is_aa601";
    public static final String PREF_QS_TAP_MODE = "qs_tile_tap_mode_v2";
    public static final String PREF_QS_CYCLE_RATES = "qs_tile_cycle_rates";
    public static final int TAP_MODE_PICKER = 0;
    public static final int TAP_MODE_CYCLE = 1;

    private static final int BG_CARD = 0xFF151C2C;
    private static final int BORDER_CARD = 0xFF28344E;
    private static final int TEXT_MAIN = 0xFFEDF2F7;
    private static final int TEXT_MUTED = 0xFF94A3B8;
    private static final int ACCENT_RED = 0xFFE11D48;
    private static final int ACCENT_BLUE = 0xFF2563EB;
    private static final int BTN_DARK = 0xFF1E293B;

    private static final ExecutorService APPLY_EXEC = Executors.newSingleThreadExecutor();
    private static volatile Toast sActiveToast = null;
    private static volatile long sLastShadePatchCheckMs = 0L;

    private final Handler mUi = new Handler(Looper.getMainLooper());
    private ContentObserver mObserver;
    private int mOptimisticHz = -1;
    private long mOptimisticUntilMs = 0L;

    public static void requestTileRefresh(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            TileService.requestListeningState(ctx, new ComponentName(ctx, RefreshRateTileService.class));
        } catch (Throwable ignored) {
        }
    }

    public static int getTapMode(Context ctx) {
        if (ctx == null) {
            return TAP_MODE_CYCLE;
        }
        try {
            return ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getInt(PREF_QS_TAP_MODE, TAP_MODE_CYCLE);
        } catch (Throwable ignored) {
            return TAP_MODE_CYCLE;
        }
    }

    public static void setTapMode(Context ctx, int mode) {
        if (ctx == null) {
            return;
        }
        try {
            ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putInt(PREF_QS_TAP_MODE, (mode == TAP_MODE_PICKER) ? TAP_MODE_PICKER : TAP_MODE_CYCLE)
                .apply();
        } catch (Throwable ignored) {
        }
    }

    public static Set<Integer> getDefaultCycleSet(Context ctx) {
        Set<Integer> def = new HashSet<>();
        def.add(Integer.valueOf(0)); // Авто
        for (Integer r : getAllQuickRates(ctx)) {
            if (r.intValue() >= 120) {
                def.add(r);
            }
        }
        if (def.size() <= 1) {
            def.add(Integer.valueOf(120));
            def.add(Integer.valueOf(165));
        }
        return def;
    }

    public static Set<Integer> getSelectedCycleSet(Context ctx) {
        if (ctx == null) {
            return getDefaultCycleSet(null);
        }
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            String csv = sp.getString(PREF_QS_CYCLE_RATES, null);
            if (csv != null && !csv.trim().isEmpty()) {
                Set<Integer> parsed = new HashSet<>();
                for (String part : csv.split(",")) {
                    String s = part.trim();
                    if (!s.isEmpty()) {
                        try {
                            parsed.add(Integer.valueOf(Integer.parseInt(s)));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                List<Integer> supported = getAllQuickRates(ctx);
                Set<Integer> filtered = new HashSet<>();
                for (Integer r : supported) {
                    if (parsed.contains(r)) {
                        filtered.add(r);
                    }
                }
                if (filtered.size() >= 2) {
                    return filtered;
                }
            }
        } catch (Throwable ignored) {
        }
        return getDefaultCycleSet(ctx);
    }

    public static void saveSelectedCycleSet(Context ctx, Set<Integer> rates) {
        if (ctx == null || rates == null || rates.size() < 2) {
            return;
        }
        List<Integer> sorted = new ArrayList<>(rates);
        Collections.sort(sorted);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sorted.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(sorted.get(i).intValue());
        }
        try {
            ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(PREF_QS_CYCLE_RATES, sb.toString())
                .apply();
        } catch (Throwable ignored) {
        }
    }

    public static List<Integer> getCycleRates(Context ctx) {
        List<Integer> all = getAllQuickRates(ctx);
        Set<Integer> sel = getSelectedCycleSet(ctx);
        List<Integer> cycle = new ArrayList<>();
        for (Integer r : all) {
            if (sel.contains(r)) {
                cycle.add(r);
            }
        }
        if (cycle.size() < 2) {
            cycle.clear();
            cycle.add(Integer.valueOf(0));
            cycle.add(Integer.valueOf(120));
        }
        return cycle;
    }

    public static int rateHzToColorOsMode(int hz) {
        switch (hz) {
            case 0: return 0;
            case 60: return 2;
            case 90: return 1;
            case 120: return 3;
            case 144: return 4;
            case 165: return 7;
            case 185: return 8;
            case 200: return 8;
            default: return 3;
        }
    }

    public static int rateHzToColorOsMode(Context ctx, int hz) {
        if (hz == 185 && isOp15185HzCapable(ctx)) {
            return 7;
        }
        return rateHzToColorOsMode(hz);
    }

    public static int getMaxSupportedDrmHz(Context ctx) {
        int maxHz = 165;
        if (ctx == null) {
            return maxHz;
        }
        try {
            DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            Display d = (dm != null) ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
            if (d != null) {
                int best = 0;
                for (Display.Mode m : d.getSupportedModes()) {
                    int hz = Math.round(m.getRefreshRate());
                    if (hz > best) {
                        best = hz;
                    }
                }
                if (best >= 120) {
                    maxHz = best;
                }
            }
        } catch (Throwable ignored) {
        }
        return maxHz;
    }

    public static boolean isOp16200HzCapable(Context ctx) {
        if (ctx == null) {
            return false;
        }
        int maxDrm = getMaxSupportedDrmHz(ctx);
        if (maxDrm < 180 || maxDrm >= 195) {
            return false;
        }
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            if (sp.getBoolean(PREF_PANEL_IS_AA688, false)) {
                return true;
            }
            if (sp.getBoolean(PanelInfoHelper.PREF_EXP_OC_ENABLED, false)) {
                return true;
            }
            if (sp.contains(PREF_PANEL_IS_AA688)) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        String model = (Build.MODEL != null) ? Build.MODEL : "";
        String device = (Build.DEVICE != null) ? Build.DEVICE : "";
        return "PYB110".equalsIgnoreCase(model) || "OP64E1L1".equalsIgnoreCase(device);
    }

    public static boolean isOp15185HzCapable(Context ctx) {
        if (ctx == null) {
            return false;
        }
        // Only for stock 165 Hz DRM panels (if custom OC DTBO already exposes native 185+ Hz, use native DRM)
        int maxDrm = getMaxSupportedDrmHz(ctx);
        if (maxDrm < 160 || maxDrm >= 180) {
            return false;
        }
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            if (sp.getBoolean(PREF_PANEL_IS_AA601, false)) {
                return true;
            }
            if (sp.getBoolean(PanelInfoHelper.PREF_EXP_OC_ENABLED, false)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static int getSoftOcHz(Context ctx) {
        if (isOp16200HzCapable(ctx)) {
            return 200;
        }
        if (isOp15185HzCapable(ctx)) {
            return 185;
        }
        return 0;
    }

    public static boolean isDdicOcCapable(Context ctx) {
        return getSoftOcHz(ctx) > 0;
    }

    public static String getSoftOcRealHzText(int softOcHz) {
        return (softOcHz == 200) ? "199.7 Гц" : "185.5 Гц";
    }

    public static List<Integer> getAllQuickRates(Context ctx) {
        List<Integer> opts = new ArrayList<>();
        opts.add(Integer.valueOf(0));
        opts.add(Integer.valueOf(60));
        opts.add(Integer.valueOf(90));
        if (ctx != null) {
            try {
                DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
                Display d = (dm != null) ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
                if (d != null) {
                    List<Integer> hw = new ArrayList<>();
                    for (Display.Mode m : d.getSupportedModes()) {
                        int hz = Math.round(m.getRefreshRate());
                        if (hz >= 115 && !hw.contains(Integer.valueOf(hz))) {
                            hw.add(Integer.valueOf(hz));
                        }
                    }
                    Collections.sort(hw);
                    opts.addAll(hw);
                }
            } catch (Throwable ignored) {
            }
        }
        if (opts.size() <= 3) {
            opts.add(Integer.valueOf(120));
            opts.add(Integer.valueOf(144));
            opts.add(Integer.valueOf(165));
        }
        int softOc = getSoftOcHz(ctx);
        if (softOc > 0 && !opts.contains(Integer.valueOf(softOc))) {
            opts.add(Integer.valueOf(softOc));
        }
        return opts;
    }

    public static int readCurrentQuickRate(Context ctx) {
        try {
            ContentResolver cr = ctx.getContentResolver();
            int mode = Settings.Secure.getInt(cr, "oplus_customize_screen_refresh_rate", 0);
            int choice = Settings.Secure.getInt(cr, "choice_mode_rate", 165);
            if (mode == 0) {
                return 0;
            }
            if (mode == 2) {
                return 60;
            }
            if (mode == 1) {
                return 90;
            }
            if (mode == 3) {
                return 120;
            }
            if (mode == 4) {
                return 144;
            }
            if (mode == 7) {
                return (choice == 185 && isOp15185HzCapable(ctx)) ? 185 : 165;
            }
            if (mode == 8) {
                if (getMaxSupportedDrmHz(ctx) < 180) {
                    return (choice == 185 && isOp15185HzCapable(ctx)) ? 185 : 165;
                }
                return (choice == 200 && isOp16200HzCapable(ctx)) ? 200 : 185;
            }
            return choice;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /**
     * Writes refresh rate to Settings.Secure using direct WRITE_SECURE_SETTINGS when granted (<1ms),
     * otherwise via Root (su) and opportunistically self-grants WRITE_SECURE_SETTINGS for future instant taps.
     *
     * On OnePlus 15 (AA601), P22 0xD9 (00 e1 -> 00 f0 -> 00 fc) MUST unlatch while the panel is still
     * in 165 Hz timing (60=06 / mode=7). When stepping directly from 185 Hz to 144/120/90/60/Auto,
     * pre-revert choice_mode_rate -> 165 inside mode=7 first (~300 ms) before switching the DRM mode.
     */
    public static boolean applyRateSync(Context ctx, int hz) {
        int mode = rateHzToColorOsMode(ctx, hz);
        int softOc = getSoftOcHz(ctx);
        boolean touchesDdicBase = (softOc == 185 && (hz == 185 || hz == 165))
            || (softOc == 200 && (hz == 200 || hz == 185));
        boolean needOp15PreRevert = (softOc == 185)
            && (hz != 185)
            && (hz != 165)
            && (readCurrentQuickRate(ctx) == 185);
        try {
            ContentResolver cr = ctx.getContentResolver();
            if (needOp15PreRevert) {
                Settings.Secure.putInt(cr, "choice_mode_rate", 165);
                try {
                    Thread.sleep(360L);
                } catch (InterruptedException ignored) {
                }
            }
            if (hz >= 120) {
                Settings.Secure.putInt(cr, "choice_mode_rate", hz);
            }
            Settings.Secure.putInt(cr, "oplus_customize_screen_refresh_rate", mode);
            if (touchesDdicBase) {
                SfVsyncPatcher.ensureAppliedAndFlushAsync(ctx, true, 550L);
            }
            return true;
        } catch (Throwable ignored) {
        }
        String pkg = ctx.getPackageName();
        String grantCmd = "pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; "
            + "pm grant " + pkg + " android.permission.POST_NOTIFICATIONS 2>/dev/null; ";
        String preRevertCmd = needOp15PreRevert
            ? "settings put --user 0 secure choice_mode_rate 165 && sleep 0.36 && "
            : "";
        String cmd = (hz >= 120)
            ? (grantCmd + preRevertCmd
                + "settings put --user 0 secure choice_mode_rate " + hz
                + " && settings put --user 0 secure oplus_customize_screen_refresh_rate " + mode)
            : (grantCmd + preRevertCmd
                + "settings put --user 0 secure oplus_customize_screen_refresh_rate " + mode);
        boolean ok = GitHubUpdater.runSu(cmd).startsWith("OK:");
        if (ok && touchesDdicBase) {
            SfVsyncPatcher.ensureAppliedAndFlushAsync(ctx, true, 550L);
        }
        return ok;
    }

    public static void showSingleToast(Context ctx, String msg, int duration) {
        try {
            Toast prev = sActiveToast;
            if (prev != null) {
                prev.cancel();
            }
            Toast t = Toast.makeText(ctx.getApplicationContext(), msg, duration);
            sActiveToast = t;
            t.show();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Renders a crisp monochrome white-on-transparent dynamic Hz badge icon (96x96) so the Quick Settings
     * tile shows the live frequency right inside the tile icon (200 / 185 / 165 / 144 / 120 / 90 / 60 / AUTO).
     */
    public static Icon createDynamicHzIcon(Context ctx, int hz) {
        try {
            final int size = 96;
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);

            Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            borderPaint.setColor(Color.WHITE);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(5.5f);
            RectF rect = new RectF(7f, 11f, size - 7f, size - 11f);
            c.drawRoundRect(rect, 18f, 18f, borderPaint);

            String topTxt = (hz == 0) ? "AUTO" : String.valueOf(hz);
            int softOc = getSoftOcHz(ctx);
            String botTxt = (softOc > 0 && hz == softOc) ? "Hz OC" : "Hz";

            Paint mainPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            mainPaint.setColor(Color.WHITE);
            mainPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            mainPaint.setTextAlign(Paint.Align.CENTER);
            if (hz == 0) {
                mainPaint.setTextSize(26f);
            } else if (hz >= 100) {
                mainPaint.setTextSize(35f);
            } else {
                mainPaint.setTextSize(40f);
            }
            c.drawText(topTxt, size / 2f, (hz == 0) ? 50f : 53f, mainPaint);

            Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            subPaint.setColor(Color.WHITE);
            subPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            subPaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setTextSize(17f);
            c.drawText(botTxt, size / 2f, 75f, subPaint);

            return Icon.createWithBitmap(bmp);
        } catch (Throwable ignored) {
            return Icon.createWithResource(ctx, R.drawable.ic_qs_hz);
        }
    }

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        refreshTileVisuals(-1);
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        mOptimisticHz = -1;
        mOptimisticUntilMs = 0L;
        refreshTileVisuals(-1);
        registerSettingsObserver();
        GitHubUpdater.checkInBackgroundThrottled(this);
        long now = SystemClock.uptimeMillis();
        if (now - sLastShadePatchCheckMs > 60_000L) {
            sLastShadePatchCheckMs = now;
            SfVsyncPatcher.ensureAppliedAsync(this);
        }
    }

    @Override
    public void onStopListening() {
        unregisterSettingsObserver();
        super.onStopListening();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (getTapMode(this) == TAP_MODE_PICKER) {
            if (isLocked()) {
                unlockAndRun(new Runnable() {
                    @Override
                    public void run() {
                        showRatePickerDialog();
                    }
                });
            } else {
                showRatePickerDialog();
            }
            return;
        }
        // Default: cycle refresh rate directly inside the tile (no popup panel!)
        cycleNextRate();
    }

    private void registerSettingsObserver() {
        if (mObserver != null) {
            return;
        }
        try {
            mObserver = new ContentObserver(mUi) {
                @Override
                public void onChange(boolean selfChange) {
                    onExternalSettingChanged();
                }

                @Override
                public void onChange(boolean selfChange, Uri uri) {
                    onExternalSettingChanged();
                }
            };
            ContentResolver cr = getContentResolver();
            cr.registerContentObserver(Settings.Secure.getUriFor("oplus_customize_screen_refresh_rate"), false, mObserver);
            cr.registerContentObserver(Settings.Secure.getUriFor("choice_mode_rate"), false, mObserver);
            cr.registerContentObserver(Settings.Global.getUriFor(RefreshRateUnlockHook.KEY_AUTO_TARGET_HZ), false, mObserver);
        } catch (Throwable ignored) {
        }
    }

    private void onExternalSettingChanged() {
        if (mOptimisticHz >= 0 && SystemClock.uptimeMillis() < mOptimisticUntilMs) {
            return;
        }
        refreshTileVisuals(-1);
    }

    private void unregisterSettingsObserver() {
        if (mObserver == null) {
            return;
        }
        try {
            getContentResolver().unregisterContentObserver(mObserver);
        } catch (Throwable ignored) {
        }
        mObserver = null;
    }

    private void refreshTileVisuals(int overrideHz) {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        int cur = (overrideHz >= 0) ? overrideHz : readCurrentQuickRate(this);
        int autoTarget = 0;
        try {
            autoTarget = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_AUTO_TARGET_HZ, 0);
        } catch (Throwable ignored) {
        }

        int softOc = getSoftOcHz(this);
        String label;
        String subtitle;
        int state;
        if (cur == 0) {
            label = (autoTarget > 0) ? ("Авто · " + autoTarget) : "Авто Гц";
            subtitle = (softOc > 0 && autoTarget == softOc)
                ? ("DDIC " + softOc + " Гц · LTPO 1 Гц")
                : (autoTarget > 0 ? ("До " + autoTarget + " Гц · LTPO 1 Гц") : "Штатно · LTPO 1 Гц");
            state = Tile.STATE_ACTIVE;
        } else if (softOc > 0 && cur == softOc) {
            label = softOc + " Гц OC";
            subtitle = "DDIC " + getSoftOcRealHzText(softOc);
            state = Tile.STATE_ACTIVE;
        } else if (cur == 60) {
            label = "60 Гц";
            subtitle = "Экономичный";
            state = Tile.STATE_INACTIVE;
        } else if (cur == 90) {
            label = "90 Гц";
            subtitle = "Стандартный";
            state = Tile.STATE_INACTIVE;
        } else if (cur == 120) {
            label = "120 Гц";
            subtitle = "LTPO 1–120 Гц";
            state = Tile.STATE_ACTIVE;
        } else {
            label = cur + " Гц";
            subtitle = "Постоянная";
            state = Tile.STATE_ACTIVE;
        }

        tile.setIcon(createDynamicHzIcon(this, cur));
        tile.setLabel(label);
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(subtitle);
        }
        tile.setState(state);
        tile.updateTile();
    }

    private void cycleNextRate() {
        List<Integer> cycle = getCycleRates(this);
        long now = SystemClock.uptimeMillis();
        int cur = (mOptimisticHz >= 0 && now < mOptimisticUntilMs)
            ? mOptimisticHz
            : readCurrentQuickRate(this);
        int idx = cycle.indexOf(Integer.valueOf(cur));
        final int next = cycle.get((idx + 1) % cycle.size()).intValue();
        mOptimisticHz = next;
        mOptimisticUntilMs = now + 1500L;
        applyRateAsync(next);
    }

    private void applyRateAsync(final int hz) {
        refreshTileVisuals(hz);
        APPLY_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                final boolean ok = applyRateSync(RefreshRateTileService.this, hz);
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            if (mOptimisticHz == hz) {
                                mOptimisticUntilMs = SystemClock.uptimeMillis() + 300L;
                                refreshTileVisuals(hz);
                            }
                        } else {
                            mOptimisticHz = -1;
                            mOptimisticUntilMs = 0L;
                            refreshTileVisuals(-1);
                            showSingleToast(
                                RefreshRateTileService.this,
                                "Нужен Root (su) для смены частоты экрана",
                                Toast.LENGTH_LONG
                            );
                        }
                    }
                });
            }
        });
    }

    private static int dp(Context ctx, int v) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()
        ));
    }

    private static GradientDrawable roundedBox(Context ctx, int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeColor != 0) {
            gd.setStroke(dp(ctx, 1), strokeColor);
        }
        return gd;
    }

    /**
     * Builds the reusable floating rate picker card used by both RatePickerActivity (long-press on tile)
     * and the optional tap-picker dialog mode.
     */
    public static View buildPickerCardView(
        final Context ctx,
        final Runnable onDismiss,
        final Runnable onOpenSettings
    ) {
        final int softOc = getSoftOcHz(ctx);
        int curHz = readCurrentQuickRate(ctx);
        List<Integer> opts = getAllQuickRates(ctx);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(ctx, BG_CARD, BORDER_CARD, 18));
        card.setPadding(dp(ctx, 18), dp(ctx, 16), dp(ctx, 18), dp(ctx, 16));

        TextView title = new TextView(ctx);
        title.setText(softOc > 0 ? ("🚀 Частота экрана (до " + softOc + " Гц OC)") : "🚀 Частота экрана");
        title.setTextColor(TEXT_MAIN);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        TextView sub = new TextView(ctx);
        boolean curIsOc = (softOc > 0 && curHz == softOc);
        String curTxt = (curHz == 0)
            ? "Автовыбор (LTPO 1 Гц)"
            : (curIsOc ? (softOc + " Гц DDIC OC (" + getSoftOcRealHzText(softOc) + ")") : (curHz + " Гц"));
        sub.setText("Сейчас: " + curTxt);
        sub.setTextColor(curIsOc ? 0xFFFCA5A5 : TEXT_MUTED);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        slp.topMargin = dp(ctx, 3);
        slp.bottomMargin = dp(ctx, 12);
        sub.setLayoutParams(slp);
        card.addView(sub);

        int perRow = (opts.size() == 6 || opts.size() == 9) ? 3 : 4;
        LinearLayout row = null;
        final Handler uiHandler = new Handler(Looper.getMainLooper());
        for (int i = 0; i < opts.size(); i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                if (i > 0) {
                    rlp.topMargin = dp(ctx, 8);
                }
                row.setLayoutParams(rlp);
                card.addView(row);
            }
            final int val = opts.get(i).intValue();
            boolean sel = (val == curHz);
            final boolean isOc = (softOc > 0 && val == softOc);
            int bg = sel ? (isOc ? ACCENT_RED : ACCENT_BLUE) : BTN_DARK;
            int border = sel ? (isOc ? 0xFFFB7185 : 0xFF60A5FA) : (isOc ? 0xFF7F1D1D : BORDER_CARD);

            Button chip = new Button(ctx);
            chip.setText(val == 0 ? "Авто" : (val + " Гц"));
            chip.setAllCaps(false);
            chip.setSingleLine(true);
            chip.setTextColor(sel ? Color.WHITE : (isOc ? 0xFFFCA5A5 : TEXT_MAIN));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setBackground(roundedBox(ctx, bg, border, 10));
            chip.setPadding(dp(ctx, 4), dp(ctx, 10), dp(ctx, 4), dp(ctx, 10));
            chip.setMinimumWidth(0);
            chip.setMinWidth(0);
            chip.setMinimumHeight(dp(ctx, 42));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % perRow > 0) {
                clp.leftMargin = dp(ctx, 7);
            }
            chip.setLayoutParams(clp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (onDismiss != null) {
                        onDismiss.run();
                    }
                    final Context appCtx = ctx.getApplicationContext();
                    APPLY_EXEC.execute(new Runnable() {
                        @Override
                        public void run() {
                            final boolean ok = applyRateSync(appCtx, val);
                            uiHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    requestTileRefresh(appCtx);
                                    if (ok) {
                                        String msg = (val == 0)
                                            ? "Частота: Автовыбор"
                                            : (isOc
                                                ? ("Частота: " + val + " Гц DDIC OC (" + getSoftOcRealHzText(val) + ")")
                                                : ("Частота: " + val + " Гц"));
                                        showSingleToast(appCtx, msg, Toast.LENGTH_SHORT);
                                    } else {
                                        showSingleToast(appCtx, "Нужен Root (su) для смены частоты экрана", Toast.LENGTH_LONG);
                                    }
                                }
                            });
                        }
                    });
                }
            });
            row.addView(chip);
        }

        // Bottom actions row: Open full settings + Close
        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        alp.topMargin = dp(ctx, 14);
        actions.setLayoutParams(alp);

        Button btnSettings = new Button(ctx);
        btnSettings.setText("⚙️ Настройки модуля");
        btnSettings.setAllCaps(false);
        btnSettings.setSingleLine(true);
        btnSettings.setTextColor(TEXT_MAIN);
        btnSettings.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnSettings.setTypeface(Typeface.DEFAULT_BOLD);
        btnSettings.setBackground(roundedBox(ctx, BTN_DARK, BORDER_CARD, 10));
        btnSettings.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
        btnSettings.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
        btnSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (onOpenSettings != null) {
                    onOpenSettings.run();
                }
            }
        });

        Button btnClose = new Button(ctx);
        btnClose.setText("Закрыть");
        btnClose.setAllCaps(false);
        btnClose.setSingleLine(true);
        btnClose.setTextColor(TEXT_MUTED);
        btnClose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnClose.setTypeface(Typeface.DEFAULT_BOLD);
        btnClose.setBackground(roundedBox(ctx, 0xFF0E1420, BORDER_CARD, 10));
        btnClose.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        closeLp.leftMargin = dp(ctx, 8);
        btnClose.setLayoutParams(closeLp);
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (onDismiss != null) {
                    onDismiss.run();
                }
            }
        });

        actions.addView(btnSettings);
        actions.addView(btnClose);
        card.addView(actions);
        return card;
    }

    private void showRatePickerDialog() {
        final Dialog dialog = new Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
        View card = buildPickerCardView(
            this,
            new Runnable() {
                @Override
                public void run() {
                    dialog.dismiss();
                }
            },
            new Runnable() {
                @Override
                public void run() {
                    dialog.dismiss();
                    openModuleSettings();
                }
            }
        );
        dialog.setContentView(card);
        dialog.setCanceledOnTouchOutside(true);
        try {
            showDialog(dialog);
            if (win != null) {
                int w = Math.round(getResources().getDisplayMetrics().widthPixels * 0.92f);
                win.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
            }
        } catch (Throwable t) {
            cycleNextRate();
        }
    }

    @SuppressWarnings("deprecation")
    private void openModuleSettings() {
        try {
            Intent intent = new Intent(this, SettingsActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(
                    this,
                    2701,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                );
                startActivityAndCollapse(pi);
            } else {
                startActivityAndCollapse(intent);
            }
        } catch (Throwable ignored) {
        }
    }
}
