package com.op16.hzunlock;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.SparseArray;
import android.view.Display;
import android.view.MotionEvent;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class RefreshRateUnlockHook implements IXposedHookLoadPackage {
    private static final String TAG = "[OP16HzUnlock] ";

    private static final String KEY_REFRESH_MODE = "oplus_customize_screen_refresh_rate";
    private static final String KEY_CHOICE_RATE = "choice_mode_rate";
    public static final String KEY_AUTO_TARGET_HZ = "op16hz_auto_target_hz";
    public static final String KEY_AUTO_KEEP_60 = "op16hz_auto_keep_60";
    public static final String KEY_THERMAL_TRIGGER_C = "op16hz_thermal_trigger_c";
    public static final String KEY_THERMAL_CAP_HZ = "op16hz_thermal_cap_hz";
    public static final String KEY_BATTERY_LEVEL_PCT = "op16hz_battery_level_pct";
    public static final String KEY_BATTERY_CAP_HZ = "op16hz_battery_cap_hz";
    public static final String KEY_POWERSAVE_HZ = "op16hz_powersave_hz";
    public static final String KEY_VIDEO_APP_HZ = "op16hz_video_app_hz_v2";
    public static final String KEY_LTPO_144_IDLE = "op16hz_ltpo_144_idle";
    public static final String KEY_EXP_DDIC_OC = "op16hz_exp_ddic_oc";
    public static final String KEY_ECO_RENDER_MODE = "op16hz_eco_render";
    public static final String KEY_ADFR_165_1HZ = "op16hz_adfr165_1hz";
    public static final String KEY_HOOK_ALIVE_CODE = "op16hz_hook_code";
    public static final int HOOK_VERSION_CODE = 33;

    // Hardware paths for systemless DDIC OC:
    // - OnePlus 16 (PYB110) AA688_P_3_A0041_dsc_cmd: panel_id 5c 04 00 -> P22 0xD8 (185 -> 199.7 Hz)
    // - OnePlus 15 (CPH2747 / PLK110) AA601_P_7_A0020_dsc_cmd: panel_id 98 04 01 -> P22 0xD9 (165 -> 185.5 Hz)
    // - OnePlus 15 (CPH2745) AD296_P_3_A0020_dsc_cmd (BOE): panel_id 67 04 00 -> P22 0xD9 (165 -> 185.5 Hz, live-verified 185.4 Hz / 5.39 ms)
    private static final String PATH_WRITE_PANEL_REG = "/sys/kernel/oplus_display/write_panel_reg";
    private static final String PATH_PANEL_ID = "/sys/kernel/oplus_display/panel_id";
    private static final String PATH_POWER_STATUS = "/sys/kernel/oplus_display/power_status";
    private static final String AA688_PANEL_ID_PREFIX = "5c 04 00";
    private static final String AA601_PANEL_ID_PREFIX = "98 04 01";
    private static final String AD296_PANEL_ID_PREFIX = "67 04 00";

    // Strictly hardcoded valid hex commands only (msm_drm.ko panics on empty/non-hex input)
    private static final String CMD_READ_0A = "r 0a 1\n";
    private static final String CMD_READ_60 = "r 60 1\n";
    private static final String CMD_PAGE_22 = "ff 5a a5 22\n";
    private static final String CMD_PAGE_00 = "ff 5a a5 00\n";

    // OP16 AA688: 0xDD (221) = 5.008 ms (199.7 Hz) > DT transfer-time-us=5000 us -> 0 frame drops
    private static final String CMD_READ_D8 = "r d8 7\n";
    private static final String CMD_SET_D8_200HZ = "d8 00 dd 00 10 24 1a 15\n";
    private static final String CMD_SET_D8_STOCK = "d8 00 ee 00 10 24 1a 15\n";

    private static final String D8_PREFIX_STOCK = "00 ee 00 10 24";
    private static final String D8_PREFIX_200HZ = "00 dd 00 10 24";
    private static final String D8_PREFIX_LEGACY_DC = "00 dc 00 10 24";
    private static final String D8_PREFIX_LEGACY_DE = "00 de 00 10 24";
    private static final String D8_EXACT_200HZ = "00 dd 00 10 24 1a 15";
    private static final String D8_EXACT_STOCK = "00 ee 00 10 24 1a 15";

    // OP15 AA601: 0xE1 (225) = 5.39 ms (185.5 Hz) > 5.36 ms physical floor & 5.20 ms transfer-time-us -> ERR=0
    // Uses a 2-step 110 ms midpoint ramp via 0xF0 (5.75 ms, -5.0% / -6.2%, proven ERR=0) so AA601 & VSyncPredictor
    // transition cleanly without rejecting a single-step -10.8% jump.
    private static final String CMD_READ_D9 = "r d9 7\n";
    private static final String CMD_SET_D9_MID = "d9 00 f0 11 10 30 18 18\n";
    private static final String CMD_SET_D9_185HZ = "d9 00 e1 11 10 30 18 18\n";
    private static final String CMD_SET_D9_STOCK = "d9 00 fc 11 10 30 18 18\n";

    private static final String D9_PREFIX_STOCK = "00 fc 11 10 30";
    private static final String D9_PREFIX_MID = "00 f0 11 10 30";
    private static final String D9_PREFIX_LEGACY_EE = "00 ee 11 10 30";
    private static final String D9_PREFIX_185HZ = "00 e1 11 10 30";
    private static final String D9_PREFIX_ALT_E2 = "00 e2 11 10 30";
    private static final String D9_EXACT_185HZ = "00 e1 11 10 30 18 18";
    private static final String D9_EXACT_STOCK = "00 fc 11 10 30 18 18";

    private static final int SYNC_OK_APPLIED = 1;
    private static final int SYNC_OK_ALREADY = 2;
    private static final int SYNC_NOT_READY = 3;
    private static final int SYNC_ABORTED = 4;
    private static final int SYNC_DEFERRED_OFF_165 = 5;

    private static final Object DDIC_LOCK = new Object();
    private static final Object INIT_LOCK = new Object();
    private static final java.util.concurrent.atomic.AtomicBoolean sSystemServerHooked =
        new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final AtomicInteger sPendingSettingsSeq = new AtomicInteger(0);
    private static final SparseArray<String> sPriorityNameCache = new SparseArray<>();
    private static volatile boolean sLoggedAnimBoostUpgrade = false;

    private static final Set<String> VIDEO_APP_PACKAGES = new HashSet<>(Arrays.asList(
        "com.google.android.youtube",
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "app.morphe.android.youtube",
        "com.vanced.android.youtube",
        "com.google.android.apps.youtube.kids",
        "com.google.android.apps.youtube.tv",
        "org.schabi.newpipe",
        "InfinityLoop1309.NewPipeEnhanced",
        "com.liskovsoft.smarttubetv.beta",
        "com.teamsmart.videomanager.tv",
        "com.vk.vkvideo",
        "tv.twitch.android.app",
        "ru.kinopoisk",
        "com.netflix.mediaclient",
        "org.videolan.vlc",
        "com.mxtech.videoplayer.ad",
        "com.mxtech.videoplayer.pro",
        "is.xyz.mpv",
        "org.courville.nova",
        "com.plexapp.android",
        "com.amazon.avod.thirdpartyclient",
        "com.disney.disneyplus",
        "com.hbo.hbonow",
        "com.wbd.stream",
        "ru.ok.android.video",
        "ru.rutube.app",
        "com.bilibili.app.in",
        "tv.danmaku.bili",
        "ru.ivi.client",
        "ru.more.play",
        "ru.mts.mtstv",
        "ru.start.androidmobile",
        "ru.rt.video.app.mobile",
        "gpm.tnt_premier",
        "ru.okko.android",
        "com.kick.mobile",
        "com.coloros.video",
        "com.oplus.video"
    ));

    private static volatile int PRIORITY_APP_REQUEST = 10;
    private static volatile int PRIORITY_FLEXIBLE_WINDOW = 20;
    private static volatile int PRIORITY_GAME_REQUEST = 25;
    private static volatile int PRIORITY_POCKET_STUDIO = 30;
    private static volatile int PRIORITY_ANIMATION_BOOST = 40;
    private static volatile int PRIORITY_HIGH_TEMPERATURE = 80;
    private static volatile int PRIORITY_LAUNCHER_REQUEST = 85;
    private static volatile int PRIORITY_START_ANIMATION_BOOST = 90;

    // Smart Idle LTPO:
    // - 144 Hz (mode=4): hardware DTBO timing@sdc_fhd_144 has no ADFR table on OP15/OP16 -> after 1.5s idle -> 120 Hz (1 Hz LTPO)
    // - Stock 165 Hz (mode=7, non-OC, when ADFR XML is stock-capped at 33 Hz on OP15) -> after 2.0s idle -> 120 Hz (1 Hz LTPO)
    //   Skipped automatically when ADFR XML already reaches 1 Hz (OP16 factory or OP15 with ADFR XML patch) or on 185 Hz DDIC OC!
    private static final long LTPO_144_IDLE_DELAY_MS = 1500L;
    private static final long LTPO_165_IDLE_DELAY_MS = 2000L;
    private static final long LTPO_VIDEO_IDLE_DELAY_MS = 2000L;
    private static final int[] NATIVE_SCENE_PRIORITIES = new int[]{121, 130, 140, 150};
    private static final ConcurrentHashMap<String, Boolean> sKeepAwake144PkgCache = new ConcurrentHashMap<>();
    private static volatile boolean sLtpo144IdleEnabled = true;
    private static volatile boolean sIdle144LtpoActive = false;
    private static volatile boolean sIdle165LtpoActive = false;
    private static volatile boolean sVideoIdleLtpoActive = false;
    private static volatile boolean sFrontIsVideoApp = false;
    private static volatile boolean sFingerTouching = false;
    private static volatile boolean sPointerListenerBound = false;
    private static volatile Boolean sAdfr165Allows1Hz = null;
    private static volatile long sLastTouchResetMs = 0L;
    private static volatile int sLtpo144LogCount = 0;
    private static volatile int sLtpo165LogCount = 0;
    private static volatile int sVideoIdleLogCount = 0;
    private static volatile int sKeyguardLogCount = 0;

    // Cached reflection handles for OEM safety guards (DC dimming, PWM, stylus, display state, AOD/FP votes)
    private static volatile boolean sOemSafetyInitDone = false;
    private static volatile Object sDcControllerObj = null;
    private static volatile Field sDcLimitField = null;
    private static volatile Field sDisplayIdField = null;
    private static volatile Field sDisplayInfoField = null;
    private static volatile Field sDisplayStateField = null;
    private static volatile Field sPwmStatusField = null;
    private static volatile Field sPencilStateField = null;
    private static volatile Field sCoreVotesField = null;

    // Clean TouchIdle bridge handles (OPlusSurfaceFlingerController + OPlusExternalRefreshRateManager)
    private static volatile Object sSfVrrController = null;
    private static volatile Method sSfSendTouchIdlePause = null;
    private static volatile Method sExtHandleTouchIdleConfig = null;
    private static volatile Field sExtNativePauseField = null;
    private static volatile Constructor<?> sTouchIdleBeanCopyCtor = null;
    private static volatile Method[] sTouchIdleBeanDisableMethods = null;

    // Raised thermal refresh-rate policy (for unlocked 144/165/185/200 Hz modes):
    // - Stock ColorOS throttles at ~40-41 C (120 Hz) and ~43 C (90 Hz).
    // - Raise threshold to 45.0 C (release below 43.5 C hysteresis), floor at 120 Hz (never 90/60 Hz).
    // - Emergency safety valve at >= 50.0 C passes stock protection untouched.
    private static final float THERMAL_TRIGGER_C = 45.0f;
    private static final float THERMAL_RELEASE_C = 43.5f;
    private static final float THERMAL_EMERGENCY_C = 50.0f;
    private static final float THERMAL_MIN_HZ = 120.0f;

    private static final IntentFilter FILTER_BATTERY = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
    private static volatile Context sAppContext = null;
    private static volatile Class<?> sRrUtilsClass = null;
    private static volatile int[] sSupportedHighRates = null;
    // Dynamic custom DTBO OC rates not in stock ColorOS map (e.g. 195 Hz -> rateId 9, etc.)
    private static volatile int[] sCustomDtboRates = new int[0];
    private static volatile int sMaxDrmHz = 0;
    private static volatile boolean sHasSubDropdown = false;
    private static volatile Boolean sIsAA688Panel = null;
    private static volatile Boolean sIsAA601Panel = null;
    private static volatile Boolean sIsOp15FamilyPanel = null;
    private static volatile Boolean sHasFf5aA5Protocol = null;
    private static volatile boolean sExpDdicOcEnabled = false;
    // Eco Render Mode (default ON): keeps stock ColorOS OTI + adaptive min_refresh_rate=0.0 on
    // non-OC modes (90/120/144/165 Hz) in everyday apps (drastically lowering GPU load, heat & drain),
    // while still pausing OTI automatically in games, UfoHzTest/benchmarks, and active 185/200 DDIC OC.
    private static volatile boolean sEcoRenderMode = true;
    private static volatile Boolean sLastOtiPaused = null;
    private static volatile DdicOverclockController sDdicController = null;
    private static volatile Object sExternalRrMgr = null;
    private static volatile Object sPolicyImpl = null;
    private static volatile Object sSettingsObserver = null;
    private static volatile Object sRefreshRateCore = null;
    private static volatile boolean sWantDdicOc = false;
    private static volatile boolean sLastAppliedAA601Oc = false;
    private static volatile boolean sAA601PendingRevertOn165 = false;
    private static volatile int sSettingMode = 0;
    private static volatile int sAutoTargetHz = 0;
    private static volatile boolean sAutoKeep60 = true;
    // Video Player mode:
    //   0  = Smart Video LTPO (default): full Hz (120/144/165/185/200) on touch/scroll;
    //        after 2s without touch -> 120 Hz native LTPO + OTI -> rock-solid 60 Hz on 60fps video, 30 Hz on 30fps, 1 Hz on pause
    //  -1  = Always Max (never drop in video apps)
    //  60 / 90 / 120 = fixed video player cap + native LTPO 1 Hz
    private static volatile int sVideoAppHz = 0;
    private static volatile boolean sVideoCapActive = false;
    private static volatile String sFrontPkg = "";
    private static volatile float sLastSyncedCapHz = 0.0f;
    private static volatile String sLastSettingLogKey = "";
    // Configurable Thermal Control (0 = stock ColorOS thermal policy by default; optional 42..49 C override)
    private static volatile int sThermalTriggerC = 0;
    private static volatile int sThermalCapHz = 120;
    // Configurable Low-Battery Auto-Cap (0 = disabled; auto-clears while charging, +2% hysteresis)
    private static volatile int sBatteryThresholdPct = 0;
    private static volatile int sBatteryCapHz = 60;
    private static volatile int sBatteryLevelPct = 100;
    private static volatile boolean sBatteryCharging = false;
    private static volatile boolean sBatteryCapActive = false;
    // Configurable Power Save Mode behavior (0 = stock 60 Hz; -1 = keep pre-powersave rate; 60/90/120/144 = explicit Hz)
    private static volatile int sPowerSaveHz = 0;
    private static volatile boolean sPowerSaveActive = false;
    private static volatile float sHighTempCapHz = 0.0f;
    private static volatile float sBatteryTempC = 0.0f;
    private static volatile boolean sThermalThrottleLatched = false;
    private static volatile int sLastRawHighTempStatus = 0;
    private static volatile int sLastRawHighTempRateArg = 0;
    private static volatile String sLastThermalLogKey = "";
    private static final ThreadLocal<Boolean> sApplyingChoiceHz = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    private static float getThermalEmergencyC() {
        return Math.max(THERMAL_EMERGENCY_C, (float) sThermalTriggerC + 3.0f);
    }

    private static float getThermalReleaseC() {
        return Math.max(35.0f, (float) sThermalTriggerC - 1.5f);
    }

    private static void reloadPolicyConfigs(ContentResolver cr) {
        if (cr == null) {
            return;
        }
        try {
            int autoHz = Settings.Global.getInt(cr, KEY_AUTO_TARGET_HZ, 0);
            if (autoHz > 0 && autoHz < 90) {
                autoHz = 0;
            }
            sAutoTargetHz = autoHz;
            sAutoKeep60 = Settings.Global.getInt(cr, KEY_AUTO_KEEP_60, 1) != 0;

            int trigC = Settings.Global.getInt(cr, KEY_THERMAL_TRIGGER_C, 0);
            if (trigC != 0 && (trigC < 38 || trigC > 52)) {
                trigC = 0;
            }
            sThermalTriggerC = trigC;

            int thCap = Settings.Global.getInt(cr, KEY_THERMAL_CAP_HZ, 120);
            if (thCap < 60 || thCap > 200) {
                thCap = 120;
            }
            sThermalCapHz = thCap;

            int batPct = Settings.Global.getInt(cr, KEY_BATTERY_LEVEL_PCT, 0);
            if (batPct < 0 || batPct > 50) {
                batPct = 0;
            }
            sBatteryThresholdPct = batPct;

            int batCap = Settings.Global.getInt(cr, KEY_BATTERY_CAP_HZ, 60);
            if (batCap < 60 || batCap > 200) {
                batCap = 60;
            }
            sBatteryCapHz = batCap;

            int psHz = Settings.Global.getInt(cr, KEY_POWERSAVE_HZ, 0);
            if (psHz != 0 && psHz != -1 && (psHz < 60 || psHz > 240)) {
                psHz = 0;
            }
            sPowerSaveHz = psHz;

            int vidHz = Settings.Global.getInt(cr, KEY_VIDEO_APP_HZ, 0);
            if (vidHz != -1 && vidHz != 0 && vidHz != 60 && vidHz != 90 && vidHz != 120) {
                vidHz = 0;
            }
            sVideoAppHz = vidHz;
            sFrontIsVideoApp = isVideoAppPackage(sFrontPkg);
            sVideoCapActive = (vidHz > 0) && sFrontIsVideoApp;
            if (vidHz != 0 || !sFrontIsVideoApp) {
                sVideoIdleLtpoActive = false;
            }

            boolean ltpo144 = Settings.Global.getInt(cr, KEY_LTPO_144_IDLE, 1) != 0;
            sLtpo144IdleEnabled = ltpo144;
            if (!ltpo144 || sSettingMode != 4) {
                sIdle144LtpoActive = false;
            }
            int adfr165Hint = Settings.Global.getInt(cr, KEY_ADFR_165_1HZ, -1);
            if (adfr165Hint == 1) {
                sAdfr165Allows1Hz = Boolean.TRUE;
            } else if (adfr165Hint == 0 && !isOfficialAA688Panel()) {
                sAdfr165Allows1Hz = Boolean.FALSE;
            }
            sExpDdicOcEnabled = Settings.Global.getInt(cr, KEY_EXP_DDIC_OC, 0) != 0;
            sEcoRenderMode = Settings.Global.getInt(cr, KEY_ECO_RENDER_MODE, 1) != 0;
            if (!shouldUseIdle165To120(sSettingMode)) {
                sIdle165LtpoActive = false;
            }

            boolean lowPower = Settings.Global.getInt(cr, "low_power", 0) == 1;
            boolean superPs = Settings.System.getInt(cr, "super_powersave_mode_state", 0) == 1;
            sPowerSaveActive = lowPower || superPs;

            // Re-evaluate battery cap latch immediately when threshold changes
            if (sBatteryThresholdPct <= 0 || sBatteryCharging) {
                sBatteryCapActive = false;
            } else if (sBatteryLevelPct <= sBatteryThresholdPct) {
                sBatteryCapActive = true;
            } else if (sBatteryLevelPct >= sBatteryThresholdPct + 2) {
                sBatteryCapActive = false;
            }

            // Re-evaluate thermal latch immediately when threshold changes
            if (sThermalTriggerC <= 0) {
                sThermalThrottleLatched = false;
            } else if (sBatteryTempC > 0.0f) {
                if (sBatteryTempC >= (float) sThermalTriggerC) {
                    sThermalThrottleLatched = true;
                } else if (sBatteryTempC < getThermalReleaseC()) {
                    sThermalThrottleLatched = false;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isVideoAppPackage(String pkg) {
        return pkg != null && !pkg.isEmpty() && VIDEO_APP_PACKAGES.contains(pkg);
    }

    private static boolean isAdfr165Natively1Hz(Context ctx) {
        Boolean cached = sAdfr165Allows1Hz;
        if (cached != null) {
            return cached.booleanValue();
        }
        if (isOfficialAA688Panel()) {
            sAdfr165Allows1Hz = Boolean.TRUE;
            return true;
        }
        // Try reading the live mounted ADFR XML directly inside system_server
        try {
            File xmlFile = new File("/my_product/vendor/etc/multimedia_display_adfr2minfps_config.xml");
            if (xmlFile.isFile() && xmlFile.canRead() && xmlFile.length() > 0 && xmlFile.length() < 262144) {
                byte[] data = new byte[(int) xmlFile.length()];
                int off = 0;
                try (FileInputStream fis = new FileInputStream(xmlFile)) {
                    while (off < data.length) {
                        int n = fis.read(data, off, data.length - off);
                        if (n <= 0) break;
                        off += n;
                    }
                }
                String xml = new String(data, 0, off, StandardCharsets.UTF_8);
                int s = xml.indexOf("<reserve_minfps_level1>");
                int e = (s >= 0) ? xml.indexOf("</reserve_minfps_level1>", s) : -1;
                if (s >= 0 && e > s) {
                    String val = xml.substring(s + "<reserve_minfps_level1>".length(), e).trim();
                    String[] parts = val.split("\\s+");
                    if (parts.length >= 2) {
                        int t0 = Integer.parseInt(parts[0]);
                        int t1 = Integer.parseInt(parts[1]);
                        boolean ok1Hz = (t0 <= 1 && t1 <= 1);
                        sAdfr165Allows1Hz = Boolean.valueOf(ok1Hz);
                        XposedBridge.log(TAG + "ADFR 165Hz XML check: first2=" + t0 + " " + t1 + " -> native1Hz=" + ok1Hz);
                        return ok1Hz;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // Fallback: hint synced by SettingsActivity / Ltpo165Patcher
        try {
            Context c = (ctx != null) ? ctx : sAppContext;
            if (c != null) {
                int hint = Settings.Global.getInt(c.getContentResolver(), KEY_ADFR_165_1HZ, -1);
                if (hint == 1 || hint == 0) {
                    boolean ok1Hz = (hint == 1);
                    sAdfr165Allows1Hz = Boolean.valueOf(ok1Hz);
                    return ok1Hz;
                }
            }
        } catch (Throwable ignored) {
        }
        // Conservative default: OP15 family ships with 33 Hz stock floor on 165 Hz unless patched
        boolean fallback = !isOp15FamilyPanel();
        sAdfr165Allows1Hz = Boolean.valueOf(fallback);
        return fallback;
    }

    private static boolean shouldUseIdle165To120(int mode) {
        return sLtpo144IdleEnabled
            && sEcoRenderMode
            && mode == 7
            && !sWantDdicOc
            && !isAdfr165Natively1Hz(sAppContext);
    }

    private static boolean shouldUseSmartVideoIdle(int mode) {
        if (sVideoAppHz != 0 || !sFrontIsVideoApp) {
            return false;
        }
        // mode=4 with sLtpo144IdleEnabled is already handled by Smart Idle 144Hz (1.5s)
        if (mode == 4 && sLtpo144IdleEnabled) {
            return false;
        }
        // Stock 165 Hz without ADFR XML 1 Hz is already handled by Smart Idle 165->120 (2.0s)
        if (shouldUseIdle165To120(mode)) {
            return false;
        }
        return isUnlockedHighMode(mode) || (mode == 0 && sAutoTargetHz >= 144);
    }

    private static boolean isPrimaryDisplayPolicy(Object policy) {
        if (policy == null) {
            return false;
        }
        try {
            Field f = sDisplayIdField;
            if (f == null) {
                Class<?> cur = policy.getClass();
                while (cur != null && cur != Object.class) {
                    try {
                        f = cur.getDeclaredField("mDisplayId");
                        f.setAccessible(true);
                        sDisplayIdField = f;
                        break;
                    } catch (NoSuchFieldException ignored) {
                        cur = cur.getSuperclass();
                    }
                }
            }
            if (f != null) {
                return f.getInt(policy) == Display.DEFAULT_DISPLAY;
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static void initOemSafetyHandles(ClassLoader cl) {
        if (sOemSafetyInitDone || cl == null) {
            return;
        }
        sOemSafetyInitDone = true;
        try {
            Class<?> policyCls = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRatePolicyImpl", cl);
            try {
                Field f = policyCls.getDeclaredField("mDisplayInfo");
                f.setAccessible(true);
                sDisplayInfoField = f;
            } catch (Throwable ignored) {
            }
            try {
                Class<?> infoCls = XposedHelpers.findClass("android.view.DisplayInfo", cl);
                Field f = infoCls.getDeclaredField("state");
                f.setAccessible(true);
                sDisplayStateField = f;
            } catch (Throwable ignored) {
            }
            try {
                Class<?> obsCls = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRatePolicyImpl$SettingsObserver", cl);
                try {
                    Field f = obsCls.getDeclaredField("mDisplayPwmStatus");
                    f.setAccessible(true);
                    sPwmStatusField = f;
                } catch (Throwable ignored) {
                }
                try {
                    Field f = obsCls.getDeclaredField("mIpePencilState");
                    f.setAccessible(true);
                    sPencilStateField = f;
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
            }
            try {
                Class<?> dcCls = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRateDCController", cl);
                Method getInst = dcCls.getDeclaredMethod("getInstance");
                getInst.setAccessible(true);
                sDcControllerObj = getInst.invoke(null);
                Field lim = dcCls.getDeclaredField("mLimitMaxRefrashRateId");
                lim.setAccessible(true);
                sDcLimitField = lim;
            } catch (Throwable ignored) {
            }
            try {
                Class<?> coreCls = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRateCore", cl);
                Field vf = null;
                try {
                    vf = coreCls.getDeclaredField("mActiveVotes");
                } catch (NoSuchFieldException ignored) {
                    try {
                        vf = coreCls.getDeclaredField("mVotes");
                    } catch (NoSuchFieldException ignored2) {
                    }
                }
                if (vf != null) {
                    vf.setAccessible(true);
                    sCoreVotesField = vf;
                }
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Protects native OEM display timing for Display OFF/DOZE, DC Dimming limits, PWM eye-care,
     * stylus mode, and AOD/fingerprint-illumination/special-test votes (priorities 121/130/140/150).
     */
    private static boolean isOemSafetyGuardActive(Object policy) {
        Object p = (policy != null) ? policy : sPolicyImpl;
        try {
            if (p != null && sDisplayInfoField != null && sDisplayStateField != null) {
                Object info = sDisplayInfoField.get(p);
                if (info != null && sDisplayStateField.getInt(info) != Display.STATE_ON) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            if (sDcControllerObj != null && sDcLimitField != null && sDcLimitField.getInt(sDcControllerObj) > 0) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            Object obs = sSettingsObserver;
            if (obs != null) {
                if (sPwmStatusField != null && sPwmStatusField.getInt(obs) == 1) {
                    return true;
                }
                if (sPencilStateField != null && sPencilStateField.getInt(obs) == 1) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Object core = sRefreshRateCore;
            if (core != null && sCoreVotesField != null) {
                SparseArray<?> votes = (SparseArray<?>) sCoreVotesField.get(core);
                if (votes != null) {
                    for (int prio : NATIVE_SCENE_PRIORITIES) {
                        if (votes.get(prio) != null) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isCameraPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            return false;
        }
        String low = pkg.toLowerCase(Locale.US);
        return low.contains("camera") || low.contains("gcam") || low.contains("opencamera");
    }

    private static boolean isCameraOpeningSafe(Object policy) {
        if (policy == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(XposedHelpers.callMethod(policy, "isCameraOpening"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isKeepAwake144App(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            return false;
        }
        if ("com.op16.ufohztest".equals(pkg) || isCameraPackage(pkg)) {
            return true;
        }
        String low = pkg.toLowerCase(Locale.US);
        if (low.contains("antutu") || low.contains("geekbench") || low.contains("3dmark")
            || low.contains("gfxbench") || low.contains("pcmark") || low.contains("ludashi")
            || low.contains("ufohz") || low.contains("fpsmeter")) {
            return true;
        }
        Boolean cached = sKeepAwake144PkgCache.get(pkg);
        if (cached != null) {
            return cached.booleanValue();
        }
        boolean isGame = false;
        if (ctx != null) {
            try {
                ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
                if (ai != null) {
                    if (Build.VERSION.SDK_INT >= 26 && ai.category == ApplicationInfo.CATEGORY_GAME) {
                        isGame = true;
                    } else if ((ai.flags & ApplicationInfo.FLAG_IS_GAME) != 0) {
                        isGame = true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        sKeepAwake144PkgCache.put(pkg, Boolean.valueOf(isGame));
        return isGame;
    }

    /** Hard caps that also bound Settings.System.peak_refresh_rate (battery, thermal, fixed video cap). */
    private static float getHardCapHz() {
        float cap = 0.0f;
        if (sBatteryCapActive && sBatteryCapHz > 0) {
            cap = (float) sBatteryCapHz;
        }
        if (sThermalTriggerC > 0 && sThermalThrottleLatched && sThermalCapHz > 0) {
            float emerg = getThermalEmergencyC();
            if (sBatteryTempC <= 0.0f || sBatteryTempC < emerg) {
                float th = (float) sThermalCapHz;
                cap = (cap <= 0.0f) ? th : Math.min(cap, th);
            }
        }
        if (sVideoCapActive && sVideoAppHz > 0) {
            float vid = (float) sVideoAppHz;
            cap = (cap <= 0.0f) ? vid : Math.min(cap, vid);
        }
        return cap;
    }

    /** Effective policy cap including transient touch-idle LTPO downshifts (144/165/video -> 120 Hz -> 1 Hz). */
    private static float getActiveCapHz() {
        float cap = getHardCapHz();
        if (sVideoIdleLtpoActive && sVideoAppHz == 0 && sFrontIsVideoApp) {
            cap = (cap <= 0.0f) ? 120.0f : Math.min(cap, 120.0f);
        }
        if (sIdle144LtpoActive && sLtpo144IdleEnabled && sSettingMode == 4) {
            cap = (cap <= 0.0f) ? 120.0f : Math.min(cap, 120.0f);
        }
        if (sIdle165LtpoActive && shouldUseIdle165To120(sSettingMode)) {
            cap = (cap <= 0.0f) ? 120.0f : Math.min(cap, 120.0f);
        }
        return cap;
    }

    private static int applyActiveCapToMode(int candidateModeId) {
        float capHz = getActiveCapHz();
        if (capHz <= 0.0f || isAodMode(candidateModeId)) {
            return candidateModeId;
        }
        float curHz = (candidateModeId > 0) ? rateIndexToHz(candidateModeId) : 0.0f;
        if (curHz <= 0.0f || curHz > capHz + 0.5f) {
            int capMode = hzToRateIndex(Math.round(capHz));
            if (capMode > 0) {
                return capMode;
            }
        }
        return candidateModeId;
    }

    private static int resolveEffectiveSettingMode(ContentResolver cr, int rawMode) {
        if (!sPowerSaveActive) {
            return rawMode;
        }
        int psHz = sPowerSaveHz;
        if (psHz == 0) {
            return rawMode;
        }
        if (psHz == -1) {
            if (cr != null) {
                try {
                    int pre = Settings.System.getInt(cr, "power_save_pre_refresh_state", -1);
                    if (pre >= 0 && pre != 2) {
                        return pre;
                    }
                } catch (Throwable ignored) {
                }
                if (rawMode == 2) {
                    int choice = getSecureIntUser0(cr, KEY_CHOICE_RATE, 0);
                    if (choice >= 120) {
                        return hzToRateIndex(choice);
                    }
                }
            }
            return rawMode;
        }
        int psMode = hzToRateIndex(psHz);
        return (psMode > 0) ? psMode : rawMode;
    }

    private static int resolveAutoPreferredMode(int orig, Object policyOuter) {
        int targetHzInt = sAutoTargetHz;
        if (targetHzInt <= 0) {
            return orig;
        }
        if (isAodMode(orig)) {
            return orig;
        }
        if (policyOuter != null) {
            try {
                if (Boolean.TRUE.equals(XposedHelpers.callMethod(policyOuter, "isCameraOpening"))) {
                    return orig;
                }
            } catch (Throwable ignored) {
            }
        }
        int targetMode = hzToRateIndex(targetHzInt);
        float targetHz = rateIndexToHz(targetMode);
        if (targetHz <= 0.0f) {
            return orig;
        }
        if (orig == 2 && sAutoKeep60) {
            return 2;
        }
        if (orig > 0) {
            float origHz = rateIndexToHz(orig);
            if (origHz >= targetHz - 0.5f) {
                return orig;
            }
        }
        return targetMode;
    }

    /**
     * Lightweight RAM-only policy re-pick (<1 ms, zero SettingsProvider DB writes).
     * Used for touch-idle LTPO downshifts (144/165/video <-> 120 Hz).
     */
    private static void requestPolicyUpdateOnly(String reason) {
        Object policy = sPolicyImpl;
        if (policy != null) {
            try {
                XposedHelpers.callMethod(policy, "requestUpadate", reason);
                return;
            } catch (Throwable ignored) {
            }
        }
        triggerPolicyRefresh(reason);
    }

    /**
     * Registers a WindowManager PointerEventListener on primary DisplayContent (outside WM lock,
     * on main looper) so we distinguish finger-held (DOWN/MOVE) from finger-lifted (UP/CANCEL)
     * and wake from 144/165 Hz idle downshift on the very first touch pixel (<1 ms).
     */
    private static void attachPointerEventListenerIfReady(final Object policy) {
        if (sPointerListenerBound || policy == null || !isPrimaryDisplayPolicy(policy)) {
            return;
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                if (sPointerListenerBound) {
                    return;
                }
                try {
                    Object displayContent = XposedHelpers.getObjectField(policy, "mDisplayContent");
                    if (displayContent == null) {
                        return;
                    }
                    ClassLoader dcCl = displayContent.getClass().getClassLoader();
                    Class<?> listenerIface = Class.forName(
                        "android.view.WindowManagerPolicyConstants$PointerEventListener", false, dcCl
                    );
                    Method register = displayContent.getClass().getMethod("registerPointerEventListener", listenerIface);
                    Object proxy = Proxy.newProxyInstance(
                        listenerIface.getClassLoader(),
                        new Class<?>[]{listenerIface},
                        new InvocationHandler() {
                            @Override
                            public Object invoke(Object p, Method m, Object[] args) {
                                String name = m.getName();
                                if ("onPointerEvent".equals(name) && args != null && args.length > 0 && args[0] instanceof MotionEvent) {
                                    int action = ((MotionEvent) args[0]).getActionMasked();
                                    if (action == MotionEvent.ACTION_DOWN
                                        || action == MotionEvent.ACTION_POINTER_DOWN
                                        || action == MotionEvent.ACTION_MOVE) {
                                        boolean wasTouching = sFingerTouching;
                                        sFingerTouching = true;
                                        if (!wasTouching || sIdle144LtpoActive || sIdle165LtpoActive || sVideoIdleLtpoActive) {
                                            DdicOverclockController ctrl = sDdicController;
                                            if (ctrl != null) {
                                                ctrl.onPointerDown();
                                            }
                                        }
                                    } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                                        sFingerTouching = false;
                                        DdicOverclockController ctrl = sDdicController;
                                        if (ctrl != null) {
                                            ctrl.onPointerUp();
                                        }
                                    }
                                    return null;
                                }
                                if ("equals".equals(name)) {
                                    return Boolean.valueOf(p == (args != null && args.length > 0 ? args[0] : null));
                                }
                                if ("hashCode".equals(name)) {
                                    return Integer.valueOf(System.identityHashCode(p));
                                }
                                if ("toString".equals(name)) {
                                    return "OP16HzUnlock$PointerEventListener";
                                }
                                return null;
                            }
                        }
                    );
                    register.invoke(displayContent, proxy);
                    sPointerListenerBound = true;
                    XposedBridge.log(TAG + "Bound PointerEventListener on primary DisplayContent for instant 144/165Hz idle wake");
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "PointerEventListener bind skipped (using PMS fallback): " + t.getClass().getSimpleName());
                }
            }
        });
    }

    private static void triggerPolicyRefresh(String reason) {
        Object obs = sSettingsObserver;
        if (obs != null) {
            try {
                XposedHelpers.callMethod(obs, "onRefreshRateSettingChange", Boolean.TRUE);
            } catch (Throwable t) {
                XposedBridge.log(TAG + "triggerPolicyRefresh(obs," + reason + ") error: " + t);
            }
        }
        Object policy = sPolicyImpl;
        if (policy != null) {
            try {
                XposedHelpers.callMethod(policy, "requestUpadate", reason);
            } catch (Throwable ignored) {
            }
        }
        if (reason == null || (!reason.startsWith("ltpo144_") && !reason.startsWith("ltpo165_"))) {
            notifyDdicSettingsChanged(reason);
        }
    }

    private static int getSecureIntUser0(ContentResolver cr, String key, int defVal) {
        if (cr == null) {
            return defVal;
        }
        try {
            Object res = XposedHelpers.callStaticMethod(
                Settings.Secure.class, "getIntForUser",
                cr, key, Integer.valueOf(defVal), Integer.valueOf(0)
            );
            if (res instanceof Integer) {
                return ((Integer) res).intValue();
            }
        } catch (Throwable ignored) {
        }
        return Settings.Secure.getInt(cr, key, defVal);
    }

    private static void putSecureIntUser0(ContentResolver cr, String key, int value) {
        if (cr == null) {
            return;
        }
        try {
            XposedHelpers.callStaticMethod(
                Settings.Secure.class, "putIntForUser",
                cr, key, Integer.valueOf(value), Integer.valueOf(0)
            );
            return;
        } catch (Throwable ignored) {
        }
        Settings.Secure.putInt(cr, key, value);
    }

    private static Context resolveFragmentContext(Object fragObj, Object prefObj) {
        if (prefObj != null) {
            try {
                Object c = XposedHelpers.callMethod(prefObj, "getContext");
                if (c instanceof Context) {
                    return (Context) c;
                }
            } catch (Throwable ignored) {
            }
        }
        if (fragObj != null) {
            try {
                Object c = XposedHelpers.getObjectField(fragObj, "mContext");
                if (c instanceof Context) {
                    return (Context) c;
                }
            } catch (Throwable ignored) {
            }
            try {
                Object c = XposedHelpers.callMethod(fragObj, "getContext");
                if (c instanceof Context) {
                    return (Context) c;
                }
            } catch (Throwable ignored) {
            }
            try {
                Object c = XposedHelpers.callMethod(fragObj, "getActivity");
                if (c instanceof Context) {
                    return (Context) c;
                }
            } catch (Throwable ignored) {
            }
        }
        return resolveAnyContext(null);
    }

    private static void writeSelectedHighHzNow(ContentResolver cr, int hz, int modeIdx, float drmHz) {
        sApplyingChoiceHz.set(Boolean.TRUE);
        try {
            putSecureIntUser0(cr, KEY_CHOICE_RATE, hz);
            putSecureIntUser0(cr, KEY_REFRESH_MODE, modeIdx);
            try {
                if (drmHz > 0.0f) {
                    Settings.System.putFloat(cr, "peak_refresh_rate", drmHz);
                    // In Eco Render mode (default), keep min_refresh_rate=0.0f on non-OC modes so Android
                    // ContentDetection & adaptive render-rate scaling save battery; lock only on active DDIC OC or Strict mode.
                    boolean eco = true;
                    try {
                        eco = Settings.Global.getInt(cr, KEY_ECO_RENDER_MODE, 1) != 0;
                    } catch (Throwable ignored) {
                    }
                    boolean lockMin = isUnlockedHighMode(modeIdx) && (!eco || isSoftDdicOcRate(null, hz));
                    Settings.System.putFloat(cr, "min_refresh_rate", lockMin ? drmHz : 0.0f);
                }
            } catch (Throwable ignored) {
            }
        } finally {
            sApplyingChoiceHz.set(Boolean.FALSE);
        }
    }

    private static int applySelectedHighHz(
        Context ctx,
        Class<?> settingsUtilsCls,
        Object fragObj,
        Object prefObj,
        final int hz
    ) {
        final int modeIdx = resolveSettingsRateIndex(settingsUtilsCls, hz);
        boolean isSoftOc = isSoftDdicOcRate(ctx, hz);
        final float drmHz = isSoftOc ? (float) getSoftDdicBaseDrmHz(ctx) : (float) hz;
        final int seq = sPendingSettingsSeq.incrementAndGet();
        if (ctx != null) {
            final ContentResolver cr = ctx.getContentResolver();
            boolean needOp15PreRevert = isAA601Panel()
                && getSoftDdicOcHz(ctx) == 185
                && hz != 185
                && hz != 165
                && getSecureIntUser0(cr, KEY_REFRESH_MODE, 0) == 7
                && getSecureIntUser0(cr, KEY_CHOICE_RATE, 0) == 185;
            if (needOp15PreRevert) {
                // Step 1: revert 00 e1 -> 00 f0 -> 00 fc while STILL in mode=7 (60=06)
                sApplyingChoiceHz.set(Boolean.TRUE);
                try {
                    putSecureIntUser0(cr, KEY_CHOICE_RATE, 165);
                } finally {
                    sApplyingChoiceHz.set(Boolean.FALSE);
                }
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (sPendingSettingsSeq.get() != seq) {
                            return;
                        }
                        writeSelectedHighHzNow(cr, hz, modeIdx, drmHz);
                    }
                }, 360L);
            } else {
                writeSelectedHighHzNow(cr, hz, modeIdx, drmHz);
            }
        }
        if (prefObj != null) {
            try {
                XposedHelpers.callMethod(prefObj, "setAssignment", hz + hzUnitSuffix());
            } catch (Throwable ignored) {
            }
            try {
                XposedHelpers.callMethod(prefObj, "setValue", String.valueOf(hz));
            } catch (Throwable ignored) {
            }
        }
        if (fragObj != null) {
            try {
                XposedHelpers.callMethod(fragObj, "refreshOtherPref", Integer.valueOf(modeIdx));
            } catch (Throwable ignored) {
            }
        }
        XposedBridge.log(TAG + "Applied high Hz=" + hz + " -> mode=" + modeIdx + " drmHz=" + drmHz);
        return modeIdx;
    }

    private static Context resolveAnyContext(Context ctx) {
        if (ctx != null) {
            return ctx;
        }
        Context app = sAppContext;
        if (app != null) {
            return app;
        }
        try {
            Class<?> atCls = Class.forName("android.app.ActivityThread");
            Object curApp = XposedHelpers.callStaticMethod(atCls, "currentApplication");
            if (curApp instanceof Context) {
                return (Context) curApp;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int[] getSupportedHighRates(Context ctx) {
        int[] cached = sSupportedHighRates;
        if (cached != null) {
            return cached;
        }
        Context c = resolveAnyContext(ctx);
        if (c != null) {
            try {
                DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
                Display display = (dm != null) ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
                Display.Mode[] modes = (display != null) ? display.getSupportedModes() : null;
                if (modes != null && modes.length > 0) {
                    List<Integer> list = new ArrayList<>();
                    for (Display.Mode m : modes) {
                        int hz = Math.round(m.getRefreshRate());
                        if (hz >= 115 && !list.contains(Integer.valueOf(hz))) {
                            list.add(Integer.valueOf(hz));
                        }
                    }
                    if (!list.isEmpty()) {
                        Collections.sort(list);
                        int[] arr = new int[list.size()];
                        List<Integer> custom = new ArrayList<>();
                        for (int i = 0; i < list.size(); i++) {
                            int r = list.get(i).intValue();
                            arr[i] = r;
                            if (!isStandardColorOsHz(r)) {
                                custom.add(Integer.valueOf(r));
                            }
                        }
                        int[] customArr = new int[custom.size()];
                        for (int i = 0; i < custom.size(); i++) {
                            customArr[i] = custom.get(i).intValue();
                        }
                        sCustomDtboRates = customArr;
                        sSupportedHighRates = arr;
                        sMaxDrmHz = arr[arr.length - 1];
                        XposedBridge.log(TAG + "Detected hardware high rates=" + Arrays.toString(arr)
                            + " customDtbo=" + Arrays.toString(customArr)
                            + " maxDrmHz=" + sMaxDrmHz
                            + " isAA688=" + isAA688Panel()
                            + " isAA601=" + isAA601Panel());
                        return arr;
                    }
                }
            } catch (Throwable t) {
                XposedBridge.log(TAG + "getSupportedHighRates error: " + t);
            }
        }
        return new int[]{120, 144, 165};
    }

    private static int getMaxDrmHz(Context ctx) {
        if (sMaxDrmHz > 0) {
            return sMaxDrmHz;
        }
        int[] rates = getSupportedHighRates(ctx);
        return (rates.length > 0) ? rates[rates.length - 1] : 165;
    }

    private static boolean isStandardColorOsHz(int hz) {
        return hz == 30 || hz == 60 || hz == 72 || hz == 90 || hz == 120 || hz == 144 || hz == 165 || hz == 185;
    }

    private static int findCustomDtboRateId(int hz) {
        if (sSupportedHighRates == null) {
            getSupportedHighRates(null);
        }
        int[] custom = sCustomDtboRates;
        for (int i = 0; i < custom.length; i++) {
            if (Math.abs(custom[i] - hz) <= 1) {
                return 9 + i;
            }
        }
        return -1;
    }

    private static float getCustomDtboHzForId(int mode) {
        if (mode >= 9) {
            if (sSupportedHighRates == null) {
                getSupportedHighRates(null);
            }
            int idx = mode - 9;
            int[] custom = sCustomDtboRates;
            if (idx >= 0 && idx < custom.length) {
                return (float) custom[idx];
            }
        }
        return 0.0f;
    }

    private static boolean isHardwareDrmRate(Context ctx, int hz) {
        int[] drm = getSupportedHighRates(ctx);
        for (int r : drm) {
            if (Math.abs(r - hz) <= 1) {
                return true;
            }
        }
        return false;
    }

    private static boolean isExpDdicOcEnabled(Context ctx) {
        Context c = resolveAnyContext(ctx);
        if (c != null) {
            try {
                boolean enabled = Settings.Global.getInt(c.getContentResolver(), KEY_EXP_DDIC_OC, 0) != 0;
                sExpDdicOcEnabled = enabled;
                return enabled;
            } catch (Throwable ignored) {
            }
        }
        return sExpDdicOcEnabled;
    }

    private static int getSoftDdicOcHz(Context ctx) {
        int maxDrm = getMaxDrmHz(ctx);
        if (maxDrm >= 180 && maxDrm < 195 && !isHardwareDrmRate(ctx, 200)) {
            if (isOfficialAA688Panel() || (isExpDdicOcEnabled(ctx) && !isOfficialAA601Panel())) {
                return 200;
            }
        }
        if (maxDrm >= 160 && maxDrm < 180 && !isHardwareDrmRate(ctx, 185)) {
            if (isOfficialAA601Panel() || (isExpDdicOcEnabled(ctx) && !isOfficialAA688Panel())) {
                return 185;
            }
        }
        return 0;
    }

    private static int getSoftDdicBaseDrmHz(Context ctx) {
        int oc = getSoftDdicOcHz(ctx);
        if (oc == 200) {
            return 185;
        }
        if (oc == 185) {
            return 165;
        }
        return 0;
    }

    private static boolean isSoftDdicOcRate(Context ctx, int hz) {
        int oc = getSoftDdicOcHz(ctx);
        return oc > 0 && hz == oc;
    }

    private static int[] getMenuRates(Context ctx) {
        int[] drm = getSupportedHighRates(ctx);
        int softOc = getSoftDdicOcHz(ctx);
        if (softOc <= 0) {
            return drm;
        }
        for (int r : drm) {
            if (r == softOc) {
                return drm;
            }
        }
        int[] withOc = new int[drm.length + 1];
        System.arraycopy(drm, 0, withOc, 0, drm.length);
        withOc[drm.length] = softOc;
        return withOc;
    }

    private static boolean isValidHighChoice(Context ctx, int hz) {
        int[] menu = getMenuRates(ctx);
        for (int r : menu) {
            if (r == hz) {
                return true;
            }
        }
        return false;
    }

    private static String hzUnitSuffix() {
        String lang = Locale.getDefault().getLanguage();
        if ("ru".equals(lang) || "uk".equals(lang) || "be".equals(lang) || "kk".equals(lang)) {
            return " Гц";
        }
        return " Hz";
    }

    private static boolean isAodMode(int mode) {
        if (mode == 6) {
            return true;
        }
        if (mode <= 0) {
            return false;
        }
        float hz = rateIndexToHz(mode);
        return hz > 0.0f && Math.abs(hz - 30.0f) < 1.0f;
    }

    private static boolean isUnlockedHighMode(int mode) {
        if (mode <= 0) {
            return false;
        }
        return rateIndexToHz(mode) >= 135.0f;
    }

    private static boolean isHighRefreshMode(int mode) {
        if (mode <= 0) {
            return false;
        }
        return rateIndexToHz(mode) >= 115.0f;
    }

    private static int hzToRateIndexFallback(int hz) {
        switch (hz) {
            case 30: return 6;
            case 60: return 2;
            case 72: return 5;
            case 90: return 1;
            case 120: return 3;
            case 144: return 4;
            case 165: return 7;
            case 185: return 8;
            case 200: return 8;
            default: return 3;
        }
    }

    private static int hzToRateIndex(int hz) {
        // Software DDIC OC maps onto its base hardware DRM slot:
        // - OP16 AA688: 200 Hz -> 185 Hz DRM (modeId=8)
        // - OP15 AA601 (stock 165 Hz DRM): 185 Hz -> 165 Hz DRM (modeId=7)
        if (isSoftDdicOcRate(null, hz)) {
            return hzToRateIndex(getSoftDdicBaseDrmHz(null));
        }
        int customId = findCustomDtboRateId(hz);
        if (customId > 0) {
            return customId;
        }
        if (hz == 185) {
            return (getMaxDrmHz(null) >= 180) ? 8 : 7;
        }
        Class<?> utilsCls = sRrUtilsClass;
        if (utilsCls != null) {
            try {
                Object res = XposedHelpers.callStaticMethod(utilsCls, "getRefreshRateIdByRate", Float.valueOf((float) hz));
                if (res instanceof Integer) {
                    int id = ((Integer) res).intValue();
                    if (id > 0 && (hz <= 65 || id != 2) && (hz <= 125 || id != 3)) {
                        return id;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return hzToRateIndexFallback(hz);
    }

    private static float rateIndexToHz(int mode) {
        if (mode <= 0) {
            return 0.0f;
        }
        float customHz = getCustomDtboHzForId(mode);
        if (customHz > 0.0f) {
            return customHz;
        }
        if (mode == 8) {
            int maxDrm = getMaxDrmHz(null);
            return (maxDrm >= 180) ? 185.0f : (float) maxDrm;
        }
        Class<?> utilsCls = sRrUtilsClass;
        if (utilsCls != null) {
            try {
                Object res = XposedHelpers.callStaticMethod(utilsCls, "getRefreshRateById", Integer.valueOf(mode));
                if (res instanceof Float) {
                    float hz = ((Float) res).floatValue();
                    if (hz > 0.0f) {
                        return hz;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        switch (mode) {
            case 1: return 90.0f;
            case 2: return 60.0f;
            case 3: return 120.0f;
            case 4: return 144.0f;
            case 5: return 72.0f;
            case 6: return 30.0f;
            case 7: return 165.0f;
            case 8: return 185.0f;
            default: return 0.0f;
        }
    }

    private static int resolveSettingsRateIndex(Class<?> settingsUtilsCls, int hz) {
        if (isSoftDdicOcRate(null, hz)) {
            return resolveSettingsRateIndex(settingsUtilsCls, getSoftDdicBaseDrmHz(null));
        }
        int customId = findCustomDtboRateId(hz);
        if (customId > 0) {
            return customId;
        }
        if (hz == 185) {
            return (getMaxDrmHz(null) >= 180) ? 8 : 7;
        }
        if (settingsUtilsCls != null) {
            try {
                Object res = XposedHelpers.callStaticMethod(settingsUtilsCls, "hzToRateIndex", Integer.valueOf(hz));
                if (res instanceof Integer) {
                    int id = ((Integer) res).intValue();
                    if (id > 0 && (hz <= 65 || id != 2) && (hz <= 125 || id != 3)) {
                        return id;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return hzToRateIndexFallback(hz);
    }

    private static boolean isDdicOcRequested(ContentResolver cr) {
        int softOcHz = getSoftDdicOcHz(null);
        if (cr == null || softOcHz <= 0) {
            return false;
        }
        int rawMode = getSecureIntUser0(cr, KEY_REFRESH_MODE, 0);
        int effMode = resolveEffectiveSettingMode(cr, rawMode);
        sSettingMode = effMode;
        // Any active Thermal/Battery/Stock-Thermal cap below softOcHz cleanly reverts DDIC OC -> stock
        float minCapForOc = (float) (softOcHz - 1);
        float capHz = getActiveCapHz();
        if (capHz > 0.0f && capHz < minCapForOc) {
            return false;
        }
        if (sHighTempCapHz > 0.0f && sHighTempCapHz < minCapForOc) {
            return false;
        }
        if (sThermalTriggerC > 0 && sBatteryTempC >= getThermalEmergencyC()) {
            return false;
        }
        if (sPowerSaveActive) {
            if (sPowerSaveHz == softOcHz) {
                return true;
            }
            if (sPowerSaveHz != -1) {
                return false;
            }
        }
        if (effMode == 0 && sAutoTargetHz == softOcHz) {
            return true;
        }
        int choice = getSecureIntUser0(cr, KEY_CHOICE_RATE, getMaxDrmHz(null));
        float minBaseHz = (float) (getSoftDdicBaseDrmHz(null) - 5);
        return rateIndexToHz(effMode) >= minBaseHz && choice == softOcHz;
    }

    private static String normalizeHex(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.US).replaceAll("\\s+", " ");
    }

    private static void writeSysfs(String path, String content) throws IOException {
        if (content == null || content.trim().isEmpty()) {
            throw new IllegalArgumentException("Refusing to write empty string to " + path);
        }
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(path, false);
            fos.write(content.getBytes(StandardCharsets.US_ASCII));
            fos.flush();
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static String readSysfs(String path) throws IOException {
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(path);
            byte[] buf = new byte[256];
            int n = fis.read(buf);
            if (n <= 0) {
                return "";
            }
            return new String(buf, 0, n, StandardCharsets.US_ASCII).trim();
        } finally {
            if (fis != null) {
                try {
                    fis.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static boolean isOfficialAA688Panel() {
        Boolean cached = sIsAA688Panel;
        if (cached != null) {
            return cached.booleanValue();
        }
        try {
            String panelId = normalizeHex(readSysfs(PATH_PANEL_ID));
            if (panelId.isEmpty()) {
                return false;
            }
            boolean match = panelId.startsWith(AA688_PANEL_ID_PREFIX);
            sIsAA688Panel = Boolean.valueOf(match);
            XposedBridge.log(TAG + "Panel ID='" + panelId + "' -> OP16 AA688 200Hz OC=" + match);
            return match;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Panel ID read failed: " + t);
            return false;
        }
    }

    private static boolean isOfficialAA601Panel() {
        Boolean cached = sIsAA601Panel;
        if (cached != null) {
            return cached.booleanValue();
        }
        try {
            String panelId = normalizeHex(readSysfs(PATH_PANEL_ID));
            if (panelId.isEmpty()) {
                return false;
            }
            boolean match = panelId.startsWith(AA601_PANEL_ID_PREFIX)
                || panelId.startsWith(AD296_PANEL_ID_PREFIX);
            sIsAA601Panel = Boolean.valueOf(match);
            XposedBridge.log(TAG + "Panel ID='" + panelId + "' -> OP15 AA601/AD296 185Hz OC=" + match);
            return match;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Panel ID read failed: " + t);
            return false;
        }
    }

    private static boolean hasConfirmedFf5aA5Protocol() {
        if (isOfficialAA688Panel() || isOfficialAA601Panel()) {
            return true;
        }
        Boolean cached = sHasFf5aA5Protocol;
        if (cached != null) {
            return cached.booleanValue();
        }
        boolean matched = false;
        boolean cmdlineReadable = false;
        String panelNode = "";
        try {
            String cmdline = readSysfs("/proc/cmdline");
            if (!cmdline.isEmpty()) {
                cmdlineReadable = true;
            }
            int idx = cmdline.indexOf("msm_drm.dsi_display0=");
            if (idx >= 0) {
                int s = idx + "msm_drm.dsi_display0=".length();
                int e = s;
                while (e < cmdline.length()) {
                    char c = cmdline.charAt(e);
                    if (c == ':' || c == ' ' || c == '\t' || c == '\n') {
                        break;
                    }
                    e++;
                }
                panelNode = cmdline.substring(s, e).trim();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (!panelNode.isEmpty()) {
                String[] dtBases = new String[]{
                    "/proc/device-tree/soc",
                    "/sys/firmware/devicetree/base/soc"
                };
                outer:
                for (String base : dtBases) {
                    File socDir = new File(base);
                    File[] children = socDir.listFiles();
                    if (children == null) {
                        continue;
                    }
                    for (File mdp : children) {
                        if (mdp == null || !mdp.getName().startsWith("qcom,mdss_mdp")) {
                            continue;
                        }
                        File timingsDir = new File(new File(mdp, panelNode), "qcom,mdss-dsi-display-timings");
                        File[] timings = timingsDir.listFiles();
                        if (timings == null) {
                            continue;
                        }
                        for (File t : timings) {
                            File sw = new File(t, "qcom,mdss-dsi-timing-switch-command");
                            if (!sw.isFile() || sw.length() < 6 || sw.length() > 4096) {
                                continue;
                            }
                            try (FileInputStream fis = new FileInputStream(sw)) {
                                byte[] buf = new byte[(int) sw.length()];
                                int n = fis.read(buf);
                                for (int i = 0; i + 2 < n; i++) {
                                    if ((buf[i] & 0xFF) == 0xFF && (buf[i + 1] & 0xFF) == 0x5A && (buf[i + 2] & 0xFF) == 0xA5) {
                                        matched = true;
                                        break outer;
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (!matched) {
            try {
                String pid = normalizeHex(readSysfs(PATH_PANEL_ID));
                if (pid.startsWith(AD296_PANEL_ID_PREFIX)
                    || panelNode.contains("_A00")
                    || panelNode.contains("_A01")
                    || panelNode.contains("_A02")) {
                    matched = true;
                }
            } catch (Throwable ignored) {
            }
        }
        if (!matched && !cmdlineReadable && isExpDdicOcEnabled(null)) {
            // Unprivileged Settings UI process cannot read /proc/cmdline or DT under SELinux;
            // allow menu entry when experimental OC is explicitly enabled (system_server still enforces DT proof).
            matched = true;
        }
        sHasFf5aA5Protocol = Boolean.valueOf(matched);
        XposedBridge.log(TAG + "Experimental DDIC ff 5a a5 protocol check=" + matched + " (cmdline=" + cmdlineReadable + ")");
        return matched;
    }

    private static boolean isAA688Panel() {
        if (isOfficialAA688Panel()) {
            return true;
        }
        int maxDrm = getMaxDrmHz(null);
        return isExpDdicOcEnabled(null)
            && !isOfficialAA601Panel()
            && maxDrm >= 180 && maxDrm < 195
            && hasConfirmedFf5aA5Protocol();
    }

    private static boolean isAA601Panel() {
        if (isOfficialAA601Panel()) {
            return true;
        }
        int maxDrm = getMaxDrmHz(null);
        return isExpDdicOcEnabled(null)
            && !isOfficialAA688Panel()
            && maxDrm >= 160 && maxDrm < 180
            && hasConfirmedFf5aA5Protocol();
    }

    private static boolean isOp15FamilyPanel() {
        if (isOfficialAA601Panel()) {
            return true;
        }
        if (isOfficialAA688Panel()) {
            return false;
        }
        Boolean cached = sIsOp15FamilyPanel;
        if (cached != null) {
            return cached.booleanValue();
        }
        try {
            String panelId = normalizeHex(readSysfs(PATH_PANEL_ID));
            boolean match = panelId.startsWith(AA601_PANEL_ID_PREFIX)
                || panelId.startsWith(AD296_PANEL_ID_PREFIX);
            if (!match) {
                try {
                    String cmdline = readSysfs("/proc/cmdline");
                    if (cmdline.contains("_A0020_")) {
                        match = true;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (!match) {
                // Any non-AA688 ColorOS/OxygenOS 144 Hz / 165 Hz panel (OP15 revisions, OP15R/Ace 6T,
                // OP15T, Ace 6, Ace 5 Ultra, Turbo 6/6V, Nord 5, Pad 2 Pro/3) benefits from the same
                // OTI anti-drop guard on explicit fixed high modes (while preserving Auto/60Hz/Video/ADFR 1Hz).
                int maxDrm = getMaxDrmHz(null);
                if (maxDrm >= 140 && maxDrm < 180) {
                    match = true;
                }
            }
            sIsOp15FamilyPanel = Boolean.valueOf(match);
            XposedBridge.log(TAG + "Panel ID='" + panelId + "' -> OP15/144-165Hz family (OTI guard)=" + match);
            return match;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String extract7ByteTail(String normalizedHex) {
        if (normalizedHex == null) {
            return null;
        }
        String[] parts = normalizedHex.split(" ");
        if (parts.length < 7) {
            return null;
        }
        for (int i = 0; i < 7; i++) {
            if (parts[i].length() != 2) {
                return null;
            }
            for (int j = 0; j < 2; j++) {
                char c = parts[i].charAt(j);
                boolean isHex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
                if (!isHex) {
                    return null;
                }
            }
        }
        return parts[2] + " " + parts[3] + " " + parts[4] + " " + parts[5] + " " + parts[6];
    }

    private static boolean isPanelPowerOn() {
        try {
            String ps = readSysfs(PATH_POWER_STATUS);
            return ps.endsWith(":0") || ps.endsWith(": 0");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "power_status read failed: " + t);
            return false;
        }
    }

    private static int applyDdicOc(boolean enableOc, String reason) {
        int softOcHz = getSoftDdicOcHz(null);
        if (softOcHz == 200) {
            return applyDdicAA688_200Hz(enableOc, reason);
        }
        if (softOcHz == 185) {
            return applyDdicAA601_185Hz(enableOc, reason);
        }
        return SYNC_ABORTED;
    }

    private static int applyDdicAA688_200Hz(boolean enable200Hz, String reason) {
        if (!isAA688Panel()) {
            return SYNC_ABORTED;
        }
        if (!isPanelPowerOn()) {
            return SYNC_NOT_READY;
        }
        synchronized (DDIC_LOCK) {
            boolean page22Entered = false;
            try {
                // Verify panel is fully awake (Display ON + Sleep Out + Normal Mode = 0x9C)
                writeSysfs(PATH_WRITE_PANEL_REG, CMD_READ_0A);
                String p0a = normalizeHex(readSysfs(PATH_WRITE_PANEL_REG));
                if (!p0a.startsWith("9c")) {
                    return SYNC_NOT_READY;
                }

                // Switch to Page 0x22 (always restored to Page 0x00 in finally)
                writeSysfs(PATH_WRITE_PANEL_REG, CMD_PAGE_22);
                page22Entered = true;

                writeSysfs(PATH_WRITE_PANEL_REG, CMD_READ_D8);
                String curD8 = normalizeHex(readSysfs(PATH_WRITE_PANEL_REG));
                if (curD8.isEmpty() || curD8.startsWith("00 00 00 00")) {
                    return SYNC_NOT_READY;
                }
                boolean isOfficial = isOfficialAA688Panel();
                boolean isStock = isOfficial ? curD8.startsWith(D8_PREFIX_STOCK) : curD8.startsWith("00 ee 00 10");
                boolean isKnownOc = isOfficial
                    ? (curD8.startsWith(D8_PREFIX_200HZ)
                        || curD8.startsWith(D8_PREFIX_LEGACY_DC)
                        || curD8.startsWith(D8_PREFIX_LEGACY_DE))
                    : curD8.startsWith("00 dd 00 10");
                if (!isStock && !isKnownOc) {
                    XposedBridge.log(TAG + "DDIC guard abort (" + reason + "): unexpected P22 0xD8='" + curD8 + "'");
                    return SYNC_ABORTED;
                }

                String tail = isOfficial ? "00 10 24 1a 15" : extract7ByteTail(curD8);
                if (tail == null) {
                    XposedBridge.log(TAG + "DDIC guard abort (" + reason + "): malformed P22 0xD8='" + curD8 + "'");
                    return SYNC_ABORTED;
                }
                String exactOc = "00 dd " + tail;
                String exactStock = "00 ee " + tail;
                String cmdOc = isOfficial ? CMD_SET_D8_200HZ : ("d8 " + exactOc + "\n");
                String cmdStock = isOfficial ? CMD_SET_D8_STOCK : ("d8 " + exactStock + "\n");

                if (enable200Hz) {
                    if (curD8.startsWith(exactOc)) {
                        return SYNC_OK_ALREADY;
                    }
                    writeSysfs(PATH_WRITE_PANEL_REG, cmdOc);
                    writeSysfs(PATH_WRITE_PANEL_REG, CMD_READ_D8);
                    String verify = normalizeHex(readSysfs(PATH_WRITE_PANEL_REG));
                    XposedBridge.log(TAG + "DDIC 200Hz APPLIED (" + reason + "): " + curD8 + " -> " + verify);
                    return verify.startsWith(exactOc) ? SYNC_OK_APPLIED : SYNC_NOT_READY;
                } else {
                    if (curD8.startsWith(exactStock)) {
                        return SYNC_OK_ALREADY;
                    }
                    writeSysfs(PATH_WRITE_PANEL_REG, cmdStock);
                    writeSysfs(PATH_WRITE_PANEL_REG, CMD_READ_D8);
                    String verify = normalizeHex(readSysfs(PATH_WRITE_PANEL_REG));
                    XposedBridge.log(TAG + "DDIC 200Hz REVERTED (" + reason + "): " + curD8 + " -> " + verify);
                    return verify.startsWith(exactStock) ? SYNC_OK_APPLIED : SYNC_NOT_READY;
                }
            } catch (Throwable t) {
                XposedBridge.log(TAG + "applyDdicAA688_200Hz(" + enable200Hz + ", " + reason + ") error: " + t);
                return SYNC_NOT_READY;
            } finally {
                if (page22Entered) {
                    try {
                        writeSysfs(PATH_WRITE_PANEL_REG, CMD_PAGE_00);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "CRITICAL: failed to restore Page 0x00: " + t);
                    }
                }
            }
        }
    }

    private static int applyDdicAA601_185Hz(boolean enable185Hz, String reason) {
        if (!isAA601Panel()) {
            return SYNC_ABORTED;
        }
        if (!isPanelPowerOn()) {
            return SYNC_NOT_READY;
        }
        synchronized (DDIC_LOCK) {
            boolean page22Entered = false;
            try {
                // Verify panel is fully awake (Display ON + Sleep Out + Normal Mode = 0x9C)
                writeSysfs(PATH_WRITE_PANEL_REG, CMD_READ_0A);
                String p0a = normalizeHex(readSysfs(PATH_WRITE_PANEL_REG));
                if (!p0a.startsWith("9c")) {
                    return SYNC_NOT_READY;
                }

                // CRITICAL hardware guard on AA601 (98 04 01):
                // P22 0xD9 ONLY latches into the 165 Hz hardware timing engine while reg 0x60 == 06 (165 Hz).
                // Writing P22 0xD9 while in 144/120/90/60 Hz (0x60 = 04/00/02) glitches the active timing
                // (144->72 Hz / 120->115 Hz) AND fails to unlatch 00 e1 from the 165 Hz slot!
                writeSysfs(PATH_WRITE_PANEL_REG, CMD_READ_60);
                String p60 = normalizeHex(readSysfs(PATH_WRITE_PANEL_REG));
                if (!p60.startsWith("06")) {
                    if (enable185Hz) {
                        return SYNC_NOT_READY;
                    }
                    if (sLastAppliedAA601Oc || sAA601PendingRevertOn165) {
                        sAA601PendingRevertOn165 = true;
                        XposedBridge.log(TAG + "DDIC 185Hz revert DEFERRED (0x60=" + p60 + ", not 06; " + reason + ")");
                        return SYNC_DEFERRED_OFF_165;
                    }
                    return SYNC_OK_ALREADY;
                }

                // Switch to Page 0x22 (always restored to Page 0x00 before sleep and in finally)
                writeSysfs(PATH_WRITE_PANEL_REG, CMD_PAGE_22);
                page22Entered = true;

                writeSysfs(PATH_WRITE_PANEL_REG, CMD_READ_D9);
                String curD9 = normalizeHex(readSysfs(PATH_WRITE_PANEL_REG));
                if (curD9.isEmpty() || curD9.startsWith("00 00 00 00")) {
                    return SYNC_NOT_READY;
                }
                boolean isOfficial = isOfficialAA601Panel();
                boolean isStock = isOfficial ? curD9.startsWith(D9_PREFIX_STOCK) : curD9.startsWith("00 fc 11 10");
                boolean isKnownOc = isOfficial
                    ? (curD9.startsWith(D9_PREFIX_185HZ)
                        || curD9.startsWith(D9_PREFIX_MID)
                        || curD9.startsWith(D9_PREFIX_LEGACY_EE)
                        || curD9.startsWith(D9_PREFIX_ALT_E2))
                    : (curD9.startsWith("00 e1 11 10") || curD9.startsWith("00 f0 11 10"));
                if (!isStock && !isKnownOc) {
                    XposedBridge.log(TAG + "DDIC guard abort (" + reason + "): unexpected P22 0xD9='" + curD9 + "'");
                    return SYNC_ABORTED;
                }

                String tail = isOfficial ? "11 10 30 18 18" : extract7ByteTail(curD9);
                if (tail == null) {
                    XposedBridge.log(TAG + "DDIC guard abort (" + reason + "): malformed P22 0xD9='" + curD9 + "'");
                    return SYNC_ABORTED;
                }
                String exactOc = "00 e1 " + tail;
                String exactMid = "00 f0 " + tail;
                String exactStock = "00 fc " + tail;
                String cmdMid = isOfficial ? CMD_SET_D9_MID : ("d9 " + exactMid + "\n");
                String cmdOc = isOfficial ? CMD_SET_D9_185HZ : ("d9 " + exactOc + "\n");
                String cmdStock = isOfficial ? CMD_SET_D9_STOCK : ("d9 " + exactStock + "\n");

                if (enable185Hz && curD9.startsWith(exactOc) && sLastAppliedAA601Oc) {
                    sAA601PendingRevertOn165 = false;
                    return SYNC_OK_ALREADY;
                }
                if (!enable185Hz && !sLastAppliedAA601Oc && !sAA601PendingRevertOn165 && curD9.startsWith(exactStock)) {
                    return SYNC_OK_ALREADY;
                }
                // Bidirectional 2-step 110 ms ramp via 0xF0 (5.75 ms) strictly inside 0x60 == 06:
                // - UP   (165 -> 185.5 Hz): 00 fc -> 00 f0 (110 ms) -> 00 e1 (-5.0% / -6.2%)
                // - DOWN (185.5 -> 165 Hz): 00 e1 -> 00 f0 (110 ms) -> 00 fc (+6.7% / +5.0%)
                // Always restore Page 0x00 before sleeping and re-verify 0x0A==9c & 0x60==06 after sleep.
                boolean needMidRamp = !curD9.startsWith("00 f0 11 10")
                    && (enable185Hz || !curD9.startsWith(exactStock) || sLastAppliedAA601Oc || sAA601PendingRevertOn165);
                if (needMidRamp) {
                    writeSysfs(PATH_WRITE_PANEL_REG, cmdMid);
                    writeSysfs(PATH_WRITE_PANEL_REG, CMD_PAGE_00);
                    page22Entered = false;
                    try {
                        Thread.sleep(110L);
                    } catch (InterruptedException ignored) {
                    }
                    if (!isPanelPowerOn()) {
                        return SYNC_NOT_READY;
                    }
                    writeSysfs(PATH_WRITE_PANEL_REG, CMD_READ_0A);
                    if (!normalizeHex(readSysfs(PATH_WRITE_PANEL_REG)).startsWith("9c")) {
                        return SYNC_NOT_READY;
                    }
                    writeSysfs(PATH_WRITE_PANEL_REG, CMD_READ_60);
                    String p60After = normalizeHex(readSysfs(PATH_WRITE_PANEL_REG));
                    if (!p60After.startsWith("06")) {
                        if (!enable185Hz) {
                            sAA601PendingRevertOn165 = true;
                            XposedBridge.log(TAG + "DDIC 185Hz revert DEFERRED after 00 f0 (0x60=" + p60After + "; " + reason + ")");
                            return SYNC_DEFERRED_OFF_165;
                        }
                        return SYNC_NOT_READY;
                    }
                    writeSysfs(PATH_WRITE_PANEL_REG, CMD_PAGE_22);
                    page22Entered = true;
                }
                String targetCmd = enable185Hz ? cmdOc : cmdStock;
                String targetExact = enable185Hz ? exactOc : exactStock;
                writeSysfs(PATH_WRITE_PANEL_REG, targetCmd);
                writeSysfs(PATH_WRITE_PANEL_REG, CMD_READ_D9);
                String verify = normalizeHex(readSysfs(PATH_WRITE_PANEL_REG));
                boolean ok = verify.startsWith(targetExact);
                if (ok) {
                    sLastAppliedAA601Oc = enable185Hz;
                    sAA601PendingRevertOn165 = false;
                }
                XposedBridge.log(TAG + "DDIC 185Hz " + (enable185Hz ? "APPLIED" : "REVERTED")
                    + (needMidRamp ? " (via 00 f0)" : "")
                    + " (" + reason + "): " + curD9 + " -> " + verify);
                return ok ? SYNC_OK_APPLIED : SYNC_NOT_READY;
            } catch (Throwable t) {
                XposedBridge.log(TAG + "applyDdicAA601_185Hz(" + enable185Hz + ", " + reason + ") error: " + t);
                return SYNC_NOT_READY;
            } finally {
                if (page22Entered) {
                    try {
                        writeSysfs(PATH_WRITE_PANEL_REG, CMD_PAGE_00);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "CRITICAL: failed to restore Page 0x00: " + t);
                    }
                }
            }
        }
    }

    private static void ensureDdicController(Context ctx) {
        if (sDdicController != null || ctx == null) {
            return;
        }
        synchronized (INIT_LOCK) {
            if (sDdicController != null) {
                return;
            }
            DdicOverclockController ctrl = null;
            try {
                Context appCtx = ctx.getApplicationContext();
                if (appCtx == null) {
                    appCtx = ctx;
                }
                sAppContext = appCtx;
                try {
                    Settings.Global.putInt(appCtx.getContentResolver(), KEY_HOOK_ALIVE_CODE, HOOK_VERSION_CODE);
                } catch (Throwable ignored) {
                }
                getSupportedHighRates(appCtx);
                sWantDdicOc = isDdicOcRequested(appCtx.getContentResolver());
                ctrl = new DdicOverclockController(appCtx);
                ctrl.start();
                sDdicController = ctrl;
                syncTouchIdlePause(shouldPauseTouchIdle());
                XposedBridge.log(TAG + "DdicOverclockController initialized (wantOc=" + sWantDdicOc
                    + ", softOcHz=" + getSoftDdicOcHz(appCtx) + ")");
            } catch (Throwable t) {
                if (ctrl != null) {
                    ctrl.stop();
                }
                XposedBridge.log(TAG + "DdicOverclockController init failed: " + t);
            }
        }
    }

    private static boolean shouldPauseTouchIdle() {
        // Never fight OEM safety guards (display OFF/DOZE, DC Dimming, PWM eye-care, stylus, AOD/fingerprint illumination)
        if (isOemSafetyGuardActive(sPolicyImpl)) {
            return false;
        }
        // In active video players (Smart Video Idle or fixed 60/90/120 cap or native 120/90 Hz Smart mode),
        // OTI MUST stay enabled so ColorOS locks 60fps video cleanly to 60 Hz instead of bouncing 30<->120/165.
        if (sVideoIdleLtpoActive) {
            return false;
        }
        if (sVideoCapActive && sVideoAppHz > 0) {
            return false;
        }
        // During Smart Idle LTPO in 144 Hz or stock 165 Hz mode (dropped to 120 Hz idle slot), allow full native 1-120 Hz LTPO
        if (sIdle144LtpoActive && sLtpo144IdleEnabled && sSettingMode == 4) {
            return false;
        }
        if (sIdle165LtpoActive && shouldUseIdle165To120(sSettingMode)) {
            return false;
        }
        if (sVideoAppHz == 0 && sFrontIsVideoApp && !sWantDdicOc && (sSettingMode == 3 || sSettingMode == 1)) {
            return false;
        }
        if (sWantDdicOc) {
            return true;
        }
        // On OnePlus 15 / 144-165 Hz ColorOS panels:
        // - In Eco Render mode (default), keep ColorOS OTI ENABLED in ordinary apps (Telegram, browsers,
        //   reading, launcher) so GPU/SurfaceFlinger scale down renderRate during pauses (much cooler & better battery).
        // - Pause OTI ONLY for games, UfoHzTest, and benchmarks (isKeepAwake144App), OR if user explicitly disabled Eco mode.
        if (!isOp15FamilyPanel()) {
            return false;
        }
        if (sPowerSaveActive && sPowerSaveHz == 0) {
            return false;
        }
        float cap = getActiveCapHz();
        if (cap > 0.0f && cap <= 60.5f) {
            return false;
        }
        int mode = sSettingMode;
        boolean highFixed = (mode == 1 || mode == 3 || mode == 4 || mode == 7 || mode >= 8);
        if (!highFixed) {
            return false;
        }
        if (!sEcoRenderMode) {
            return true;
        }
        return isKeepAwake144App(sAppContext, sFrontPkg);
    }

    private static void replayNativeTouchIdleAsync() {
        final Object mgr = sExternalRrMgr;
        final Object sfCtrl = sSfVrrController;
        if (mgr == null || sfCtrl == null) {
            return;
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    boolean nativePause = false;
                    if (sExtNativePauseField != null) {
                        nativePause = sExtNativePauseField.getBoolean(mgr);
                    }
                    if (sSfSendTouchIdlePause != null) {
                        sSfSendTouchIdlePause.invoke(sfCtrl, Boolean.valueOf(nativePause));
                    }
                    if (sExtHandleTouchIdleConfig != null) {
                        sExtHandleTouchIdleConfig.invoke(mgr, Boolean.FALSE);
                    }
                    if (sSfSendTouchIdlePause != null) {
                        sSfSendTouchIdlePause.invoke(sfCtrl, Boolean.valueOf(nativePause));
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static void syncTouchIdlePause(boolean pause) {
        Object mgr = sExternalRrMgr;
        if (mgr == null) {
            return;
        }
        Boolean prev = sLastOtiPaused;
        if (prev != null && prev.booleanValue() == pause) {
            return;
        }
        try {
            XposedHelpers.callMethod(mgr, "notifyDisableOtiMode", Boolean.valueOf(pause));
            sLastOtiPaused = Boolean.valueOf(pause);
            replayNativeTouchIdleAsync();
        } catch (Throwable t) {
            XposedBridge.log(TAG + "syncTouchIdlePause(" + pause + ") error: " + t);
        }
    }

    private static void notifyDdicSettingsChanged(String reason) {
        DdicOverclockController ctrl = sDdicController;
        if (ctrl != null) {
            ctrl.scheduleSettingsSync(reason, 180L);
        }
    }

    private static float readLiveBatteryTempC() {
        Context ctx = sAppContext;
        if (ctx != null) {
            try {
                Intent sticky = ctx.registerReceiver(null, FILTER_BATTERY);
                if (sticky != null) {
                    int tenths = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                    if (tenths > 0) {
                        float t = tenths / 10.0f;
                        sBatteryTempC = t;
                        return t;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return sBatteryTempC;
    }

    private static void reevaluateHighTempVote(String reason) {
        float tempC = readLiveBatteryTempC();
        float triggerC = (float) sThermalTriggerC;
        float releaseC = getThermalReleaseC();
        if (sThermalTriggerC <= 0) {
            sThermalThrottleLatched = false;
        } else if (tempC > 0.0f && tempC < releaseC) {
            sThermalThrottleLatched = false;
        }
        Object policy = sPolicyImpl;
        if (policy != null && sLastRawHighTempStatus > 0) {
            try {
                XposedHelpers.callMethod(
                    policy,
                    "setHighTemperatureStatus",
                    Integer.valueOf(sLastRawHighTempStatus),
                    Integer.valueOf(sLastRawHighTempRateArg)
                );
            } catch (Throwable t) {
                XposedBridge.log(TAG + "reevaluateHighTempVote(" + reason + ") via policy failed: " + t);
            }
        }
        // Fallback if a stale PRIORITY_HIGH_TEMPERATURE vote survived mode switch or config change
        Object core = sRefreshRateCore;
        if (core != null && sThermalTriggerC > 0 && sHighTempCapHz > 0.0f && tempC > 0.0f && tempC < triggerC && !sThermalThrottleLatched) {
            try {
                Object lock = null;
                try {
                    lock = XposedHelpers.getObjectField(core, "mLock");
                } catch (Throwable ignored) {
                }
                if (lock != null) {
                    synchronized (lock) {
                        XposedHelpers.callMethod(core, "updateVoteLocked", Integer.valueOf(PRIORITY_HIGH_TEMPERATURE), null);
                    }
                } else {
                    synchronized (core) {
                        XposedHelpers.callMethod(core, "updateVoteLocked", Integer.valueOf(PRIORITY_HIGH_TEMPERATURE), null);
                    }
                }
                XposedBridge.log(TAG + "Cleared stale thermal cap (" + reason + ") at " + tempC + "C");
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Direct clear stale thermal cap(" + reason + ") failed: " + t);
            }
        }
    }

    private static void onBatteryIntentUpdated(Intent intent, boolean allowRefresh) {
        if (intent == null) {
            return;
        }
        boolean policyChanged = false;

        // 1. Update battery level % & charging state for Low-Battery Auto-Cap
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (level >= 0 && scale > 0) {
            int pct = Math.max(0, Math.min(100, (level * 100) / scale));
            int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            boolean charging = (plugged != 0) || (status == BatteryManager.BATTERY_STATUS_CHARGING);
            sBatteryLevelPct = pct;
            sBatteryCharging = charging;

            boolean prevBatCap = sBatteryCapActive;
            boolean nextBatCap = prevBatCap;
            int thresh = sBatteryThresholdPct;
            if (thresh <= 0 || charging) {
                nextBatCap = false;
            } else if (!prevBatCap && pct <= thresh) {
                nextBatCap = true;
            } else if (prevBatCap && pct >= thresh + 2) {
                nextBatCap = false;
            }
            if (nextBatCap != prevBatCap) {
                sBatteryCapActive = nextBatCap;
                policyChanged = true;
                XposedBridge.log(TAG + "Battery cap " + (nextBatCap ? "ACTIVE" : "CLEARED")
                    + " (level=" + pct + "%, charging=" + charging + ", thresh=" + thresh + "%, cap=" + sBatteryCapHz + "Hz)");
            }
        }

        // 2. Update battery temperature for customizable Thermal Control
        int tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        if (tenths > 0) {
            float tempC = tenths / 10.0f;
            sBatteryTempC = tempC;
            if (sThermalTriggerC > 0) {
                float triggerC = (float) sThermalTriggerC;
                float releaseC = getThermalReleaseC();
                boolean prevLatched = sThermalThrottleLatched;
                boolean nextLatched = prevLatched;
                if (!prevLatched && tempC >= triggerC) {
                    nextLatched = true;
                } else if (prevLatched && tempC < releaseC) {
                    nextLatched = false;
                }
                boolean staleCapBelowRelease = (!nextLatched && sHighTempCapHz > 0.0f && tempC < releaseC);
                if (nextLatched != prevLatched || staleCapBelowRelease) {
                    sThermalThrottleLatched = nextLatched;
                    policyChanged = true;
                    XposedBridge.log(TAG + "Thermal latch " + (nextLatched ? "ACTIVE" : "CLEARED")
                        + " (temp=" + tempC + "C, trigger=" + triggerC + "C, cap=" + sThermalCapHz + "Hz)");
                    if (allowRefresh) {
                        reevaluateHighTempVote("battery_" + tempC + "C");
                    }
                }
            } else {
                sThermalThrottleLatched = false;
            }
        }

        if (policyChanged && allowRefresh) {
            // If battery/thermal cap is dropping OP15 out of 185 Hz, revert 00 e1 -> 00 f0 -> 00 fc
            // inside 0x60=06 FIRST before triggerPolicyRefresh switches the DRM timing!
            DdicOverclockController ctrl = sDdicController;
            if (isAA601Panel() && (sLastAppliedAA601Oc || (ctrl != null && ctrl.mDdic200Active))) {
                ContentResolver cr = (sAppContext != null) ? sAppContext.getContentResolver() : null;
                if (cr != null && !isDdicOcRequested(cr)) {
                    int r = applyDdicAA601_185Hz(false, "pre_battery_cap");
                    if (ctrl != null && (r == SYNC_OK_APPLIED || r == SYNC_OK_ALREADY)) {
                        ctrl.mDdic200Active = false;
                        ctrl.mDdicRevertConfirmed = true;
                    }
                }
            }
            triggerPolicyRefresh("battery_state_change");
        }
    }

    private static final class DdicOverclockController {
        // Start at 350ms so qcom,mdss-dsi-on-command (~160ms with Sleep Out 120ms) is always finished
        private static final long[] WAKE_RETRY_DELAYS_MS = new long[]{350L, 750L, 1400L};

        private final Context mContext;
        private final ContentResolver mResolver;
        private final HandlerThread mThread;
        private final Handler mHandler;

        private volatile boolean mDdic200Active = false;
        private volatile boolean mNeedRevertOnWake = false;
        private volatile boolean mDdicRevertConfirmed = false;
        private int mLastDisplayState = Display.STATE_UNKNOWN;
        private int mWakeSeq = 0;
        private boolean mWakeEpochConfirmed = false;
        private long mLastWakeStartMs = 0L;
        private Runnable mPendingSettingsSync = null;
        private final Runnable mIdle144Runnable = new Runnable() {
            @Override
            public void run() {
                if (!sLtpo144IdleEnabled || sSettingMode != 4 || sIdle144LtpoActive || sFingerTouching) {
                    return;
                }
                if (mLastDisplayState != Display.STATE_ON && mLastDisplayState != Display.STATE_UNKNOWN) {
                    return;
                }
                if (SystemClock.uptimeMillis() - sLastTouchResetMs < LTPO_144_IDLE_DELAY_MS - 100L) {
                    long rem = LTPO_144_IDLE_DELAY_MS - (SystemClock.uptimeMillis() - sLastTouchResetMs);
                    mHandler.postDelayed(this, Math.max(120L, rem));
                    return;
                }
                if (isKeepAwake144App(mContext, sFrontPkg) || isCameraOpeningSafe(sPolicyImpl) || isOemSafetyGuardActive(sPolicyImpl)) {
                    return;
                }
                sIdle144LtpoActive = true;
                if (sLtpo144LogCount < 5) {
                    sLtpo144LogCount++;
                    XposedBridge.log(TAG + "LTPO 144Hz idle -> 120Hz native LTPO (1Hz), pkg=" + sFrontPkg);
                }
                if (sEcoRenderMode) {
                    requestPolicyUpdateOnly("ltpo144_idle");
                } else {
                    triggerPolicyRefresh("ltpo144_idle");
                }
            }
        };
        private final Runnable mIdle165Runnable = new Runnable() {
            @Override
            public void run() {
                if (sIdle165LtpoActive || sFingerTouching || !shouldUseIdle165To120(sSettingMode)) {
                    return;
                }
                if (mLastDisplayState != Display.STATE_ON && mLastDisplayState != Display.STATE_UNKNOWN) {
                    return;
                }
                long sinceTouch = SystemClock.uptimeMillis() - sLastTouchResetMs;
                if (sinceTouch < LTPO_165_IDLE_DELAY_MS - 100L) {
                    mHandler.postDelayed(this, Math.max(150L, LTPO_165_IDLE_DELAY_MS - sinceTouch));
                    return;
                }
                if (isKeepAwake144App(mContext, sFrontPkg) || isCameraOpeningSafe(sPolicyImpl) || isOemSafetyGuardActive(sPolicyImpl)) {
                    return;
                }
                sIdle165LtpoActive = true;
                if (sLtpo165LogCount < 5) {
                    sLtpo165LogCount++;
                    XposedBridge.log(TAG + "LTPO 165Hz stock idle -> 120Hz native LTPO (1Hz), pkg=" + sFrontPkg);
                }
                requestPolicyUpdateOnly("ltpo165_idle");
            }
        };
        private final Runnable mIdleVideoRunnable = new Runnable() {
            @Override
            public void run() {
                if (sVideoIdleLtpoActive || sFingerTouching || !shouldUseSmartVideoIdle(sSettingMode)) {
                    return;
                }
                if (mLastDisplayState != Display.STATE_ON && mLastDisplayState != Display.STATE_UNKNOWN) {
                    return;
                }
                long sinceTouch = SystemClock.uptimeMillis() - sLastTouchResetMs;
                if (sinceTouch < LTPO_VIDEO_IDLE_DELAY_MS - 100L) {
                    mHandler.postDelayed(this, Math.max(150L, LTPO_VIDEO_IDLE_DELAY_MS - sinceTouch));
                    return;
                }
                if (isCameraOpeningSafe(sPolicyImpl)) {
                    return;
                }
                // On OP15 AA601 (185 Hz DDIC OC): unlatch 00 e1 -> 00 f0 (110ms) -> 00 fc strictly inside 0x60=06
                // BEFORE switching DRM to 120 Hz native LTPO!
                if (isAA601Panel() && (sLastAppliedAA601Oc || mDdic200Active)) {
                    int r = applyDdicAA601_185Hz(false, "video_idle_pre");
                    if (r == SYNC_OK_APPLIED || r == SYNC_OK_ALREADY) {
                        mDdic200Active = false;
                        mDdicRevertConfirmed = true;
                    }
                    // If the user touched the screen or left the video app during the 110ms ramp, abort idle!
                    if (!shouldUseSmartVideoIdle(sSettingMode)
                        || (SystemClock.uptimeMillis() - sLastTouchResetMs < LTPO_VIDEO_IDLE_DELAY_MS - 100L)) {
                        scheduleSettingsSync("video_idle_aborted", 60L);
                        return;
                    }
                } else if (isAA688Panel() && mDdic200Active) {
                    int r = applyDdicAA688_200Hz(false, "video_idle_pre");
                    if (r == SYNC_OK_APPLIED || r == SYNC_OK_ALREADY) {
                        mDdic200Active = false;
                        mDdicRevertConfirmed = true;
                    }
                }
                sVideoIdleLtpoActive = true;
                if (sVideoIdleLogCount < 8) {
                    sVideoIdleLogCount++;
                    XposedBridge.log(TAG + "Smart Video Idle -> 120Hz native LTPO (60/30/1Hz), pkg=" + sFrontPkg);
                }
                triggerPolicyRefresh("video_idle_enter");
            }
        };

        DdicOverclockController(Context ctx) {
            mContext = ctx;
            mResolver = ctx.getContentResolver();
            mThread = new HandlerThread("OP16HzOC");
            mThread.start();
            mHandler = new Handler(mThread.getLooper());
        }

        void stop() {
            try {
                mThread.quitSafely();
            } catch (Throwable ignored) {
            }
        }

        void start() {
            // 1. Observe choice_mode_rate, oplus_customize_screen_refresh_rate, and live policy config keys
            ContentObserver observer = new ContentObserver(mHandler) {
                @Override
                public void onChange(boolean selfChange) {
                    onRateSettingUriChanged(null);
                }

                @Override
                public void onChange(boolean selfChange, Uri uri) {
                    onRateSettingUriChanged(uri);
                }

                private void onRateSettingUriChanged(Uri uri) {
                    // Fast 20 ms revert when choice_mode_rate drops away from OP15 185 Hz while staying in mode=7 (60=06)
                    boolean fastAa601Revert = isAA601Panel()
                        && (mDdic200Active || sLastAppliedAA601Oc)
                        && !isDdicOcRequested(mResolver)
                        && (uri == null || KEY_CHOICE_RATE.equals(uri.getLastPathSegment()));
                    scheduleSettingsSync("settings_observer", fastAa601Revert ? 20L : 180L);
                }
            };
            mResolver.registerContentObserver(Settings.Secure.getUriFor(KEY_CHOICE_RATE), false, observer);
            mResolver.registerContentObserver(Settings.Secure.getUriFor(KEY_REFRESH_MODE), false, observer);

            ContentObserver policyCfgObserver = new ContentObserver(mHandler) {
                @Override
                public void onChange(boolean selfChange) {
                    onPolicyConfigChanged("policy_cfg");
                }

                @Override
                public void onChange(boolean selfChange, Uri uri) {
                    onPolicyConfigChanged(uri != null ? uri.getLastPathSegment() : "policy_cfg");
                }

                private void onPolicyConfigChanged(final String src) {
                    boolean wasIdle144 = sIdle144LtpoActive;
                    boolean wasIdle165 = sIdle165LtpoActive;
                    boolean wasVidIdle = sVideoIdleLtpoActive;
                    reloadPolicyConfigs(mResolver);
                    XposedBridge.log(TAG + "Policy config updated (" + src + "): auto=" + sAutoTargetHz
                        + " keep60=" + sAutoKeep60 + " video=" + sVideoAppHz + "Hz(active=" + sVideoCapActive + ")"
                        + " ltpoIdle=" + sLtpo144IdleEnabled + " eco=" + sEcoRenderMode
                        + " thermal=" + sThermalTriggerC + "C->" + sThermalCapHz
                        + " bat<=" + sBatteryThresholdPct + "%->" + sBatteryCapHz + " (active=" + sBatteryCapActive + ")"
                        + " powerSave=" + sPowerSaveHz + " (active=" + sPowerSaveActive + ")");
                    if (isAA601Panel() && (mDdic200Active || sLastAppliedAA601Oc) && !isDdicOcRequested(mResolver)) {
                        int r = applyDdicAA601_185Hz(false, "pre_cfg_" + src);
                        if (r == SYNC_OK_APPLIED || r == SYNC_OK_ALREADY) {
                            mDdic200Active = false;
                            mDdicRevertConfirmed = true;
                        }
                    }
                    if (!sLtpo144IdleEnabled && wasIdle144) {
                        sIdle144LtpoActive = false;
                        mHandler.removeCallbacks(mIdle144Runnable);
                    }
                    if (!shouldUseIdle165To120(sSettingMode) && wasIdle165) {
                        sIdle165LtpoActive = false;
                        mHandler.removeCallbacks(mIdle165Runnable);
                    }
                    if (sVideoAppHz != 0 && wasVidIdle) {
                        sVideoIdleLtpoActive = false;
                        mHandler.removeCallbacks(mIdleVideoRunnable);
                    }
                    reevaluateHighTempVote("cfg_" + src);
                    triggerPolicyRefresh("cfg_" + src);
                    onModeUpdatedIdle(sSettingMode);
                    // Follow-up refresh after low_power toggle in case com.oplus.battery writes mode=2 100-250ms later
                    if ("low_power".equals(src) || "super_powersave_mode_state".equals(src)) {
                        mHandler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                reloadPolicyConfigs(mResolver);
                                triggerPolicyRefresh("cfg_" + src + "_350ms");
                            }
                        }, 350L);
                    }
                }
            };
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_AUTO_TARGET_HZ), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_AUTO_KEEP_60), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_VIDEO_APP_HZ), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_LTPO_144_IDLE), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_EXP_DDIC_OC), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_ECO_RENDER_MODE), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_ADFR_165_1HZ), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_THERMAL_TRIGGER_C), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_THERMAL_CAP_HZ), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_BATTERY_LEVEL_PCT), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_BATTERY_CAP_HZ), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor(KEY_POWERSAVE_HZ), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.Global.getUriFor("low_power"), false, policyCfgObserver);
            mResolver.registerContentObserver(Settings.System.getUriFor("super_powersave_mode_state"), false, policyCfgObserver);
            reloadPolicyConfigs(mResolver);

            // 2. Observe display power state transitions (OFF / DOZE / DOZE_SUSPEND -> ON)
            final DisplayManager dm = (DisplayManager) mContext.getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
                if (d != null) {
                    mLastDisplayState = d.getState();
                }
                dm.registerDisplayListener(new DisplayManager.DisplayListener() {
                    @Override
                    public void onDisplayAdded(int displayId) {
                    }

                    @Override
                    public void onDisplayRemoved(int displayId) {
                    }

                    @Override
                    public void onDisplayChanged(int displayId) {
                        if (displayId != Display.DEFAULT_DISPLAY) {
                            return;
                        }
                        Display disp = dm.getDisplay(Display.DEFAULT_DISPLAY);
                        if (disp == null) {
                            return;
                        }
                        int newState = disp.getState();
                        if (newState == mLastDisplayState) {
                            return;
                        }
                        int prevState = mLastDisplayState;
                        mLastDisplayState = newState;
                        if (newState == Display.STATE_ON) {
                            onDisplayWake("display_" + prevState + "_to_ON");
                        } else {
                            // Panel sleeping/off: cancel stale wake retries & idle timers
                            mWakeSeq++;
                            mWakeEpochConfirmed = false;
                            sFingerTouching = false;
                            mHandler.removeCallbacks(mIdle144Runnable);
                            mHandler.removeCallbacks(mIdle165Runnable);
                            mHandler.removeCallbacks(mIdleVideoRunnable);
                            sIdle144LtpoActive = false;
                            sIdle165LtpoActive = false;
                            sVideoIdleLtpoActive = false;
                            if (newState == Display.STATE_OFF) {
                                mDdic200Active = false;
                                // Full panel power-off resets volatile DDIC registers to stock on next dsi-on-command
                                sLastAppliedAA601Oc = false;
                                sAA601PendingRevertOn165 = false;
                            }
                        }
                    }
                }, mHandler);
            }

            // 3. Backup wake trigger via ACTION_SCREEN_ON + battery temp listener for raised thermal threshold
            BroadcastReceiver systemReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null) {
                        return;
                    }
                    String action = intent.getAction();
                    if (Intent.ACTION_SCREEN_ON.equals(action)) {
                        if (SystemClock.uptimeMillis() - mLastWakeStartMs > 500L) {
                            onDisplayWake("ACTION_SCREEN_ON");
                        }
                    } else if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                        onBatteryIntentUpdated(intent, true);
                    }
                }
            };
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_BATTERY_CHANGED);
            Intent sticky;
            if (Build.VERSION.SDK_INT >= 33) {
                sticky = mContext.registerReceiver(systemReceiver, filter, null, mHandler, Context.RECEIVER_EXPORTED);
            } else {
                sticky = mContext.registerReceiver(systemReceiver, filter, null, mHandler);
            }
            if (sticky != null) {
                onBatteryIntentUpdated(sticky, false);
            }

            // 4. Initial sync on boot / soft-reboot
            mHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    handleSettingsSync("boot_init_500ms", true);
                    onModeUpdatedIdle(sSettingMode);
                }
            }, 500L);
            mHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (isDdicOcRequested(mResolver) && !mDdic200Active) {
                        handleSettingsSync("boot_init_1500ms", false);
                    }
                }
            }, 1500L);
        }

        private void armIdleTimerLocked() {
            if (sFingerTouching) {
                return;
            }
            if (mLastDisplayState != Display.STATE_ON && mLastDisplayState != Display.STATE_UNKNOWN) {
                return;
            }
            if (sLtpo144IdleEnabled && sSettingMode == 4 && !isKeepAwake144App(mContext, sFrontPkg)) {
                mHandler.postDelayed(mIdle144Runnable, LTPO_144_IDLE_DELAY_MS);
            } else if (shouldUseIdle165To120(sSettingMode) && !isKeepAwake144App(mContext, sFrontPkg)) {
                mHandler.postDelayed(mIdle165Runnable, LTPO_165_IDLE_DELAY_MS);
            } else if (shouldUseSmartVideoIdle(sSettingMode)) {
                mHandler.postDelayed(mIdleVideoRunnable, LTPO_VIDEO_IDLE_DELAY_MS);
            }
        }

        void onPointerDown() {
            boolean need144 = sLtpo144IdleEnabled && sSettingMode == 4;
            boolean need165 = shouldUseIdle165To120(sSettingMode);
            boolean needVid = shouldUseSmartVideoIdle(sSettingMode);
            if (!need144 && !need165 && !needVid && !sIdle144LtpoActive && !sIdle165LtpoActive && !sVideoIdleLtpoActive) {
                return;
            }
            sLastTouchResetMs = SystemClock.uptimeMillis();
            final boolean was144 = sIdle144LtpoActive;
            final boolean was165 = sIdle165LtpoActive;
            final boolean wasVid = sVideoIdleLtpoActive;
            sIdle144LtpoActive = false;
            sIdle165LtpoActive = false;
            sVideoIdleLtpoActive = false;
            mHandler.postAtFrontOfQueue(new Runnable() {
                @Override
                public void run() {
                    mHandler.removeCallbacks(mIdle144Runnable);
                    mHandler.removeCallbacks(mIdle165Runnable);
                    mHandler.removeCallbacks(mIdleVideoRunnable);
                    if (wasVid) {
                        if (isDdicOcRequested(mResolver)) {
                            triggerPolicyRefresh("video_idle_wake");
                        } else {
                            requestPolicyUpdateOnly("video_idle_wake");
                        }
                    } else if (was165 && sSettingMode == 7) {
                        requestPolicyUpdateOnly("ltpo165_wake");
                    } else if (was144 && sSettingMode == 4) {
                        if (sEcoRenderMode) {
                            requestPolicyUpdateOnly("ltpo144_wake");
                        } else {
                            triggerPolicyRefresh("ltpo144_wake");
                        }
                    }
                }
            });
        }

        void onPointerUp() {
            boolean need144 = sLtpo144IdleEnabled && sSettingMode == 4;
            boolean need165 = shouldUseIdle165To120(sSettingMode);
            boolean needVid = shouldUseSmartVideoIdle(sSettingMode);
            if (!need144 && !need165 && !needVid) {
                return;
            }
            sLastTouchResetMs = SystemClock.uptimeMillis();
            mHandler.post(new Runnable() {
                @Override
                public void run() {
                    mHandler.removeCallbacks(mIdle144Runnable);
                    mHandler.removeCallbacks(mIdle165Runnable);
                    mHandler.removeCallbacks(mIdleVideoRunnable);
                    armIdleTimerLocked();
                }
            });
        }

        void onUserTouchActivity() {
            // If PointerEventListener is actively bound, it handles DOWN/UP directly with <1 ms accuracy
            if (sPointerListenerBound) {
                return;
            }
            boolean need144 = sLtpo144IdleEnabled && sSettingMode == 4;
            boolean need165 = shouldUseIdle165To120(sSettingMode);
            boolean needVid = shouldUseSmartVideoIdle(sSettingMode);
            if (!need144 && !need165 && !needVid && !sIdle144LtpoActive && !sIdle165LtpoActive && !sVideoIdleLtpoActive) {
                return;
            }
            if (sIdle144LtpoActive || sIdle165LtpoActive || sVideoIdleLtpoActive) {
                final boolean was144 = sIdle144LtpoActive;
                final boolean was165 = sIdle165LtpoActive;
                final boolean wasVid = sVideoIdleLtpoActive;
                sIdle144LtpoActive = false;
                sIdle165LtpoActive = false;
                sVideoIdleLtpoActive = false;
                sLastTouchResetMs = SystemClock.uptimeMillis();
                mHandler.postAtFrontOfQueue(new Runnable() {
                    @Override
                    public void run() {
                        mHandler.removeCallbacks(mIdle144Runnable);
                        mHandler.removeCallbacks(mIdle165Runnable);
                        mHandler.removeCallbacks(mIdleVideoRunnable);
                        if (wasVid) {
                            if (isDdicOcRequested(mResolver)) {
                                triggerPolicyRefresh("video_idle_wake");
                            } else {
                                requestPolicyUpdateOnly("video_idle_wake");
                            }
                        } else if (was165 && sSettingMode == 7) {
                            requestPolicyUpdateOnly("ltpo165_wake");
                        } else if (was144 && sSettingMode == 4) {
                            if (sEcoRenderMode) {
                                requestPolicyUpdateOnly("ltpo144_wake");
                            } else {
                                triggerPolicyRefresh("ltpo144_wake");
                            }
                        }
                        armIdleTimerLocked();
                    }
                });
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (now - sLastTouchResetMs < 250L) {
                return;
            }
            sLastTouchResetMs = now;
            mHandler.post(new Runnable() {
                @Override
                public void run() {
                    mHandler.removeCallbacks(mIdle144Runnable);
                    mHandler.removeCallbacks(mIdle165Runnable);
                    mHandler.removeCallbacks(mIdleVideoRunnable);
                    armIdleTimerLocked();
                }
            });
        }

        void onModeUpdatedIdle(final int effMode) {
            mHandler.post(new Runnable() {
                @Override
                public void run() {
                    mHandler.removeCallbacks(mIdle144Runnable);
                    mHandler.removeCallbacks(mIdle165Runnable);
                    mHandler.removeCallbacks(mIdleVideoRunnable);
                    boolean awake = (mLastDisplayState == Display.STATE_ON || mLastDisplayState == Display.STATE_UNKNOWN);
                    if (effMode == 4 && sLtpo144IdleEnabled) {
                        sIdle165LtpoActive = false;
                        sVideoIdleLtpoActive = false;
                        if (awake && !sFingerTouching && !isKeepAwake144App(mContext, sFrontPkg)) {
                            sLastTouchResetMs = SystemClock.uptimeMillis();
                            mHandler.postDelayed(mIdle144Runnable, LTPO_144_IDLE_DELAY_MS);
                        }
                    } else if (shouldUseIdle165To120(effMode)) {
                        sIdle144LtpoActive = false;
                        sVideoIdleLtpoActive = false;
                        if (awake && !sFingerTouching && !isKeepAwake144App(mContext, sFrontPkg)) {
                            sLastTouchResetMs = SystemClock.uptimeMillis();
                            mHandler.postDelayed(mIdle165Runnable, LTPO_165_IDLE_DELAY_MS);
                        }
                    } else {
                        sIdle144LtpoActive = false;
                        sIdle165LtpoActive = false;
                        if (shouldUseSmartVideoIdle(effMode)) {
                            if (awake && !sFingerTouching) {
                                sLastTouchResetMs = SystemClock.uptimeMillis();
                                mHandler.postDelayed(mIdleVideoRunnable, LTPO_VIDEO_IDLE_DELAY_MS);
                            }
                        } else {
                            sVideoIdleLtpoActive = false;
                        }
                    }
                }
            });
        }

        void onFrontPackageChanged(final String pkgName) {
            mHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (pkgName == null || pkgName.isEmpty()) {
                        return;
                    }
                    if (pkgName.equals(sFrontPkg)) {
                        return;
                    }
                    boolean prevIsVideo = sFrontIsVideoApp;
                    boolean nowIsVideo = isVideoAppPackage(pkgName);
                    sFrontPkg = pkgName;
                    sFrontIsVideoApp = nowIsVideo;

                    boolean awake = (mLastDisplayState == Display.STATE_ON || mLastDisplayState == Display.STATE_UNKNOWN);
                    boolean refreshed = false;

                    // 1. Smart Idle LTPO 144 Hz (mode=4)
                    if (sSettingMode == 4 && sLtpo144IdleEnabled) {
                        mHandler.removeCallbacks(mIdle144Runnable);
                        boolean keepAwake = isKeepAwake144App(mContext, pkgName);
                        if (sIdle144LtpoActive) {
                            sIdle144LtpoActive = false;
                            requestPolicyUpdateOnly(keepAwake ? "ltpo144_keepawake_pkg" : "ltpo144_pkg_wake");
                            refreshed = true;
                        }
                        if (!keepAwake && awake && !sFingerTouching) {
                            sLastTouchResetMs = SystemClock.uptimeMillis();
                            mHandler.postDelayed(mIdle144Runnable, LTPO_144_IDLE_DELAY_MS);
                        }
                    }

                    // 1b. Smart Idle LTPO 165 -> 120 Hz (stock OP15 without ADFR XML 1 Hz)
                    if (shouldUseIdle165To120(sSettingMode)) {
                        mHandler.removeCallbacks(mIdle165Runnable);
                        boolean keepAwake = isKeepAwake144App(mContext, pkgName);
                        if (sIdle165LtpoActive) {
                            sIdle165LtpoActive = false;
                            requestPolicyUpdateOnly(keepAwake ? "ltpo165_keepawake_pkg" : "ltpo165_pkg_wake");
                            refreshed = true;
                        }
                        if (!keepAwake && awake && !sFingerTouching) {
                            sLastTouchResetMs = SystemClock.uptimeMillis();
                            mHandler.postDelayed(mIdle165Runnable, LTPO_165_IDLE_DELAY_MS);
                        }
                    } else if (sIdle165LtpoActive) {
                        sIdle165LtpoActive = false;
                        mHandler.removeCallbacks(mIdle165Runnable);
                    }

                    // 2. Smart Video Idle LTPO (sVideoAppHz == 0) for 165/185/200 Hz (and 144 Hz if global 144 idle is off)
                    mHandler.removeCallbacks(mIdleVideoRunnable);
                    if (sVideoIdleLtpoActive && (!nowIsVideo || sVideoAppHz != 0)) {
                        sVideoIdleLtpoActive = false;
                        triggerPolicyRefresh("video_idle_exit");
                        refreshed = true;
                    }
                    if (nowIsVideo && shouldUseSmartVideoIdle(sSettingMode) && awake) {
                        sLastTouchResetMs = SystemClock.uptimeMillis();
                        mHandler.postDelayed(mIdleVideoRunnable, LTPO_VIDEO_IDLE_DELAY_MS);
                    }

                    // 3. Fixed video player cap (60/90/120 Hz)
                    boolean wantVideoCap = (sVideoAppHz > 0) && nowIsVideo;
                    if (wantVideoCap != sVideoCapActive) {
                        if (wantVideoCap) {
                            int rawMode = getSecureIntUser0(mResolver, KEY_REFRESH_MODE, sSettingMode);
                            int effMode = resolveEffectiveSettingMode(mResolver, rawMode);
                            float effHz = (effMode == 0 && sAutoTargetHz > 0)
                                ? (float) sAutoTargetHz
                                : (effMode > 0 ? rateIndexToHz(effMode) : 120.0f);
                            boolean ocOn = isDdicOcRequested(mResolver) || sLastAppliedAA601Oc || mDdic200Active;
                            if (!ocOn && effHz <= (float) sVideoAppHz + 0.5f) {
                                sVideoCapActive = true;
                                syncTouchIdlePause(shouldPauseTouchIdle());
                                return;
                            }
                            // CRITICAL on OP15 AA601: unlatch 00 e1 -> 00 f0 -> 00 fc inside 0x60=06 BEFORE
                            // triggerPolicyRefresh switches DRM to 120/90/60 Hz for the video player!
                            if (isAA601Panel() && (sLastAppliedAA601Oc || mDdic200Active)) {
                                int r = applyDdicAA601_185Hz(false, "pre_video_" + pkgName);
                                if (r == SYNC_OK_APPLIED || r == SYNC_OK_ALREADY) {
                                    mDdic200Active = false;
                                    mDdicRevertConfirmed = true;
                                }
                            }
                        }
                        sVideoCapActive = wantVideoCap;
                        XposedBridge.log(TAG + "Video cap " + (wantVideoCap ? "ACTIVE" : "CLEARED")
                            + " (pkg=" + pkgName + ", cap=" + sVideoAppHz + "Hz)");
                        if (!refreshed || wantVideoCap) {
                            triggerPolicyRefresh(wantVideoCap ? "video_enter" : "video_exit");
                        }
                        return;
                    }

                    // 4. Always re-evaluate OTI pause on app switch: pauses only for games/UfoHzTest/DDIC OC,
                    //    re-enables immediately in everyday apps and video players for cool battery-friendly idle.
                    syncTouchIdlePause(shouldPauseTouchIdle());
                }
            });
        }

        void scheduleSettingsSync(final String reason, long delayMs) {
            mHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (mPendingSettingsSync != null) {
                        mHandler.removeCallbacks(mPendingSettingsSync);
                    }
                    mPendingSettingsSync = new Runnable() {
                        @Override
                        public void run() {
                            mPendingSettingsSync = null;
                            boolean force = "settings_observer".equals(reason);
                            handleSettingsSync(reason, force);
                        }
                    };
                    mHandler.postDelayed(mPendingSettingsSync, delayMs);
                }
            });
        }

        private void handleSettingsSync(String reason, boolean forceCheck) {
            boolean want = isDdicOcRequested(mResolver);
            sWantDdicOc = want;
            syncTouchIdlePause(shouldPauseTouchIdle());
            if (isUnlockedHighMode(sSettingMode) && (sHighTempCapHz > 0.0f || sLastRawHighTempStatus > 0)) {
                reevaluateHighTempVote(reason);
            }
            if (want) {
                mDdicRevertConfirmed = false;
                if (mDdic200Active && !forceCheck) {
                    return;
                }
                int res = applyDdicOc(true, reason);
                if (res == SYNC_OK_APPLIED || res == SYNC_OK_ALREADY) {
                    mDdic200Active = true;
                    mNeedRevertOnWake = false;
                } else if (res == SYNC_NOT_READY && reason != null && !reason.endsWith("_retry")) {
                    scheduleSettingsSync(reason + "_retry", 250L);
                }
            } else {
                if (!mDdic200Active && !mNeedRevertOnWake && !sAA601PendingRevertOn165 && (mDdicRevertConfirmed || !forceCheck)) {
                    return;
                }
                int res = applyDdicOc(false, reason);
                if (res == SYNC_OK_APPLIED || res == SYNC_OK_ALREADY) {
                    mDdic200Active = false;
                    mNeedRevertOnWake = false;
                    mDdicRevertConfirmed = true;
                } else if (res == SYNC_DEFERRED_OFF_165) {
                    mDdic200Active = false;
                    mDdicRevertConfirmed = false;
                    // If target mode IS 165 Hz (mode=7) and panel just hadn't finished entering 0x60=06 yet, retry once
                    if (sSettingMode == 7 && reason != null && !reason.endsWith("_retry")) {
                        scheduleSettingsSync(reason + "_retry", 220L);
                    }
                } else if (res == SYNC_NOT_READY) {
                    if (mDdic200Active) {
                        mNeedRevertOnWake = true;
                    }
                    if (reason != null && !reason.endsWith("_retry")) {
                        scheduleSettingsSync(reason + "_retry", 250L);
                    }
                }
            }
        }

        private void onDisplayWake(final String source) {
            boolean want = isDdicOcRequested(mResolver);
            sWantDdicOc = want;
            sFingerTouching = false;
            mHandler.removeCallbacks(mIdle144Runnable);
            mHandler.removeCallbacks(mIdle165Runnable);
            mHandler.removeCallbacks(mIdleVideoRunnable);
            boolean wasIdle = sIdle144LtpoActive || sIdle165LtpoActive || sVideoIdleLtpoActive;
            sIdle144LtpoActive = false;
            sIdle165LtpoActive = false;
            sVideoIdleLtpoActive = false;
            if (wasIdle) {
                requestPolicyUpdateOnly("idle_screen_on");
            }
            if (sSettingMode == 4 && sLtpo144IdleEnabled) {
                if (!isKeepAwake144App(mContext, sFrontPkg)) {
                    sLastTouchResetMs = SystemClock.uptimeMillis();
                    mHandler.postDelayed(mIdle144Runnable, LTPO_144_IDLE_DELAY_MS);
                }
            } else if (shouldUseIdle165To120(sSettingMode)) {
                if (!isKeepAwake144App(mContext, sFrontPkg)) {
                    sLastTouchResetMs = SystemClock.uptimeMillis();
                    mHandler.postDelayed(mIdle165Runnable, LTPO_165_IDLE_DELAY_MS);
                }
            } else if (shouldUseSmartVideoIdle(sSettingMode)) {
                sLastTouchResetMs = SystemClock.uptimeMillis();
                mHandler.postDelayed(mIdleVideoRunnable, LTPO_VIDEO_IDLE_DELAY_MS);
            }
            syncTouchIdlePause(shouldPauseTouchIdle());
            if (!want && !mNeedRevertOnWake) {
                mDdic200Active = false;
                return;
            }
            mLastWakeStartMs = SystemClock.uptimeMillis();
            final int seq = ++mWakeSeq;
            mWakeEpochConfirmed = false;

            for (final long delayMs : WAKE_RETRY_DELAYS_MS) {
                mHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (seq != mWakeSeq || mWakeEpochConfirmed) {
                            return;
                        }
                        boolean wantNow = isDdicOcRequested(mResolver);
                        if (!wantNow) {
                            if (mNeedRevertOnWake) {
                                int res = applyDdicOc(false, source + "_revert_" + delayMs + "ms");
                                if (res == SYNC_OK_APPLIED || res == SYNC_OK_ALREADY || res == SYNC_ABORTED) {
                                    mDdic200Active = false;
                                    mNeedRevertOnWake = false;
                                    mDdicRevertConfirmed = true;
                                    mWakeEpochConfirmed = true;
                                }
                            } else {
                                mWakeEpochConfirmed = true;
                            }
                            return;
                        }
                        mDdicRevertConfirmed = false;
                        int res = applyDdicOc(true, source + "_" + delayMs + "ms");
                        if (res == SYNC_OK_APPLIED) {
                            mDdic200Active = true;
                            mNeedRevertOnWake = false;
                            mWakeEpochConfirmed = true;
                        } else if (res == SYNC_OK_ALREADY) {
                            mDdic200Active = true;
                            mNeedRevertOnWake = false;
                            // On fast AOD->ON wake, allow one later check (>=750ms) in case aod-off-command ran late
                            if (delayMs >= 750L) {
                                mWakeEpochConfirmed = true;
                            }
                        } else if (res == SYNC_ABORTED) {
                            mWakeEpochConfirmed = true;
                        }
                    }
                }, delayMs);
            }
        }
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || lpparam.packageName == null) {
            return;
        }
        boolean isSystemProc = "system_server".equals(lpparam.packageName)
            || "system_server".equals(lpparam.processName)
            || "android".equals(lpparam.packageName)
            || "system".equals(lpparam.packageName);
        if (isSystemProc) {
            try {
                XposedHelpers.findClass("com.android.server.wm.OplusRefreshRatePolicyImpl", lpparam.classLoader);
            } catch (Throwable notPolicyLoader) {
                return;
            }
            if (sSystemServerHooked.compareAndSet(false, true)) {
                XposedBridge.log(TAG + "Matched system_server (pkg=" + lpparam.packageName + ", proc=" + lpparam.processName + ")");
                hookSystemServer(lpparam.classLoader);
            }
        } else if ("com.android.settings".equals(lpparam.packageName)) {
            hookSettings(lpparam.classLoader);
        }
    }

    private static int readStaticIntFieldOrDefault(Class<?> cls, String name, int defVal) {
        if (cls == null) {
            return defVal;
        }
        try {
            java.lang.reflect.Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable ignored) {
            return defVal;
        }
    }

    private static int readPriorityConstant(Class<?> voteCls, Class<?> coreCls, String name, int defVal) {
        int sentinel = Integer.MIN_VALUE;
        int v = readStaticIntFieldOrDefault(voteCls, name, sentinel);
        if (v != sentinel) {
            return v;
        }
        v = readStaticIntFieldOrDefault(coreCls, name, sentinel);
        return (v != sentinel) ? v : defVal;
    }

    private static String resolvePriorityName(Class<?> voteCls, int priority) {
        synchronized (sPriorityNameCache) {
            String cached = sPriorityNameCache.get(priority);
            if (cached != null) {
                return cached;
            }
        }
        String name = "";
        if (voteCls != null) {
            try {
                Method m = voteCls.getDeclaredMethod("priorityToString", int.class);
                m.setAccessible(true);
                Object res = m.invoke(null, Integer.valueOf(priority));
                if (res instanceof String) {
                    name = (String) res;
                }
            } catch (Throwable ignored) {
            }
        }
        synchronized (sPriorityNameCache) {
            sPriorityNameCache.put(priority, name);
        }
        return name;
    }

    private static Object createVoteForHz(Class<?> voteCls, float hz, String reqSrc) {
        int modeId = hzToRateIndex(Math.round(hz));
        if (reqSrc != null) {
            try {
                Method m = voteCls.getDeclaredMethod("forRefreshRate", float.class, String.class);
                m.setAccessible(true);
                Object v = m.invoke(null, Float.valueOf(hz), reqSrc);
                if (v != null && Math.abs(XposedHelpers.getFloatField(v, "mRefreshRate") - hz) <= 1.0f) {
                    return v;
                }
            } catch (Throwable ignored) {
            }
        }
        if (modeId > 0) {
            try {
                Method m = voteCls.getDeclaredMethod("forRefreshRate", int.class);
                m.setAccessible(true);
                Object v = m.invoke(null, Integer.valueOf(modeId));
                if (v != null && Math.abs(XposedHelpers.getFloatField(v, "mRefreshRate") - hz) <= 1.0f) {
                    return v;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            Method m = voteCls.getDeclaredMethod("forRefreshRate", float.class, String.class);
            m.setAccessible(true);
            Object v = m.invoke(null, Float.valueOf(hz), reqSrc);
            if (v != null && Math.abs(XposedHelpers.getFloatField(v, "mRefreshRate") - hz) <= 1.0f) {
                return v;
            }
        } catch (Throwable ignored) {
        }
        try {
            Method m = voteCls.getDeclaredMethod("forRefreshRate", float.class);
            m.setAccessible(true);
            Object v = m.invoke(null, Float.valueOf(hz));
            if (v != null) {
                return v;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int extractUserActivityEvent(Object[] args) {
        if (args == null) {
            return -1;
        }
        if (args.length >= 3 && args[1] instanceof Long && args[2] instanceof Integer) {
            return ((Integer) args[2]).intValue();
        }
        if (args.length >= 2 && args[0] instanceof Long && args[1] instanceof Integer) {
            return ((Integer) args[1]).intValue();
        }
        return -1;
    }

    private void hookSystemServer(ClassLoader cl) {
        XposedBridge.log(TAG + "Hooking system_server refresh rate policy (universal OnePlus v2.24)...");
        initOemSafetyHandles(cl);

        Class<?> coreClsForPrio = null;
        Class<?> voteClsForPrio = null;
        try {
            coreClsForPrio = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRateCore", cl);
        } catch (Throwable ignored) {
        }
        try {
            voteClsForPrio = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRateCore$Vote", cl);
        } catch (Throwable ignored) {
        }
        PRIORITY_APP_REQUEST = readPriorityConstant(voteClsForPrio, coreClsForPrio, "PRIORITY_APP_REQUEST", PRIORITY_APP_REQUEST);
        PRIORITY_FLEXIBLE_WINDOW = readPriorityConstant(voteClsForPrio, coreClsForPrio, "PRIORITY_FLEXIBLE_WINDOW", PRIORITY_FLEXIBLE_WINDOW);
        PRIORITY_GAME_REQUEST = readPriorityConstant(voteClsForPrio, coreClsForPrio, "PRIORITY_GAME_REQUEST", PRIORITY_GAME_REQUEST);
        PRIORITY_POCKET_STUDIO = readPriorityConstant(voteClsForPrio, coreClsForPrio, "PRIORITY_POCKET_STUDIO", PRIORITY_POCKET_STUDIO);
        PRIORITY_ANIMATION_BOOST = readPriorityConstant(voteClsForPrio, coreClsForPrio, "PRIORITY_ANIMATION_BOOST", PRIORITY_ANIMATION_BOOST);
        PRIORITY_HIGH_TEMPERATURE = readPriorityConstant(voteClsForPrio, coreClsForPrio, "PRIORITY_HIGH_TEMPERATURE", PRIORITY_HIGH_TEMPERATURE);
        PRIORITY_LAUNCHER_REQUEST = readPriorityConstant(voteClsForPrio, coreClsForPrio, "PRIORITY_LAUNCHER_REQUEST", PRIORITY_LAUNCHER_REQUEST);
        PRIORITY_START_ANIMATION_BOOST = readPriorityConstant(voteClsForPrio, coreClsForPrio, "PRIORITY_START_ANIMATION_BOOST", PRIORITY_START_ANIMATION_BOOST);
        XposedBridge.log(TAG + "Priorities (from " + (voteClsForPrio != null ? "Vote" : "Core") + "): app="
            + PRIORITY_APP_REQUEST + " flex=" + PRIORITY_FLEXIBLE_WINDOW + " game=" + PRIORITY_GAME_REQUEST
            + " pocket=" + PRIORITY_POCKET_STUDIO + " anim=" + PRIORITY_ANIMATION_BOOST
            + " temp=" + PRIORITY_HIGH_TEMPERATURE + " launcher=" + PRIORITY_LAUNCHER_REQUEST
            + " startAnim=" + PRIORITY_START_ANIMATION_BOOST);

        try {
            sRrUtilsClass = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRateUtils", cl);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "OplusRefreshRateUtils not found, using fallback rate map: " + t);
        }

        // 0. OplusRefreshRateUtils hooks for custom DTBO OC modes (e.g. OnePlus 15 with 185 Hz / 195 Hz DTBO)
        // Ensures ColorOS 16/17 recognizes 185 Hz (id=8) and any custom DTBO rate like 195 Hz (id=9+)
        if (sRrUtilsClass != null) {
            try {
                XposedHelpers.findAndHookMethod(sRrUtilsClass, "getRefreshRateById", int.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        int id = (Integer) param.args[0];
                        if (id == 8 && getMaxDrmHz(null) >= 180) {
                            param.setResult(Float.valueOf(185.0f));
                        } else if (id >= 9) {
                            float customHz = getCustomDtboHzForId(id);
                            if (customHz > 0.0f) {
                                param.setResult(Float.valueOf(customHz));
                            }
                        }
                    }
                });
                XposedHelpers.findAndHookMethod(sRrUtilsClass, "getRefreshRateIdByRate", float.class, int.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        float rate = (Float) param.args[0];
                        if (Math.abs(rate - 185.0f) < 1.0f && getMaxDrmHz(null) >= 180) {
                            param.setResult(Integer.valueOf(8));
                            return;
                        }
                        int customId = findCustomDtboRateId(Math.round(rate));
                        if (customId > 0) {
                            param.setResult(Integer.valueOf(customId));
                        }
                    }
                });
                XposedHelpers.findAndHookMethod(sRrUtilsClass, "getDefaultRefreshRateId", int.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        int mode = (Integer) param.args[0];
                        if (mode >= 8 && isUnlockedHighMode(mode)) {
                            param.setResult(Integer.valueOf(mode));
                        }
                    }
                });
                XposedHelpers.findAndHookMethod(sRrUtilsClass, "getSettingModeIndex", int.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        int mode = (Integer) param.args[0];
                        if (mode >= 8 && isUnlockedHighMode(mode)) {
                            // Map 185/195+ Hz to extreme index 4 (safe for 5-slot PreferredRefreshRateData arrays)
                            param.setResult(Integer.valueOf(4));
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook OplusRefreshRateUtils custom DTBO support error: " + t);
            }
        }

        // 0b. OplusRefreshRatePolicyImpl.isExtremeSettingMode(int) -> treat all unlocked >=144 Hz modes as extreme mode
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.server.wm.OplusRefreshRatePolicyImpl", cl,
                "isExtremeSettingMode", int.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        int mode = (Integer) param.args[0];
                        if (isUnlockedHighMode(mode)) {
                            param.setResult(Boolean.TRUE);
                        }
                    }
                }
            );
        } catch (Throwable ignored) {
        }

        // 0c. Unlock ColorOS / OxygenOS 144/165/185/200 Hz app & game whitelists automatically across all apps
        // (preserving Camera and respecting explicit Auto/60/90/120 settings)
        try {
            Class<?> policyCls = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRatePolicyImpl", cl);
            XC_MethodHook extremePkgHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!isUnlockedHighMode(sSettingMode) && !(sSettingMode == 0 && sAutoTargetHz >= 144)) {
                        return;
                    }
                    if (isCameraOpeningSafe(param.thisObject) || isCameraPackage(sFrontPkg)) {
                        return;
                    }
                    if (param.args != null) {
                        for (Object a : param.args) {
                            if (a instanceof String && isCameraPackage((String) a)) {
                                return;
                            }
                        }
                    }
                    param.setResult(Boolean.TRUE);
                }
            };
            String[] policyWhitelistMethods = new String[]{
                "isExtremeHighRatePkg",
                "supportExtremeHighRateBoost",
                "isSupportExtremeRefreshRate"
            };
            int wlCount = 0;
            for (String mName : policyWhitelistMethods) {
                try {
                    java.util.Set<XC_MethodHook.Unhook> u = XposedBridge.hookAllMethods(policyCls, mName, extremePkgHook);
                    if (u != null) {
                        wlCount += u.size();
                    }
                } catch (Throwable ignored) {
                }
            }
            Class<?> cfgCls = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRateConfigs", cl);
            try {
                java.util.Set<XC_MethodHook.Unhook> u144 = XposedBridge.hookAllMethods(cfgCls, "isSupport144Hz", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (getMaxDrmHz(null) >= 144) {
                            param.setResult(Boolean.TRUE);
                        }
                    }
                });
                if (u144 != null) {
                    wlCount += u144.size();
                }
            } catch (Throwable ignored) {
            }
            try {
                java.util.Set<XC_MethodHook.Unhook> uExt = XposedBridge.hookAllMethods(cfgCls, "isExtremeHighEnable", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (isUnlockedHighMode(sSettingMode) || (sSettingMode == 0 && sAutoTargetHz >= 144)) {
                            param.setResult(Boolean.TRUE);
                        }
                    }
                });
                if (uExt != null) {
                    wlCount += uExt.size();
                }
            } catch (Throwable ignored) {
            }
            if (wlCount > 0) {
                XposedBridge.log(TAG + "Unlocked extreme-rate whitelists (" + wlCount + " methods)");
            }
        } catch (Throwable ignored) {
        }

        // 1. OplusRefreshRateConfigs.getDefaultRateId(int pickMode)
        // Map unlocked high modes, Auto (0) -> sAutoTargetHz, and apply active thermal/battery cap
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.server.wm.OplusRefreshRateConfigs", cl,
                "getDefaultRateId", int.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        int pickMode = (Integer) param.args[0];
                        int resolved = -1;
                        if (isUnlockedHighMode(pickMode)) {
                            resolved = pickMode;
                        } else if (pickMode == 0 && sAutoTargetHz > 0) {
                            int autoMode = hzToRateIndex(sAutoTargetHz);
                            if (autoMode > 0) {
                                resolved = autoMode;
                            }
                        } else if (sPowerSaveActive && sPowerSaveHz > 0) {
                            int psMode = hzToRateIndex(sPowerSaveHz);
                            if (psMode > 0) {
                                resolved = psMode;
                            }
                        }
                        if (resolved > 0) {
                            param.setResult(Integer.valueOf(applyActiveCapToMode(resolved)));
                        } else if (getActiveCapHz() > 0.0f && pickMode > 0) {
                            int capped = applyActiveCapToMode(pickMode);
                            if (capped != pickMode) {
                                param.setResult(Integer.valueOf(capped));
                            }
                        }
                    }
                }
            );
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook getDefaultRateId failed: " + t);
        }

        // 1b. OplusRefreshRateConfigs.getDefaultMaxRate() + PreferredRefreshRateData.getPreferredRefreshRateId()
        // Native OEM config-level lift (respects 60 Hz video, AOD, camera, thermal, DC dimming, PWM & stylus)
        try {
            Class<?> cfgCls = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRateConfigs", cl);
            XposedHelpers.findAndHookMethod(cfgCls, "getDefaultMaxRate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (isOemSafetyGuardActive(sPolicyImpl)) {
                            return;
                        }
                        int mode = sSettingMode;
                        float targetHz = isUnlockedHighMode(mode)
                            ? rateIndexToHz(mode)
                            : ((mode == 0 && sAutoTargetHz >= 144) ? rateIndexToHz(hzToRateIndex(sAutoTargetHz)) : 0.0f);
                        if (targetHz <= 120.0f) {
                            return;
                        }
                        float cap = getActiveCapHz();
                        if (cap > 0.0f && cap < targetHz) {
                            targetHz = cap;
                        }
                        if (sHighTempCapHz > 0.0f && sHighTempCapHz < targetHz) {
                            targetHz = sHighTempCapHz;
                        }
                        Object origObj = param.getResult();
                        if (origObj instanceof Float && ((Float) origObj).floatValue() + 0.5f < targetHz) {
                            param.setResult(Float.valueOf(targetHz));
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }

        try {
            Class<?> prefDataCls = XposedHelpers.findClass(
                "com.android.server.wm.OplusRefreshRateConstants$PreferredRefreshRateData", cl
            );
            XC_MethodHook prefRateHook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        int mode = sSettingMode;
                        if (!isUnlockedHighMode(mode)) {
                            return;
                        }
                        if (isOemSafetyGuardActive(sPolicyImpl) || isCameraOpeningSafe(sPolicyImpl) || isCameraPackage(sFrontPkg)) {
                            return;
                        }
                        if (sVideoCapActive && sVideoAppHz > 0) {
                            return;
                        }
                        if (sVideoIdleLtpoActive || (sIdle144LtpoActive && mode == 4) || (sIdle165LtpoActive && mode == 7)) {
                            return;
                        }
                        if (param.args != null && param.args.length == 2 && param.args[0] instanceof Integer
                            && ((Integer) param.args[0]).intValue() != 0) {
                            return;
                        }
                        Object origObj = param.getResult();
                        if (!(origObj instanceof Integer)) {
                            return;
                        }
                        int origId = ((Integer) origObj).intValue();
                        // Only lift lower high rates (120/144) -> selected high rate; leave 60 Hz video (2), 90 (1), 0 & AOD untouched
                        if (origId != 3 && origId != 4) {
                            return;
                        }
                        int targetMode = applyActiveCapToMode(mode);
                        float targetHz = rateIndexToHz(targetMode);
                        if (sHighTempCapHz > 0.0f && sHighTempCapHz < targetHz) {
                            int htMode = hzToRateIndex(Math.round(sHighTempCapHz));
                            if (htMode > 0) {
                                targetMode = htMode;
                                targetHz = rateIndexToHz(targetMode);
                            }
                        }
                        float origHz = rateIndexToHz(origId);
                        if (origHz > 0.0f && origHz + 0.5f < targetHz) {
                            param.setResult(Integer.valueOf(targetMode));
                        }
                    } catch (Throwable ignored) {
                    }
                }
            };
            XposedBridge.hookAllMethods(prefDataCls, "getPreferredRefreshRateId", prefRateHook);
        } catch (Throwable ignored) {
        }

        // 1c. OplusRefreshRatePolicyImpl.onSystemReady() & defaultPickPreferredId()
        // Binds PointerEventListener on primary DisplayContent and performs clean RAM-only idle downshift (165/144/video -> 120 Hz -> 1 Hz)
        try {
            Class<?> policyCls = XposedHelpers.findClass("com.android.server.wm.OplusRefreshRatePolicyImpl", cl);
            try {
                XposedHelpers.findAndHookMethod(policyCls, "onSystemReady", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (isPrimaryDisplayPolicy(param.thisObject)) {
                            sPolicyImpl = param.thisObject;
                            attachPointerEventListenerIfReady(param.thisObject);
                        }
                    }
                });
            } catch (Throwable ignored) {
            }
            try {
                XposedHelpers.findAndHookMethod(policyCls, "defaultPickPreferredId", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (!isPrimaryDisplayPolicy(param.thisObject)) {
                                return;
                            }
                            sPolicyImpl = param.thisObject;
                            if (!sPointerListenerBound) {
                                attachPointerEventListenerIfReady(param.thisObject);
                            }
                            Object res = param.getResult();
                            if (!(res instanceof Integer)) {
                                return;
                            }
                            int raw = ((Integer) res).intValue();
                            if (raw == 7 && sIdle165LtpoActive && shouldUseIdle165To120(sSettingMode)) {
                                param.setResult(Integer.valueOf(3));
                            } else if (raw == 4 && sIdle144LtpoActive && sLtpo144IdleEnabled && sSettingMode == 4) {
                                param.setResult(Integer.valueOf(3));
                            } else if (raw >= 4 && sVideoIdleLtpoActive && sVideoAppHz == 0 && sFrontIsVideoApp) {
                                param.setResult(Integer.valueOf(3));
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }

        // 2. OplusRefreshRatePolicyImpl.forceMaxRefreshRateSettings(int refreshId)
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.server.wm.OplusRefreshRatePolicyImpl", cl,
                "forceMaxRefreshRateSettings", int.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        int refreshId = (Integer) param.args[0];
                        if (isUnlockedHighMode(refreshId)) {
                            param.setResult(refreshId);
                        }
                    }
                }
            );
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook forceMaxRefreshRateSettings failed: " + t);
        }

        // 3a. OplusRefreshRatePolicyImpl$PickRefreshRateData.getPickPreferredId()
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.server.wm.OplusRefreshRatePolicyImpl$PickRefreshRateData", cl,
                "getPickPreferredId",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Object outer = XposedHelpers.getObjectField(param.thisObject, "this$0");
                            if (outer == null || !isPrimaryDisplayPolicy(outer)) return;
                            sPolicyImpl = outer;
                            if (!sPointerListenerBound) {
                                attachPointerEventListenerIfReady(outer);
                            }
                            int settingMode = (Integer) XposedHelpers.callMethod(outer, "getCurrentSettingMode");
                            int orig = (Integer) param.getResult();
                            if (isAodMode(orig) || isOemSafetyGuardActive(outer)) {
                                return;
                            }
                            try {
                                Object cam = XposedHelpers.callMethod(outer, "isCameraOpening");
                                if (Boolean.TRUE.equals(cam)) {
                                    return;
                                }
                            } catch (Throwable ignored) {
                            }

                            int resolved = orig;
                            if (settingMode == 0 && sAutoTargetHz > 0) {
                                resolved = resolveAutoPreferredMode(orig, outer);
                            } else if (isUnlockedHighMode(settingMode)) {
                                resolved = settingMode;
                            }
                            resolved = applyActiveCapToMode(resolved);
                            if (resolved != orig) {
                                param.setResult(Integer.valueOf(resolved));
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "getPickPreferredId error: " + t);
                        }
                    }
                }
            );
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook getPickPreferredId failed: " + t);
        }

        // 3a-kg. OplusRefreshRatePolicyImpl$PickRefreshRateData.getNormalModePickPreferredId(int)
        // Enables smooth 144/165/185 Hz on visible lock screen (keyguard) while STATE_ON,
        // keeping AOD, fingerprint illumination, DC dimming, PWM & thermal policy untouched downstream.
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.server.wm.OplusRefreshRatePolicyImpl$PickRefreshRateData", cl,
                "getNormalModePickPreferredId", int.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Object origObj = param.getResult();
                            if (!(origObj instanceof Integer)) {
                                return;
                            }
                            int orig = ((Integer) origObj).intValue();
                            if (orig != 1 && orig != 3 && orig != 4) {
                                return;
                            }
                            boolean fromKg = Boolean.TRUE.equals(XposedHelpers.getObjectField(param.thisObject, "mFocusFromKeyguard"));
                            if (!fromKg) {
                                return;
                            }
                            Object outer = XposedHelpers.getObjectField(param.thisObject, "this$0");
                            if (outer == null || !isPrimaryDisplayPolicy(outer) || isOemSafetyGuardActive(outer)) {
                                return;
                            }
                            int settingMode = (Integer) XposedHelpers.callMethod(outer, "getCurrentSettingMode");
                            int targetMode = isUnlockedHighMode(settingMode)
                                ? settingMode
                                : ((settingMode == 0 && sAutoTargetHz >= 144) ? hzToRateIndex(sAutoTargetHz) : 0);
                            if (targetMode <= 0) {
                                return;
                            }
                            targetMode = applyActiveCapToMode(targetMode);
                            float targetHz = rateIndexToHz(targetMode);
                            if (sHighTempCapHz > 0.0f && sHighTempCapHz < targetHz) {
                                int htMode = hzToRateIndex(Math.round(sHighTempCapHz));
                                if (htMode > 0) {
                                    targetMode = htMode;
                                    targetHz = rateIndexToHz(targetMode);
                                }
                            }
                            float origHz = rateIndexToHz(orig);
                            if (origHz > 0.0f && origHz + 0.5f < targetHz) {
                                try {
                                    XposedHelpers.setIntField(param.thisObject, "mLastPickPreferredId", targetMode);
                                } catch (Throwable ignored) {
                                }
                                param.setResult(Integer.valueOf(targetMode));
                                if (sKeyguardLogCount < 3) {
                                    sKeyguardLogCount++;
                                    XposedBridge.log(TAG + "Keyguard rate lifted: " + orig + " -> " + targetMode);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            );
        } catch (Throwable ignored) {
        }

        // 3b. OplusRefreshRatePolicyImpl.getWindowPreferredModeId(int, DisplayInfo)
        try {
            Class<?> displayInfoClass = XposedHelpers.findClass("android.view.DisplayInfo", cl);
            XposedHelpers.findAndHookMethod(
                "com.android.server.wm.OplusRefreshRatePolicyImpl", cl,
                "getWindowPreferredModeId", int.class, displayInfoClass,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (!isPrimaryDisplayPolicy(param.thisObject)) {
                                return;
                            }
                            sPolicyImpl = param.thisObject;
                            int settingMode = (Integer) XposedHelpers.callMethod(param.thisObject, "getCurrentSettingMode");
                            int orig = (Integer) param.args[0];
                            if (isAodMode(orig) || isOemSafetyGuardActive(param.thisObject)) {
                                return;
                            }
                            try {
                                Object cam = XposedHelpers.callMethod(param.thisObject, "isCameraOpening");
                                if (Boolean.TRUE.equals(cam)) {
                                    return;
                                }
                            } catch (Throwable ignored) {
                            }

                            int resolved = orig;
                            if (settingMode == 0 && sAutoTargetHz > 0) {
                                resolved = resolveAutoPreferredMode(orig, param.thisObject);
                            } else if (isUnlockedHighMode(settingMode)) {
                                resolved = settingMode;
                            }
                            resolved = applyActiveCapToMode(resolved);
                            if (resolved != orig) {
                                param.args[0] = Integer.valueOf(resolved);
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "getWindowPreferredModeId error: " + t);
                        }
                    }
                }
            );
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook getWindowPreferredModeId failed: " + t);
        }

        // 4. OplusRefreshRatePolicyImpl.adjustRefreshForDefaultMax(int result, String reason)
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.server.wm.OplusRefreshRatePolicyImpl", cl,
                "adjustRefreshForDefaultMax", int.class, String.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            int settingMode = (Integer) XposedHelpers.callMethod(param.thisObject, "getCurrentSettingMode");
                            if (isUnlockedHighMode(settingMode) || (settingMode == 0 && sAutoTargetHz >= 144)) {
                                param.setResult(param.args[0]);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            );
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook adjustRefreshForDefaultMax failed: " + t);
        }

        // 5. OplusRefreshRatePolicyImpl.getMaxRateIdInLimit144()
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.server.wm.OplusRefreshRatePolicyImpl", cl,
                "getMaxRateIdInLimit144",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            int settingMode = (Integer) XposedHelpers.callMethod(param.thisObject, "getCurrentSettingMode");
                            if (isUnlockedHighMode(settingMode)) {
                                param.setResult(settingMode);
                            } else if (settingMode == 0 && sAutoTargetHz >= 144) {
                                int autoMode = hzToRateIndex(sAutoTargetHz);
                                if (autoMode > 0) {
                                    param.setResult(Integer.valueOf(autoMode));
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            );
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook getMaxRateIdInLimit144 failed: " + t);
        }

        // 6 & 7 & 8. OplusRefreshRatePolicyImpl$SettingsObserver hooks (hookAllMethods for ColorOS 16/17 + OxygenOS 17 compatibility)
        // - onRefreshRateSettingChange: keep mCurrentPickMode + mCurrentDefaultRateId synced with raw mode, reset mOverridePeakRefreshRate when stepping down
        // - updatePeakRefreshRate: sync peak_refresh_rate to DRM Hz; lock min_refresh_rate=targetHz for unlocked >=144 Hz, 0.0f for stock 120 Hz (full LTPO 1-120 Hz)
        // - resetMinRefreshRate: preserve min_refresh_rate for unlocked >=144 Hz, let 120/60/Auto stay 0.0f
        try {
            Class<?> observerCls = XposedHelpers.findClass(
                "com.android.server.wm.OplusRefreshRatePolicyImpl$SettingsObserver", cl
            );

            // 6a. onRefreshRateSettingChange(...) -> apply Power Save override, Auto target, and active Thermal/Battery caps
            try {
                XposedBridge.hookAllMethods(observerCls, "onRefreshRateSettingChange", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            sSettingsObserver = param.thisObject;
                            Context ctx = (Context) XposedHelpers.getObjectField(param.thisObject, "mContext");
                            if (ctx == null) {
                                return;
                            }
                            ContentResolver cr = ctx.getContentResolver();
                            reloadPolicyConfigs(cr);
                            int pickMode = XposedHelpers.getIntField(param.thisObject, "mCurrentPickMode");
                            int rawMode = getSecureIntUser0(cr, KEY_REFRESH_MODE, pickMode);
                            int effMode = resolveEffectiveSettingMode(cr, rawMode);
                            if (effMode == 8 && getMaxDrmHz(ctx) < 180) {
                                effMode = 7;
                            }
                            int prevMode = sSettingMode;
                            if (pickMode != effMode) {
                                XposedHelpers.setIntField(param.thisObject, "mCurrentPickMode", effMode);
                                pickMode = effMode;
                            }
                            sSettingMode = pickMode;
                            if (pickMode != 4 || !sLtpo144IdleEnabled) {
                                sIdle144LtpoActive = false;
                            }
                            if (effMode != prevMode || !shouldUseIdle165To120(pickMode)) {
                                sIdle165LtpoActive = false;
                            }
                            if (effMode != prevMode || !shouldUseSmartVideoIdle(pickMode)) {
                                sVideoIdleLtpoActive = false;
                            }

                            int defRateId;
                            if (effMode == 0) {
                                defRateId = (sAutoTargetHz > 0) ? hzToRateIndex(sAutoTargetHz) : 1;
                            } else {
                                defRateId = effMode;
                            }
                            defRateId = applyActiveCapToMode(defRateId);
                            try {
                                XposedHelpers.setIntField(param.thisObject, "mCurrentDefaultRateId", defRateId);
                            } catch (Throwable ignored) {
                            }

                            float hardCap = getHardCapHz();
                            if (!isUnlockedHighMode(effMode) || hardCap > 0.0f) {
                                try {
                                    XposedHelpers.setFloatField(param.thisObject, "mOverridePeakRefreshRate", 0.0f);
                                } catch (Throwable ignored) {
                                }
                            }
                            sWantDdicOc = isDdicOcRequested(cr);
                            syncTouchIdlePause(shouldPauseTouchIdle());
                            if (effMode != prevMode) {
                                DdicOverclockController ctrl = sDdicController;
                                if (ctrl != null) {
                                    ctrl.onModeUpdatedIdle(effMode);
                                }
                            }
                            // Re-sync peak/min refresh rate immediately if Power Save or hard cap changed (entered OR cleared!)
                            boolean capChanged = Math.abs(hardCap - sLastSyncedCapHz) > 0.5f;
                            sLastSyncedCapHz = hardCap;
                            if (effMode != rawMode || hardCap > 0.0f || capChanged) {
                                try {
                                    XposedHelpers.callMethod(param.thisObject, "updatePeakRefreshRate");
                                } catch (Throwable ignored) {
                                }
                            }
                            String logKey = rawMode + "/" + effMode + "/" + defRateId + "/" + sAutoTargetHz
                                + "/" + Math.round(hardCap) + "/" + sVideoCapActive + "/" + sIdle144LtpoActive
                                + "/" + sIdle165LtpoActive + "/" + sVideoIdleLtpoActive
                                + "/" + sPowerSaveActive + "/" + sPowerSaveHz;
                            if (!logKey.equals(sLastSettingLogKey)) {
                                sLastSettingLogKey = logKey;
                                XposedBridge.log(TAG + "onRefreshRateSettingChange raw=" + rawMode + " eff=" + effMode
                                    + " defId=" + defRateId + " auto=" + sAutoTargetHz + " hardCap=" + hardCap
                                    + " vid=" + sVideoCapActive + " idle144=" + sIdle144LtpoActive
                                    + " idle165=" + sIdle165LtpoActive + " vidIdle=" + sVideoIdleLtpoActive
                                    + " ps=" + sPowerSaveActive + "/" + sPowerSaveHz);
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "onRefreshRateSettingChange error: " + t);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook onRefreshRateSettingChange failed: " + t);
            }

            // 6b. updatePeakRefreshRate(...)
            try {
                XposedBridge.hookAllMethods(observerCls, "updatePeakRefreshRate", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            int pickMode = XposedHelpers.getIntField(param.thisObject, "mCurrentPickMode");
                            Context ctx = (Context) XposedHelpers.getObjectField(param.thisObject, "mContext");
                            if (ctx == null) {
                                sSettingMode = pickMode;
                                return;
                            }
                            ContentResolver cr = ctx.getContentResolver();
                            reloadPolicyConfigs(cr);
                            int rawMode = getSecureIntUser0(cr, KEY_REFRESH_MODE, pickMode);
                            int effMode = resolveEffectiveSettingMode(cr, rawMode);
                            if (effMode == 8 && getMaxDrmHz(ctx) < 180) {
                                effMode = 7;
                            }
                            if (pickMode != effMode && (isUnlockedHighMode(effMode) || (sPowerSaveActive && sPowerSaveHz != 0))) {
                                XposedHelpers.setIntField(param.thisObject, "mCurrentPickMode", effMode);
                                try {
                                    int defId = (effMode == 0 && sAutoTargetHz > 0) ? hzToRateIndex(sAutoTargetHz) : effMode;
                                    XposedHelpers.setIntField(param.thisObject, "mCurrentDefaultRateId", applyActiveCapToMode(defId));
                                } catch (Throwable ignored) {
                                }
                                pickMode = effMode;
                            }
                            sSettingMode = pickMode;
                            if (pickMode != 4 || !sLtpo144IdleEnabled) {
                                sIdle144LtpoActive = false;
                            }
                            if (!shouldUseIdle165To120(pickMode)) {
                                sIdle165LtpoActive = false;
                            }
                            if (!shouldUseSmartVideoIdle(pickMode)) {
                                sVideoIdleLtpoActive = false;
                            }
                            sWantDdicOc = isDdicOcRequested(cr);
                            syncTouchIdlePause(shouldPauseTouchIdle());
                            ensureDdicController(ctx);
                            if (pickMode != 4 || sWantDdicOc || sLastAppliedAA601Oc || sAA601PendingRevertOn165) {
                                notifyDdicSettingsChanged("updatePeakRefreshRate");
                            }

                            // Only HARD caps (battery/thermal/fixed video) lower peak_refresh_rate;
                            // transient touch-idle LTPO downshifts (144/165 -> 120) stay RAM-only inside policy!
                            float capHz = getHardCapHz();
                            if (pickMode == 0) {
                                float maxHz = (float) getMaxDrmHz(ctx);
                                float peak = (capHz > 0.0f) ? Math.min(capHz, maxHz) : maxHz;
                                try {
                                    XposedHelpers.setFloatField(param.thisObject, "mOverridePeakRefreshRate", capHz > 0.0f ? peak : 0.0f);
                                } catch (Throwable ignored) {
                                }
                                Settings.System.putFloat(cr, "peak_refresh_rate", peak);
                                Settings.System.putFloat(cr, "min_refresh_rate", 0.0f);
                                param.setResult(null);
                                return;
                            }

                            float baseHz = rateIndexToHz(pickMode);
                            if (baseHz > 0.0f) {
                                float finalHz = (capHz > 0.0f && capHz < baseHz) ? capHz : baseHz;
                                boolean lockMin = isUnlockedHighMode(hzToRateIndex(Math.round(finalHz)))
                                    && capHz <= 0.0f
                                    && (!sPowerSaveActive || sPowerSaveHz == -1)
                                    && (!sEcoRenderMode || sWantDdicOc);
                                try {
                                    XposedHelpers.setFloatField(param.thisObject, "mOverridePeakRefreshRate", finalHz);
                                } catch (Throwable ignored) {
                                }
                                Settings.System.putFloat(cr, "peak_refresh_rate", finalHz);
                                Settings.System.putFloat(cr, "min_refresh_rate", lockMin ? finalHz : 0.0f);
                                param.setResult(null);
                                if (isUnlockedHighMode(pickMode) && (sHighTempCapHz > 0.0f || sLastRawHighTempStatus > 0)) {
                                    reevaluateHighTempVote("mode_switch_" + pickMode);
                                }
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "updatePeakRefreshRate error: " + t);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook updatePeakRefreshRate failed: " + t);
            }

            // 7. resetMinRefreshRate(...)
            try {
                XposedBridge.hookAllMethods(observerCls, "resetMinRefreshRate", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            Context ctx = (Context) XposedHelpers.getObjectField(param.thisObject, "mContext");
                            if (ctx != null) {
                                ensureDdicController(ctx);
                            }
                            int pickMode = XposedHelpers.getIntField(param.thisObject, "mCurrentPickMode");
                            if (!isUnlockedHighMode(pickMode) || getActiveCapHz() > 0.0f || (sPowerSaveActive && sPowerSaveHz != -1)) {
                                return;
                            }
                            if (sEcoRenderMode && !sWantDdicOc) {
                                return;
                            }
                            float targetHz = rateIndexToHz(pickMode);
                            if (ctx != null && targetHz > 0.0f) {
                                ContentResolver cr = ctx.getContentResolver();
                                float cur = Settings.System.getFloat(cr, "min_refresh_rate", 0.0f);
                                if (Math.abs(cur - targetHz) > 0.5f) {
                                    Settings.System.putFloat(cr, "min_refresh_rate", targetHz);
                                }
                            }
                            param.setResult(null);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "resetMinRefreshRate error: " + t);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook resetMinRefreshRate failed: " + t);
            }

            // 8. SettingsObserver constructors -> eager DDIC controller + Policy config init on boot
            XposedBridge.hookAllConstructors(observerCls, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        sSettingsObserver = param.thisObject;
                        try {
                            Object weak = XposedHelpers.getObjectField(param.thisObject, "mOutter");
                            if (weak instanceof java.lang.ref.WeakReference) {
                                Object out = ((java.lang.ref.WeakReference<?>) weak).get();
                                if (out != null && isPrimaryDisplayPolicy(out)) {
                                    sPolicyImpl = out;
                                    attachPointerEventListenerIfReady(out);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        Context ctx = (Context) XposedHelpers.getObjectField(param.thisObject, "mContext");
                        if (ctx != null) {
                            reloadPolicyConfigs(ctx.getContentResolver());
                            ensureDdicController(ctx);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook SettingsObserver class failed: " + t);
        }

        // 9. OPlusExternalRefreshRateManager + OPlusSurfaceFlingerController (clean TouchIdle interception)
        // Keeps OEM's retained TouchIdleBean untouched; clones outgoing config only when pausing TouchIdle
        // (DDIC OC, games/UfoHzTest, or user-disabled Eco Render), and replays native config when resuming.
        try {
            Class<?> extMgrCls = XposedHelpers.findClass(
                "com.oplus.vrr.OPlusExternalRefreshRateManager", cl
            );
            try {
                Method mHandle = extMgrCls.getDeclaredMethod("handleTouchIdleConfig", boolean.class);
                mHandle.setAccessible(true);
                sExtHandleTouchIdleConfig = mHandle;
            } catch (Throwable ignored) {
            }
            try {
                Field fPause = extMgrCls.getDeclaredField("mTouchIdleShouldPause");
                fPause.setAccessible(true);
                sExtNativePauseField = fPause;
            } catch (Throwable ignored) {
            }
            XposedBridge.hookAllConstructors(extMgrCls, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    sExternalRrMgr = param.thisObject;
                    if (shouldPauseTouchIdle()) {
                        syncTouchIdlePause(true);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(extMgrCls, "checkStatusByList", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    sExternalRrMgr = param.thisObject;
                    if (shouldPauseTouchIdle()) {
                        param.setResult(Boolean.TRUE);
                    }
                }
            });
            XposedBridge.hookAllMethods(extMgrCls, "setFrontPackageName", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    sExternalRrMgr = param.thisObject;
                    if (param.args != null && param.args.length >= 1 && param.args[0] instanceof String) {
                        String pkg = (String) param.args[0];
                        DdicOverclockController ctrl = sDdicController;
                        if (ctrl != null) {
                            ctrl.onFrontPackageChanged(pkg);
                        } else {
                            sFrontPkg = pkg;
                            sFrontIsVideoApp = isVideoAppPackage(pkg);
                            sVideoCapActive = (sVideoAppHz > 0) && sFrontIsVideoApp;
                        }
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook OPlusExternalRefreshRateManager failed: " + t);
        }

        // 9a. OPlusSurfaceFlingerController outgoing TouchIdle clone guard (non-mutating)
        try {
            Class<?> sfCtrlCls = XposedHelpers.findClass("com.oplus.vrr.OPlusSurfaceFlingerController", cl);
            Class<?> beanCls = XposedHelpers.findClass("com.oplus.vrr.bean.TouchIdleBean", cl);
            try {
                Method getInst = sfCtrlCls.getDeclaredMethod("getInstance");
                getInst.setAccessible(true);
                sSfVrrController = getInst.invoke(null);
            } catch (Throwable ignored) {
            }
            try {
                Method sendPause = sfCtrlCls.getDeclaredMethod("setTouchIdleShouldPause", boolean.class);
                sendPause.setAccessible(true);
                sSfSendTouchIdlePause = sendPause;
            } catch (Throwable ignored) {
            }
            try {
                Constructor<?> copyCtor = beanCls.getDeclaredConstructor(beanCls);
                copyCtor.setAccessible(true);
                sTouchIdleBeanCopyCtor = copyCtor;
                String[] swNames = new String[]{"setEnable", "setHwEnable", "setSwEnable", "setAdfrEnable"};
                Method[] swMethods = new Method[swNames.length];
                for (int i = 0; i < swNames.length; i++) {
                    swMethods[i] = beanCls.getDeclaredMethod(swNames[i], boolean.class);
                    swMethods[i].setAccessible(true);
                }
                sTouchIdleBeanDisableMethods = swMethods;
            } catch (Throwable ignored) {
            }
            XposedHelpers.findAndHookMethod(sfCtrlCls, "setTouchIdleConfig", beanCls, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        sSfVrrController = param.thisObject;
                        Object orig = param.args[0];
                        if (orig == null || !shouldPauseTouchIdle()) {
                            return;
                        }
                        Constructor<?> ctor = sTouchIdleBeanCopyCtor;
                        Method[] dis = sTouchIdleBeanDisableMethods;
                        if (ctor != null && dis != null) {
                            Object clone = ctor.newInstance(orig);
                            for (Method m : dis) {
                                m.invoke(clone, Boolean.FALSE);
                            }
                            param.args[0] = clone;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            XposedHelpers.findAndHookMethod(sfCtrlCls, "setTouchIdleShouldPause", boolean.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    sSfVrrController = param.thisObject;
                    if (shouldPauseTouchIdle()) {
                        param.args[0] = Boolean.TRUE;
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked OPlusSurfaceFlingerController TouchIdle bridge");
        } catch (Throwable ignored) {
        }

        // 9b. PowerManagerService user touch activity hook (fallback if PointerEventListener isn't bound)
        try {
            Class<?> pmsCls = XposedHelpers.findClass("com.android.server.power.PowerManagerService", cl);
            XC_MethodHook touchHook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (sPointerListenerBound) {
                        return;
                    }
                    boolean active144 = sLtpo144IdleEnabled && sSettingMode == 4;
                    boolean active165 = shouldUseIdle165To120(sSettingMode);
                    boolean activeVid = sFrontIsVideoApp && sVideoAppHz == 0;
                    if (!active144 && !active165 && !activeVid && !sIdle144LtpoActive && !sIdle165LtpoActive && !sVideoIdleLtpoActive) {
                        return;
                    }
                    int event = extractUserActivityEvent(param.args);
                    // 1 = BUTTON, 2 = TOUCH, 3 = ACCESSIBILITY
                    if (event == 1 || event == 2 || event == 3) {
                        DdicOverclockController ctrl = sDdicController;
                        if (ctrl != null) {
                            ctrl.onUserTouchActivity();
                        }
                    }
                }
            };
            java.util.Set<XC_MethodHook.Unhook> uTouch = XposedBridge.hookAllMethods(pmsCls, "userActivityNoUpdateLocked", touchHook);
            int hookedCount = (uTouch != null) ? uTouch.size() : 0;
            if (hookedCount == 0) {
                java.util.Set<XC_MethodHook.Unhook> uAlt = XposedBridge.hookAllMethods(pmsCls, "userActivityInternal", touchHook);
                hookedCount = (uAlt != null) ? uAlt.size() : 0;
            }
            XposedBridge.log(TAG + "Hooked PowerManagerService touch activity for Smart Idle LTPO (" + hookedCount + " overloads)");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook PowerManagerService userActivity failed: " + t);
        }

        // 10. OplusRefreshRatePolicyImpl.getLauncherRateId(int)
        // Stock config gives com.android.launcher rateId=7 (165 Hz), which causes PRIORITY_START_ANIMATION_BOOST
        // and PRIORITY_LAUNCHER_REQUEST to drop 185/200 Hz -> 165 Hz -> 185/200 Hz on swipe-up and app launch.
        // Respect active thermal cap (sHighTempCapHz) so we never spike above PRIORITY_HIGH_TEMPERATURE when hot.
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.server.wm.OplusRefreshRatePolicyImpl", cl,
                "getLauncherRateId", int.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            int settingMode = (Integer) XposedHelpers.callMethod(param.thisObject, "getCurrentSettingMode");
                            sSettingMode = settingMode;
                            float activeCap = getActiveCapHz();
                            if (isUnlockedHighMode(settingMode)) {
                                float capHz = rateIndexToHz(settingMode);
                                float ht = sHighTempCapHz;
                                if (ht > 0.0f && ht < capHz) {
                                    capHz = ht;
                                }
                                if (activeCap > 0.0f && activeCap < capHz) {
                                    capHz = activeCap;
                                }
                                param.setResult(hzToRateIndex(Math.round(capHz)));
                            } else if (activeCap > 0.0f) {
                                int baseMode = (settingMode == 0 && sAutoTargetHz > 0) ? hzToRateIndex(sAutoTargetHz) : settingMode;
                                float baseHz = (baseMode > 0) ? rateIndexToHz(baseMode) : 120.0f;
                                if (activeCap < baseHz) {
                                    param.setResult(hzToRateIndex(Math.round(activeCap)));
                                }
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "getLauncherRateId error: " + t);
                        }
                    }
                }
            );
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook getLauncherRateId failed: " + t);
        }

        // 10b. OplusRefreshRatePolicyImpl.setHighTemperatureStatus(int status, int rate)
        // Capture policy instance and last raw thermal request from horae so we can re-evaluate
        // cleanly when battery crosses our 45.0 C / 43.5 C hysteresis thresholds.
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.server.wm.OplusRefreshRatePolicyImpl", cl,
                "setHighTemperatureStatus", int.class, int.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        sPolicyImpl = param.thisObject;
                        int status = (Integer) param.args[0];
                        int rateArg = (Integer) param.args[1];
                        sLastRawHighTempStatus = status;
                        sLastRawHighTempRateArg = rateArg;
                        if (status <= 0) {
                            sThermalThrottleLatched = false;
                        }
                    }
                }
            );
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook setHighTemperatureStatus failed: " + t);
        }

        // 11. OplusRefreshRateCore.updateVoteLocked(int priority, Vote vote)
        // Combined thermal & anti-flicker guard:
        // - For PRIORITY_HIGH_TEMPERATURE (80) in unlocked high modes (144/165/185/200 Hz):
        //   * Below 45.0 C (hysteresis release < 43.5 C): suppress premature 40-44 C thermal drop -> keep full Hz!
        //   * At 45.0-49.9 C: allow thermal throttle but floor at >= 120 Hz (never drop to 90/60 Hz).
        //   * At >= 50.0 C: emergency hardware safety valve, pass stock vote untouched.
        // - For boost/launcher priorities (40/85/90):
        //   * Keep aligned to effective cap (full Hz when cool, 120 Hz when thermally throttled)
        //     so neither 200->165->200 nor 120->200->120 brightness jumps can occur.
        try {
            final Class<?> coreCls = XposedHelpers.findClass(
                "com.android.server.wm.OplusRefreshRateCore", cl
            );
            final Class<?> voteCls = XposedHelpers.findClass(
                "com.android.server.wm.OplusRefreshRateCore$Vote", cl
            );
            java.util.Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(
                coreCls, "updateVoteLocked",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (param.args == null || param.args.length < 2) {
                                return;
                            }
                            if (sRefreshRateCore == null) {
                                sRefreshRateCore = param.thisObject;
                            }
                            int priorityIdx = -1;
                            int voteIdx = -1;
                            for (int i = 0; i < param.args.length; i++) {
                                Object a = param.args[i];
                                if (a != null && voteCls.isInstance(a)) {
                                    voteIdx = i;
                                    break;
                                }
                            }
                            if (voteIdx < 0) {
                                // Vote arg is null (clearing a vote): locate the standard (int, Vote) or (int, int, Vote) slot
                                voteIdx = (param.args.length == 2) ? 1 : (param.args.length >= 3 && param.args[2] == null ? 2 : 1);
                            }
                            priorityIdx = (voteIdx > 0 && param.args[voteIdx - 1] instanceof Integer)
                                ? (voteIdx - 1)
                                : (param.args[0] instanceof Integer ? 0 : -1);
                            if (priorityIdx < 0 || voteIdx < 0) {
                                return;
                            }

                            int priority = ((Integer) param.args[priorityIdx]).intValue();
                            Object vote = param.args[voteIdx];

                            boolean isHighTempPrio = (priority == PRIORITY_HIGH_TEMPERATURE);
                            boolean isBoostPrio = (priority == PRIORITY_START_ANIMATION_BOOST
                                || priority == PRIORITY_LAUNCHER_REQUEST
                                || priority == PRIORITY_ANIMATION_BOOST);
                            boolean isAppCapPrio = (priority == PRIORITY_APP_REQUEST
                                || priority == PRIORITY_FLEXIBLE_WINDOW
                                || priority == PRIORITY_GAME_REQUEST
                                || priority == PRIORITY_POCKET_STUDIO);
                            if (!isHighTempPrio && !isBoostPrio && !isAppCapPrio) {
                                String pName = resolvePriorityName(voteCls, priority);
                                if ("PRIORITY_HIGH_TEMPERATURE".equals(pName)) {
                                    PRIORITY_HIGH_TEMPERATURE = priority;
                                    isHighTempPrio = true;
                                } else if ("PRIORITY_START_ANIMATION_BOOST".equals(pName)) {
                                    PRIORITY_START_ANIMATION_BOOST = priority;
                                    isBoostPrio = true;
                                } else if ("PRIORITY_LAUNCHER_REQUEST".equals(pName)) {
                                    PRIORITY_LAUNCHER_REQUEST = priority;
                                    isBoostPrio = true;
                                } else if ("PRIORITY_ANIMATION_BOOST".equals(pName)) {
                                    PRIORITY_ANIMATION_BOOST = priority;
                                    isBoostPrio = true;
                                } else if ("PRIORITY_APP_REQUEST".equals(pName)) {
                                    PRIORITY_APP_REQUEST = priority;
                                    isAppCapPrio = true;
                                } else if ("PRIORITY_FLEXIBLE_WINDOW".equals(pName)) {
                                    PRIORITY_FLEXIBLE_WINDOW = priority;
                                    isAppCapPrio = true;
                                } else if ("PRIORITY_GAME_REQUEST".equals(pName)) {
                                    PRIORITY_GAME_REQUEST = priority;
                                    isAppCapPrio = true;
                                } else if ("PRIORITY_POCKET_STUDIO".equals(pName)) {
                                    PRIORITY_POCKET_STUDIO = priority;
                                    isAppCapPrio = true;
                                }
                            }

                            if (isHighTempPrio) {
                                sRefreshRateCore = param.thisObject;
                                float prevHtCap = sHighTempCapHz;
                                if (vote == null) {
                                    sHighTempCapHz = 0.0f;
                                    if (sThermalTriggerC <= 0 || sBatteryTempC < getThermalReleaseC()) {
                                        sThermalThrottleLatched = false;
                                    }
                                    if (prevHtCap > 0.0f) {
                                        notifyDdicSettingsChanged("high_temp_clear");
                                    }
                                    return;
                                }
                                float origRate = XposedHelpers.getFloatField(vote, "mRefreshRate");
                                // If user selected Stock ColorOS thermal policy (trigger == 0), pass untouched
                                if (sThermalTriggerC <= 0) {
                                    sHighTempCapHz = origRate;
                                    if (sLastRawHighTempStatus <= 0) {
                                        sLastRawHighTempStatus = 1;
                                    }
                                    if (Math.abs(origRate - prevHtCap) > 0.5f) {
                                        notifyDdicSettingsChanged("high_temp_stock");
                                    }
                                    return;
                                }
                                float tempC = readLiveBatteryTempC();
                                float triggerC = (float) sThermalTriggerC;
                                float releaseC = getThermalReleaseC();
                                float emergencyC = getThermalEmergencyC();
                                // Emergency safety valve -> pass stock thermal vote untouched
                                if (tempC >= emergencyC) {
                                    sThermalThrottleLatched = true;
                                    sHighTempCapHz = origRate;
                                    if (Math.abs(origRate - prevHtCap) > 0.5f) {
                                        notifyDdicSettingsChanged("high_temp_emerg");
                                    }
                                    return;
                                }
                                // Update user-configured trigger / release hysteresis latch
                                if (tempC > 0.0f) {
                                    if (tempC >= triggerC) {
                                        sThermalThrottleLatched = true;
                                    } else if (tempC < releaseC) {
                                        sThermalThrottleLatched = false;
                                    }
                                }
                                // Below user trigger threshold -> suppress premature ColorOS thermal throttle
                                if (tempC > 0.0f && !sThermalThrottleLatched) {
                                    param.args[voteIdx] = null;
                                    sHighTempCapHz = 0.0f;
                                    if (prevHtCap > 0.0f) {
                                        notifyDdicSettingsChanged("high_temp_suppressed");
                                    }
                                    String key = "sup_" + Math.round(origRate) + "_" + Math.round(tempC) + "_" + sThermalTriggerC;
                                    if (!key.equals(sLastThermalLogKey)) {
                                        sLastThermalLogKey = key;
                                        XposedBridge.log(TAG + "Thermal cap suppressed: orig=" + origRate + "Hz at " + tempC + "C (< " + triggerC + "C)");
                                    }
                                    return;
                                }
                                // Active custom thermal throttle -> apply exact user-configured target cap Hz
                                float targetCapHz = (float) sThermalCapHz;
                                if (Math.abs(targetCapHz - origRate) > 0.5f) {
                                    Object capVote = createVoteForHz(voteCls, targetCapHz, null);
                                    if (capVote != null) {
                                        param.args[voteIdx] = capVote;
                                        String key = "cap_" + Math.round(origRate) + "_" + Math.round(targetCapHz) + "_" + Math.round(tempC);
                                        if (!key.equals(sLastThermalLogKey)) {
                                            sLastThermalLogKey = key;
                                            XposedBridge.log(TAG + "Thermal cap applied: orig=" + origRate + "Hz -> " + targetCapHz + "Hz at " + tempC + "C");
                                        }
                                    }
                                }
                                sHighTempCapHz = targetCapHz;
                                if (Math.abs(targetCapHz - prevHtCap) > 0.5f) {
                                    notifyDdicSettingsChanged("high_temp_cap");
                                }
                                return;
                            }

                            if ((!isBoostPrio && !isAppCapPrio) || vote == null) {
                                return;
                            }
                            String reqSrc = null;
                            try {
                                reqSrc = (String) XposedHelpers.getObjectField(vote, "mRequestSource");
                            } catch (Throwable ignored) {
                            }
                            if (isAppCapPrio && (isCameraOpeningSafe(sPolicyImpl)
                                || isCameraPackage(reqSrc)
                                || isCameraPackage(sFrontPkg))) {
                                return;
                            }
                            int mode = sSettingMode;
                            if (mode <= 0 && sPolicyImpl != null) {
                                try {
                                    mode = (Integer) XposedHelpers.callMethod(sPolicyImpl, "getCurrentSettingMode");
                                    if (mode > 0) {
                                        sSettingMode = mode;
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                            float activeCap = getActiveCapHz();
                            boolean explicitHigh = isUnlockedHighMode(mode);
                            float targetHz = explicitHigh
                                ? rateIndexToHz(mode)
                                : ((mode == 0 && sAutoTargetHz >= 144) ? rateIndexToHz(hzToRateIndex(sAutoTargetHz)) : 0.0f);
                            if (targetHz <= 0.0f && activeCap <= 0.0f) {
                                return;
                            }

                            // Read live PRIORITY_HIGH_TEMPERATURE directly from mVotes so it is never stale
                            float highTempHz = 0.0f;
                            try {
                                SparseArray<?> votes = (SparseArray<?>) XposedHelpers.getObjectField(param.thisObject, "mVotes");
                                if (votes != null) {
                                    Object htVote = votes.get(PRIORITY_HIGH_TEMPERATURE);
                                    if (htVote != null) {
                                        highTempHz = XposedHelpers.getFloatField(htVote, "mRefreshRate");
                                    }
                                }
                            } catch (Throwable ignored) {
                                highTempHz = sHighTempCapHz;
                            }
                            sHighTempCapHz = highTempHz;

                            float effectiveCapHz = targetHz > 0.0f ? targetHz : 999.0f;
                            if (highTempHz > 0.0f && highTempHz < effectiveCapHz) {
                                effectiveCapHz = highTempHz;
                            }
                            if (activeCap > 0.0f && activeCap < effectiveCapHz) {
                                effectiveCapHz = activeCap;
                            }
                            if (effectiveCapHz >= 900.0f) {
                                return;
                            }
                            float curRate = XposedHelpers.getFloatField(vote, "mRefreshRate");
                            boolean allowUpgrade = targetHz > 0.0f
                                && !isOemSafetyGuardActive(sPolicyImpl)
                                && !(sIdle144LtpoActive && mode == 4)
                                && !(sIdle165LtpoActive && mode == 7)
                                && !sVideoIdleLtpoActive
                                && !(sVideoCapActive && sVideoAppHz > 0);
                            float minUpgradeRate = explicitHigh ? 30.5f : (sAutoKeep60 ? 60.5f : 30.5f);
                            boolean shouldUpgrade = (allowUpgrade && curRate > minUpgradeRate && curRate + 0.5f < effectiveCapHz);
                            boolean shouldClamp = ((highTempHz > 0.0f || activeCap > 0.0f) && curRate - 0.5f > effectiveCapHz);
                            if (shouldUpgrade || shouldClamp) {
                                Object adjusted = createVoteForHz(voteCls, effectiveCapHz, reqSrc);
                                if (adjusted != null) {
                                    param.args[voteIdx] = adjusted;
                                    if (!sLoggedAnimBoostUpgrade) {
                                        sLoggedAnimBoostUpgrade = true;
                                        XposedBridge.log(TAG + "Vote aligned: prio=" + priority + " src=" + reqSrc
                                            + " " + curRate + " -> " + effectiveCapHz + "Hz");
                                    }
                                }
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "updateVoteLocked error: " + t);
                        }
                    }
                }
            );
            XposedBridge.log(TAG + "Hooked updateVoteLocked (" + (hooks != null ? hooks.size() : 0) + " overloads)");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook updateVoteLocked failed: " + t);
        }

        XposedBridge.log(TAG + "system_server hooks installed");
    }

    private void hookSettings(final ClassLoader cl) {
        XposedBridge.log(TAG + "Hooking com.android.settings refresh rate UI (universal OnePlus v2.24)...");

        final String utilsName = "com.oplus.settings.feature.display.ScreenRefreshUtils";
        final String fragName = "com.oplus.settings.feature.display.ScreenRefreshRateFragment";
        Class<?> tmpUtilsCls = null;
        try {
            tmpUtilsCls = XposedHelpers.findClass(utilsName, cl);
        } catch (Throwable ignored) {
        }
        final Class<?> settingsUtilsCls = tmpUtilsCls;
        Class<?> tmpFragCls = null;
        try {
            tmpFragCls = XposedHelpers.findClass(fragName, cl);
        } catch (Throwable ignored) {
        }
        final Class<?> fragCls = tmpFragCls;

        // 1. Report real max hardware Hz (165 on OP15, 185 on OP16) as extreme refresh level rate
        if (settingsUtilsCls != null) {
            try {
                XposedBridge.hookAllMethods(settingsUtilsCls, "getExtremeRefreshLevelRate", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        int maxHz = getMaxDrmHz(null);
                        if (maxHz >= 120) {
                            param.setResult(maxHz);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook getExtremeRefreshLevelRate failed: " + t);
            }

            // 2. Map 144/165/185 Hz, custom DTBO OC rates (195+ Hz) and DDIC OC (OP16 200 Hz / OP15 185 Hz)
            try {
                XposedHelpers.findAndHookMethod(settingsUtilsCls, "hzToRateIndex", int.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        int hz = (Integer) param.args[0];
                        if (isSoftDdicOcRate(null, hz)) {
                            int baseHz = getSoftDdicBaseDrmHz(null);
                            param.setResult(Integer.valueOf(baseHz == 185 ? 8 : 7));
                        } else if (hz == 185) {
                            param.setResult(Integer.valueOf(getMaxDrmHz(null) >= 180 ? 8 : 7));
                        } else if (hz == 165) {
                            param.setResult(Integer.valueOf(7));
                        } else if (hz == 144) {
                            param.setResult(Integer.valueOf(4));
                        } else {
                            int customId = findCustomDtboRateId(hz);
                            if (customId > 0) {
                                param.setResult(Integer.valueOf(customId));
                            }
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook hzToRateIndex failed: " + t);
            }

            // 2b. choiceModeRateToWmsMode(int hz) -> stock maps any >120 to 8; map accurately to exact rateId (3/4/7/8/9+)
            try {
                XposedBridge.hookAllMethods(settingsUtilsCls, "choiceModeRateToWmsMode", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length >= 1 && param.args[0] instanceof Integer) {
                            int hz = ((Integer) param.args[0]).intValue();
                            if (hz >= 115) {
                                param.setResult(Integer.valueOf(resolveSettingsRateIndex(settingsUtilsCls, hz)));
                            }
                        }
                    }
                });
            } catch (Throwable ignored) {
            }

            // 3. Preserve selected high refresh rate when tapping High refresh rate radio button,
            //    WITHOUT ever clobbering an explicit 120/144/165 dropdown selection!
            try {
                XposedBridge.hookAllMethods(settingsUtilsCls, "normalizeHighRefreshGear", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (Boolean.TRUE.equals(sApplyingChoiceHz.get())) {
                                if (param.args != null && param.args.length >= 2 && param.args[1] instanceof Integer) {
                                    param.setResult(param.args[1]);
                                }
                                return;
                            }
                            if (param.args == null || param.args.length < 2
                                || !(param.args[0] instanceof Context)
                                || !(param.args[1] instanceof Integer)) {
                                return;
                            }
                            Context ctx = (Context) param.args[0];
                            int mode = ((Integer) param.args[1]).intValue();
                            if (mode >= 3) {
                                int maxHz = getMaxDrmHz(ctx);
                                int maxModeIdx = resolveSettingsRateIndex(settingsUtilsCls, maxHz);
                                // Preserve explicit 144 Hz (mode=4) unless 144 Hz is the device's max radio target
                                if (mode == 4 && maxModeIdx != 4) {
                                    param.setResult(Integer.valueOf(4));
                                    return;
                                }
                                int choice = getSecureIntUser0(ctx.getContentResolver(), KEY_CHOICE_RATE, maxHz);
                                if (!isValidHighChoice(ctx, choice)) {
                                    choice = maxHz;
                                }
                                param.setResult(Integer.valueOf(resolveSettingsRateIndex(settingsUtilsCls, choice)));
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "normalizeHighRefreshGear error: " + t);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook normalizeHighRefreshGear failed: " + t);
            }

            // 4. setChoiceModeRate(Context, int hz) -> write choice_mode_rate FIRST, then oplus_customize_screen_refresh_rate,
            //    and sync peak/min_refresh_rate cleanly (user 0)
            try {
                XposedBridge.hookAllMethods(settingsUtilsCls, "setChoiceModeRate", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (param.args == null || param.args.length < 2
                                || !(param.args[0] instanceof Context)
                                || !(param.args[1] instanceof Integer)) {
                                return;
                            }
                            Context ctx = (Context) param.args[0];
                            int hz = ((Integer) param.args[1]).intValue();
                            int modeIdx = applySelectedHighHz(ctx, settingsUtilsCls, null, null, hz);
                            param.setResult(Integer.valueOf(modeIdx));
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "setChoiceModeRate error: " + t);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook setChoiceModeRate failed: " + t);
            }

            // 5. setRateMode(Context, int) -> sync min/peak_refresh_rate & support ColorOS 16 without sub-dropdown
            try {
                XposedBridge.hookAllMethods(settingsUtilsCls, "setRateMode", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (Boolean.TRUE.equals(sApplyingChoiceHz.get())) {
                                return;
                            }
                            if (param.args == null || param.args.length < 2
                                || !(param.args[0] instanceof Context)
                                || !(param.args[1] instanceof Integer)) {
                                return;
                            }
                            Context ctx = (Context) param.args[0];
                            int reqMode = ((Integer) param.args[1]).intValue();
                            // On OP15 AA601: if leaving 185 Hz (mode=7, choice=185) via Auto/60 radio button,
                            // unlatch 00 e1 -> 00 f0 -> 00 fc inside mode=7 (0x60=06) BEFORE mode changes!
                            if (reqMode != 7 && isAA601Panel() && getSoftDdicOcHz(ctx) == 185) {
                                ContentResolver cr = ctx.getContentResolver();
                                if (getSecureIntUser0(cr, KEY_REFRESH_MODE, 0) == 7
                                    && getSecureIntUser0(cr, KEY_CHOICE_RATE, 0) == 185) {
                                    putSecureIntUser0(cr, KEY_CHOICE_RATE, 165);
                                    try {
                                        Thread.sleep(320L);
                                    } catch (InterruptedException ignored) {
                                    }
                                }
                            }
                            // On ColorOS 16 builds without sub-dropdown, selecting High (mode 3) unlocks max/chosen >120 Hz.
                            // On ColorOS 17 / OxygenOS 17 WITH sub-dropdown, do NOT override explicit mode 3 (120 Hz) back to 165 Hz!
                            if (!sHasSubDropdown && reqMode == 3) {
                                int maxHz = getMaxDrmHz(ctx);
                                if (maxHz > 120) {
                                    int choice = getSecureIntUser0(ctx.getContentResolver(), KEY_CHOICE_RATE, maxHz);
                                    if (!isValidHighChoice(ctx, choice)) {
                                        choice = maxHz;
                                    }
                                    if (choice > 120) {
                                        param.args[1] = Integer.valueOf(resolveSettingsRateIndex(settingsUtilsCls, choice));
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Context)) {
                                return;
                            }
                            Object res = param.getResult();
                            if (!(res instanceof Integer)) {
                                return;
                            }
                            Context ctx = (Context) param.args[0];
                            int appliedMode = ((Integer) res).intValue();
                            ContentResolver cr = ctx.getContentResolver();
                            float maxHz = (float) getMaxDrmHz(ctx);
                            if (appliedMode == 0) {
                                Settings.System.putFloat(cr, "min_refresh_rate", 0.0f);
                                Settings.System.putFloat(cr, "peak_refresh_rate", maxHz);
                            } else if (appliedMode == 2) {
                                Settings.System.putFloat(cr, "min_refresh_rate", 0.0f);
                                Settings.System.putFloat(cr, "peak_refresh_rate", 60.0f);
                            } else if (appliedMode == 3) {
                                Settings.System.putFloat(cr, "peak_refresh_rate", 120.0f);
                                Settings.System.putFloat(cr, "min_refresh_rate", 0.0f);
                            } else {
                                float hz = rateIndexToHz(appliedMode);
                                if (hz > 0.0f) {
                                    Settings.System.putFloat(cr, "peak_refresh_rate", hz);
                                    boolean eco = true;
                                    try {
                                        eco = Settings.Global.getInt(cr, KEY_ECO_RENDER_MODE, 1) != 0;
                                    } catch (Throwable ignored) {
                                    }
                                    int choice = getSecureIntUser0(cr, KEY_CHOICE_RATE, Math.round(hz));
                                    boolean lockMin = isUnlockedHighMode(appliedMode) && (!eco || isSoftDdicOcRate(ctx, choice));
                                    Settings.System.putFloat(cr, "min_refresh_rate", lockMin ? hz : 0.0f);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook setRateMode failed: " + t);
            }
        }

        if (fragCls != null) {
            // 6. setupRefreshRateSettingEntries(...) -> dynamically populate hardware-supported high rates
            //    (120/144/165 on OP15; 120/144/165/185/200 on OP16 AA688) and apply directly without fragile reflection
            try {
                XposedBridge.hookAllMethods(fragCls, "setupRefreshRateSettingEntries", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(final MethodHookParam param) {
                        try {
                            sHasSubDropdown = true;
                            final Object pref = XposedHelpers.getObjectField(param.thisObject, "mRefreshRateSettingPreference");
                            if (pref == null) {
                                return;
                            }
                            Context ctx = resolveFragmentContext(param.thisObject, pref);
                            int[] menuRates = getMenuRates(ctx);
                            String unit = hzUnitSuffix();
                            String[] entries = new String[menuRates.length];
                            String[] values = new String[menuRates.length];
                            for (int i = 0; i < menuRates.length; i++) {
                                entries[i] = menuRates[i] + unit;
                                values[i] = String.valueOf(menuRates[i]);
                            }
                            XposedHelpers.callMethod(pref, "setEntries", (Object) entries);
                            XposedHelpers.callMethod(pref, "setEntryValues", (Object) values);

                            Class<?> listenerIface = XposedHelpers.findClass("androidx.preference.Preference$OnPreferenceChangeListener", cl);
                            Object listener = Proxy.newProxyInstance(
                                cl,
                                new Class<?>[]{listenerIface},
                                new InvocationHandler() {
                                    @Override
                                    public Object invoke(Object proxy, Method method, Object[] args) {
                                        String name = method.getName();
                                        if ("equals".equals(name)) {
                                            return Boolean.valueOf(proxy == (args != null && args.length > 0 ? args[0] : null));
                                        }
                                        if ("hashCode".equals(name)) {
                                            return Integer.valueOf(System.identityHashCode(proxy));
                                        }
                                        if ("toString".equals(name)) {
                                            return "OP16HzUnlock$OnPreferenceChangeListener";
                                        }
                                        if ("onPreferenceChange".equals(name) && args != null && args.length >= 2) {
                                            try {
                                                int hz = Integer.parseInt(String.valueOf(args[1]).trim());
                                                Context c = resolveFragmentContext(param.thisObject, pref);
                                                applySelectedHighHz(c, settingsUtilsCls, param.thisObject, pref, hz);
                                                return Boolean.TRUE;
                                            } catch (Throwable t) {
                                                XposedBridge.log(TAG + "onPreferenceChange error: " + t);
                                                return Boolean.FALSE;
                                            }
                                        }
                                        return null;
                                    }
                                }
                            );
                            XposedHelpers.callMethod(pref, "setOnPreferenceChangeListener", listener);
                            param.setResult(null);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "setupRefreshRateSettingEntries error: " + t);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook setupRefreshRateSettingEntries skipped/not present (ColorOS 16 fallback active): " + t);
            }

            // 6b. applyRefreshRateSetting(...) -> if invoked by any ROM confirm dialog / callback, route through applySelectedHighHz
            try {
                XposedBridge.hookAllMethods(fragCls, "applyRefreshRateSetting", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (param.args != null && param.args.length >= 1 && param.args[0] instanceof Integer) {
                                int hz = ((Integer) param.args[0]).intValue();
                                Object pref = null;
                                try {
                                    pref = XposedHelpers.getObjectField(param.thisObject, "mRefreshRateSettingPreference");
                                } catch (Throwable ignored) {
                                }
                                Context c = resolveFragmentContext(param.thisObject, pref);
                                applySelectedHighHz(c, settingsUtilsCls, param.thisObject, pref, hz);
                                param.setResult(null);
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "applyRefreshRateSetting error: " + t);
                        }
                    }
                });
            } catch (Throwable ignored) {
            }

            // 7. refreshRateSettingSummary(...) -> show exact selected Hz from Settings.Secure (user 0)
            try {
                XposedBridge.hookAllMethods(fragCls, "refreshRateSettingSummary", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            sHasSubDropdown = true;
                            Object pref = XposedHelpers.getObjectField(param.thisObject, "mRefreshRateSettingPreference");
                            if (pref == null) {
                                return;
                            }
                            Context ctx = resolveFragmentContext(param.thisObject, pref);
                            int maxHz = getMaxDrmHz(ctx);
                            int choice = (param.args != null && param.args.length >= 2 && param.args[1] instanceof Integer)
                                ? ((Integer) param.args[1]).intValue()
                                : maxHz;
                            if (ctx != null) {
                                int stored = getSecureIntUser0(ctx.getContentResolver(), KEY_CHOICE_RATE, choice);
                                if (isValidHighChoice(ctx, stored)) {
                                    choice = stored;
                                }
                            }
                            if (!isValidHighChoice(ctx, choice)) {
                                choice = maxHz;
                            }
                            try {
                                XposedHelpers.callMethod(param.thisObject, "setupRefreshRateSettingEntries", maxHz);
                            } catch (Throwable ignored) {
                            }
                            XposedHelpers.callMethod(pref, "setAssignment", choice + hzUnitSuffix());
                            XposedHelpers.callMethod(pref, "setValue", String.valueOf(choice));
                            param.setResult(null);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "refreshRateSettingSummary error: " + t);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Hook refreshRateSettingSummary skipped/not present: " + t);
            }
        }

        XposedBridge.log(TAG + "com.android.settings hooks installed");
    }
}
