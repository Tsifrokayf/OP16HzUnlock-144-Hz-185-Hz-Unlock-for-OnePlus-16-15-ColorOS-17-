package com.op16.hzunlock;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Detects conflicting refresh-rate / ADFR / Hz-unlock modules across:
 * 1) Legacy Xposed & Modern Xposed API (libxposed META-INF/xposed/module.prop) modules
 * 2) Multi-tool suites (e.g. ONextBox com.mi.onextbox with live Settings.Global / prop inspection)
 * 3) Active KernelSU / Magisk / APatch Root modules (via /data/adb/modules/*)
 *
 * Provides safe, reversible 1-tap disabling:
 * - Root modules: touch disable
 * - Standalone conflicting Xposed APKs: pm disable-user
 * - ONextBox active refresh-rate flags: turns off ONLY refresh-rate flags without disabling ONextBox itself
 */
public final class ConflictDetector {
    public enum Kind {
        XPOSED_DIRECT,
        XPOSED_SUITE,
        XPOSED_SUITE_ACTIVE,
        ROOT_MODULE
    }

    public static final class Item {
        public final Kind kind;
        public final String id;
        public final String title;
        public final String reason;
        public final boolean activeConfirmed;

        public Item(Kind kind, String id, String title, String reason, boolean activeConfirmed) {
            this.kind = kind;
            this.id = id != null ? id : "";
            this.title = title != null ? title : this.id;
            this.reason = reason != null ? reason : "";
            this.activeConfirmed = activeConfirmed;
        }
    }

    private static final Pattern SAFE_PKG_RE = Pattern.compile("^[A-Za-z0-9_.]+$");
    private static final Pattern SAFE_MOD_ID_RE = Pattern.compile("^[A-Za-z0-9_.-]+$");

    private static final String[] SUITE_PKG_HINTS = new String[]{
        "luckytool",
        "oxygencustomizer",
        "oplustweak",
        "coloroshelper",
        "onextbox",
        "oneplusbox",
        "oxbox",
        "colorostool",
        "oplushelper",
        "hyperceiler"
    };

    private static final String[] DIRECT_PKG_HINTS = new String[]{
        "165hz", "144hz", "120hz", "185hz", "200hz", "90hz",
        "oplus165", "op15hz", "op16hz", "hzunlock", "hzfixer", "maxhz",
        "smarthz", "autohz", "forcehz", "highhz", "dynamichz", "rateunlock",
        "refreshrate", "refresh_rate", "screenrate", "displayrate",
        "adfr", "ltpo", "dfps"
    };

    private static final String[] DIRECT_TEXT_HINTS = new String[]{
        "refresh rate", "screen_refresh_rate", "oplusrefreshrate",
        "165hz", "165 hz", "165 гц", "144hz", "144 hz", "144 гц",
        "185hz", "185 hz", "185 гц", "adfr", "ltpo",
        "частот", "герцовк", "разгон экран"
    };

    private static final String[] FALSE_POSITIVE_HINTS = new String[]{
        "cpu", "gpu", "audio", "sound", "dolby", "viper", "equalizer",
        "mhz", "ghz", "charging", "battery", "camera", "gcam", "nfc",
        "bluetooth", "wifi", "dns", "hosts", "adblock", "font", "emoji"
    };

    private static volatile String sLastCleanSuiteNote = "";

    private ConflictDetector() {
    }

    public static String getLastCleanSuiteNote() {
        return sLastCleanSuiteNote;
    }

    private static boolean hasLegacyXposedMeta(ApplicationInfo ai) {
        if (ai == null || ai.metaData == null) {
            return false;
        }
        Bundle md = ai.metaData;
        if (!md.containsKey("xposedmodule")) {
            return false;
        }
        Object v = md.get("xposedmodule");
        if (v instanceof Boolean) {
            return ((Boolean) v).booleanValue();
        }
        if (v instanceof String) {
            return "true".equalsIgnoreCase(((String) v).trim());
        }
        if (v instanceof Integer) {
            return ((Integer) v).intValue() != 0;
        }
        return false;
    }

    /**
     * Checks Modern Xposed API (libxposed API 100+) marker inside APK: META-INF/xposed/module.prop.
     * Returns non-null description (empty string if present without description), or null if not a modern module.
     */
    private static String readModernXposedPropDesc(ApplicationInfo ai) {
        if (ai == null || ai.sourceDir == null || ai.sourceDir.isEmpty()) {
            return null;
        }
        if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) {
            return null;
        }
        ZipFile zf = null;
        try {
            zf = new ZipFile(ai.sourceDir);
            ZipEntry entry = zf.getEntry("META-INF/xposed/module.prop");
            if (entry == null) {
                return null;
            }
            StringBuilder desc = new StringBuilder();
            try (InputStream is = zf.getInputStream(entry);
                 BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String t = line.trim();
                    if (t.startsWith("description=")) {
                        desc.append(t.substring("description=".length()).trim());
                        break;
                    }
                }
            } catch (Throwable ignored) {
            }
            return desc.toString();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (zf != null) {
                try {
                    zf.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readXposedDescription(PackageManager pm, ApplicationInfo ai, String modernDesc) {
        if (ai != null && ai.metaData != null) {
            try {
                Object raw = ai.metaData.get("xposeddescription");
                if (raw instanceof String && !((String) raw).isEmpty()) {
                    return (String) raw;
                }
                if (raw instanceof Integer) {
                    int resId = ((Integer) raw).intValue();
                    if (resId != 0) {
                        CharSequence cs = pm.getText(ai.packageName, resId, ai);
                        if (cs != null && cs.length() > 0) {
                            return cs.toString();
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return (modernDesc != null) ? modernDesc : "";
    }

    private static String getSystemProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object v = get.invoke(null, key, "");
            return (v instanceof String) ? ((String) v).trim() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isOostFlagEnabled(ContentResolver cr, String globalKey, String propKey) {
        try {
            if (cr != null && Settings.Global.getInt(cr, globalKey, 0) == 1) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        String p1 = getSystemProp("persist.sys." + propKey);
        if ("1".equals(p1) || "true".equalsIgnoreCase(p1)) {
            return true;
        }
        String p2 = getSystemProp(propKey);
        return "1".equals(p2) || "true".equalsIgnoreCase(p2);
    }

    private static List<String> readActiveONextBoxRefreshFlags(Context ctx) {
        List<String> active = new ArrayList<>();
        ContentResolver cr = (ctx != null) ? ctx.getContentResolver() : null;
        if (isOostFlagEnabled(cr, "oost_settings_unlock_refresh_rate", "oost.settings_unlock_refresh_rate")) {
            active.add("Разблокировка 165 Гц");
        }
        if (isOostFlagEnabled(cr, "oost_extreme_refresh_165", "oost.extreme_refresh_165")) {
            active.add("Глобальные 165 Гц (C16)");
        }
        if (isOostFlagEnabled(cr, "oost_settings_disable_adaptive_refresh_rate", "oost.settings_disable_adaptive_refresh_rate")) {
            active.add("Фикс. частота (откл. адаптивн.)");
        }
        if (isOostFlagEnabled(cr, "oost_settings_force_global_extreme_refresh_rate", "oost.settings_force_global_extreme_refresh_rate")) {
            active.add("Принуд. макс. частота");
        }
        return active;
    }

    private static boolean containsAny(String haystack, String[] needles) {
        if (haystack == null || haystack.isEmpty()) {
            return false;
        }
        for (String n : needles) {
            if (haystack.contains(n)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> readActiveXposedLogPackages() {
        Set<String> active = new HashSet<>();
        String res = GitHubUpdater.runSu(
            "(grep -hoE '\\[[A-Za-z0-9_.]+,XposedBridge' /data/adb/lspd/log/modules_*.log /data/adb/vector/log/modules_*.log 2>/dev/null "
                + "| sed 's/^\\[//;s/,XposedBridge$//'; "
                + "grep -hoE 'Loading (legacy |modern )?module [A-Za-z0-9_.]+' /data/adb/lspd/log/verbose_*.log /data/adb/vector/log/verbose_*.log 2>/dev/null "
                + "| awk '{print $NF}') | sort -u"
        );
        if (res.startsWith("OK:")) {
            for (String line : res.substring(3).split("\\r?\\n")) {
                String pkg = line.trim();
                if (!pkg.isEmpty() && !"com.op16.hzunlock".equals(pkg)) {
                    active.add(pkg);
                }
            }
        }
        return active;
    }

    public static List<Item> scan(Context ctx) {
        List<Item> found = new ArrayList<>();
        sLastCleanSuiteNote = "";
        if (ctx == null) {
            return found;
        }
        String selfPkg = ctx.getPackageName();
        Set<String> activeLogPkgs = readActiveXposedLogPackages();
        List<String> cleanSuiteNotes = new ArrayList<>();

        // 1. Scan installed enabled Legacy + Modern Xposed modules
        try {
            PackageManager pm = ctx.getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(PackageManager.GET_META_DATA);
            for (ApplicationInfo ai : apps) {
                if (ai == null || !ai.enabled || ai.packageName == null) {
                    continue;
                }
                String pkg = ai.packageName;
                if (pkg.equals(selfPkg) || pkg.startsWith("com.android.") || "android".equals(pkg)) {
                    continue;
                }
                String pkgLow = pkg.toLowerCase(Locale.US);
                boolean legacyXposed = hasLegacyXposedMeta(ai);
                String modernDesc = legacyXposed ? null : readModernXposedPropDesc(ai);
                boolean modernXposed = (modernDesc != null);
                boolean isKnownSuite = containsAny(pkgLow, SUITE_PKG_HINTS);
                if (!legacyXposed && !modernXposed && !isKnownSuite) {
                    continue;
                }

                String label = "";
                try {
                    CharSequence cs = pm.getApplicationLabel(ai);
                    label = (cs != null) ? cs.toString() : pkg;
                } catch (Throwable ignored) {
                    label = pkg;
                }
                String desc = readXposedDescription(pm, ai, modernDesc);
                String textLow = (label + " " + desc).toLowerCase(Locale.US);
                boolean inLog = activeLogPkgs.contains(pkg);

                // Special live flag inspection for ONextBox (com.mi.onextbox)
                if (pkgLow.contains("onextbox")) {
                    List<String> activeFlags = readActiveONextBoxRefreshFlags(ctx);
                    if (!activeFlags.isEmpty()) {
                        StringBuilder fl = new StringBuilder();
                        for (int i = 0; i < activeFlags.size(); i++) {
                            if (i > 0) fl.append(", ");
                            fl.append(activeFlags.get(i));
                        }
                        found.add(new Item(
                            Kind.XPOSED_SUITE_ACTIVE,
                            pkg,
                            label,
                            "В ONextBox (" + pkg + ") ВКЛЮЧЕНЫ конфликтующие опции герцовки: " + fl
                                + ". Они хукают OplusRefreshRatePolicyImpl одновременно с нашим модулем. "
                                + "Нажмите кнопку ниже, чтобы выключить только герцовку в ONextBox (сам комбайн продолжит работать).",
                            true
                        ));
                    } else {
                        cleanSuiteNotes.add(label + ": герцовка выкл ✓");
                    }
                    continue;
                }

                if (isKnownSuite) {
                    found.add(new Item(
                        Kind.XPOSED_SUITE,
                        pkg,
                        label,
                        "Комбайн твиков (" + pkg + ")" + (inLog ? " · активен в LSPosed/Vector" : "")
                            + (modernXposed ? " · Modern Xposed" : "")
                            + " — проверьте, что в нём отключены опции частоты экрана (Refresh Rate / Hz).",
                        inLog
                    ));
                    continue;
                }

                boolean pkgHit = containsAny(pkgLow, DIRECT_PKG_HINTS);
                boolean textHit = !containsAny(textLow, FALSE_POSITIVE_HINTS) && containsAny(textLow, DIRECT_TEXT_HINTS);
                if (pkgHit || textHit) {
                    String apiTag = modernXposed ? " · Modern Xposed" : "";
                    String why = inLog
                        ? ("АКТИВЕН в LSPosed/Vector (" + pkg + apiTag + ") — хукает те же классы герцовки и вызывает конфликты/пропуски кадров.")
                        : ("Установлен Xposed-модуль герцовки (" + pkg + apiTag + ") — при одновременной работе конфликтует с OP15/16 Hz Unlock.");
                    found.add(new Item(Kind.XPOSED_DIRECT, pkg, label, why, inLog));
                }
            }
        } catch (Throwable ignored) {
        }

        if (!cleanSuiteNotes.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < cleanSuiteNotes.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(cleanSuiteNotes.get(i));
            }
            sLastCleanSuiteNote = sb.toString();
        }

        // 2. Scan active KernelSU / Magisk / APatch Root modules
        String rootOut = GitHubUpdater.runSu(
            "for d in /data/adb/modules/*; do "
                + "[ -d \"$d\" ] || continue; "
                + "[ -f \"$d/disable\" ] && continue; "
                + "[ -f \"$d/remove\" ] && continue; "
                + "id=$(basename \"$d\"); "
                + "name=$(sed -n 's/^name=//p' \"$d/module.prop\" 2>/dev/null | head -n1 | tr '|' ' '); "
                + "desc=$(sed -n 's/^description=//p' \"$d/module.prop\" 2>/dev/null | head -n1 | tr '|' ' '); "
                + "adfr=0; "
                + "if [ -f \"$d/my_product/etc/multimedia_display_adfr2minfps_config.xml\" ] "
                + "|| [ -f \"$d/system/my_product/etc/multimedia_display_adfr2minfps_config.xml\" ]; then adfr=1; fi; "
                + "echo \"$id|$name|$desc|$adfr\"; "
                + "done"
        );
        if (rootOut.startsWith("OK:")) {
            for (String line : rootOut.substring(3).split("\\r?\\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || !trimmed.contains("|")) {
                    continue;
                }
                String[] parts = trimmed.split("\\|", -1);
                if (parts.length < 4) {
                    continue;
                }
                String modId = parts[0].trim();
                String modName = parts[1].trim();
                String modDesc = parts[2].trim();
                boolean touchesAdfr = "1".equals(parts[3].trim());
                if (modId.isEmpty() || modId.startsWith("op16_") || "coloros_globalizer_patch".equals(modId)) {
                    continue;
                }
                String idLow = modId.toLowerCase(Locale.US);
                String textLow = (modName + " " + modDesc).toLowerCase(Locale.US);
                boolean idHit = containsAny(idLow, DIRECT_PKG_HINTS);
                boolean txtHit = !containsAny(textLow, FALSE_POSITIVE_HINTS) && containsAny(textLow, DIRECT_TEXT_HINTS);
                if (touchesAdfr || idHit || txtHit) {
                    String title = modName.isEmpty() ? modId : modName;
                    String why = touchesAdfr
                        ? ("Активный KSU/Magisk-модуль (" + modId + ") — подменяет ADFR XML (конфликт с LTPO 165 Гц и политикой герцовки).")
                        : ("Активный KSU/Magisk-модуль герцовки (" + modId + ") — может перезаписывать системные настройки частоты экрана.");
                    found.add(new Item(Kind.ROOT_MODULE, modId, title, why, true));
                }
            }
        }
        return found;
    }

    public static boolean disableItem(Item item) {
        if (item == null || item.id == null || item.id.isEmpty()) {
            return false;
        }
        if (item.kind == Kind.XPOSED_SUITE_ACTIVE) {
            if (!SAFE_PKG_RE.matcher(item.id).matches() || !item.id.toLowerCase(Locale.US).contains("onextbox")) {
                return false;
            }
            String pkg = item.id;
            String cmd =
                "settings put global oost_settings_unlock_refresh_rate 0; "
                + "settings put global oost_extreme_refresh_165 0; "
                + "settings put global oost_settings_disable_adaptive_refresh_rate 0; "
                + "settings put global oost_settings_force_global_extreme_refresh_rate 0; "
                + "setprop persist.sys.oost.settings_unlock_refresh_rate 0 2>/dev/null; "
                + "setprop oost.settings_unlock_refresh_rate 0 2>/dev/null; "
                + "setprop persist.sys.oost.extreme_refresh_165 0 2>/dev/null; "
                + "setprop oost.extreme_refresh_165 0 2>/dev/null; "
                + "setprop persist.sys.oost.settings_disable_adaptive_refresh_rate 0 2>/dev/null; "
                + "setprop oost.settings_disable_adaptive_refresh_rate 0 2>/dev/null; "
                + "setprop persist.sys.oost.settings_force_global_extreme_refresh_rate 0 2>/dev/null; "
                + "setprop oost.settings_force_global_extreme_refresh_rate 0 2>/dev/null; "
                + "rm -f /data/local/oost_extreme_refresh_165.flag /data/local/tmp/oost_extreme_refresh_165.flag 2>/dev/null; "
                + "for f in /data/user/0/" + pkg + "/shared_prefs/lsp_features.xml /data/user_de/0/" + pkg + "/shared_prefs/lsp_features.xml; do "
                + "  if [ -f \"$f\" ]; then "
                + "    sed -i -E 's/(name=\"(extreme_refresh_165_enabled|settings_unlock_refresh_rate|settings_disable_adaptive_refresh_rate|settings_force_global_extreme_refresh_rate)\" value=\")true\"/\\1false\"/g' \"$f\" 2>/dev/null; "
                + "  fi; "
                + "done; "
                + "am force-stop " + pkg + " 2>/dev/null; echo DONE";
            String out = GitHubUpdater.runSu(cmd);
            return out.startsWith("OK:") && out.contains("DONE");
        }
        if (item.kind == Kind.ROOT_MODULE) {
            if (!SAFE_MOD_ID_RE.matcher(item.id).matches() || item.id.contains("..")) {
                return false;
            }
            String out = GitHubUpdater.runSu("touch '/data/adb/modules/" + item.id + "/disable'");
            return out.startsWith("OK:");
        }
        if (item.kind == Kind.XPOSED_DIRECT) {
            if (!SAFE_PKG_RE.matcher(item.id).matches()
                || "com.op16.hzunlock".equals(item.id)
                || "android".equals(item.id)
                || item.id.startsWith("com.android.")) {
                return false;
            }
            String out = GitHubUpdater.runSu("pm disable-user --user 0 " + item.id + " 2>&1");
            return out.startsWith("OK:");
        }
        return false;
    }
}
