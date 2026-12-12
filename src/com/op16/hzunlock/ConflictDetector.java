package com.op16.hzunlock;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Detects conflicting refresh-rate / ADFR / Hz-unlock modules across both:
 * 1) LSPosed / Vector Xposed modules (via PackageManager metadata + live LSPosed/Vector logs)
 * 2) Active KernelSU / Magisk / APatch Root modules (via /data/adb/modules/*)
 *
 * Provides safe, reversible 1-tap disabling (touch disable for Root modules, pm disable-user for
 * standalone conflicting Xposed APKs) while only showing a soft advisory for multi-tool suites like LuckyTool.
 */
public final class ConflictDetector {
    public enum Kind {
        XPOSED_DIRECT,
        XPOSED_SUITE,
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

    private ConflictDetector() {
    }

    private static boolean isXposedModule(ApplicationInfo ai) {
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

    private static String readXposedDescription(PackageManager pm, ApplicationInfo ai) {
        if (ai == null || ai.metaData == null) {
            return "";
        }
        try {
            Object raw = ai.metaData.get("xposeddescription");
            if (raw instanceof String) {
                return (String) raw;
            }
            if (raw instanceof Integer) {
                int resId = ((Integer) raw).intValue();
                if (resId != 0) {
                    CharSequence cs = pm.getText(ai.packageName, resId, ai);
                    if (cs != null) {
                        return cs.toString();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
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
            "grep -hoE '\\[[A-Za-z0-9_.]+,XposedBridge' /data/adb/lspd/log/modules_*.log /data/adb/vector/log/modules_*.log 2>/dev/null "
                + "| sed 's/^\\[//;s/,XposedBridge$//' | sort -u"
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
        if (ctx == null) {
            return found;
        }
        String selfPkg = ctx.getPackageName();
        Set<String> activeLogPkgs = readActiveXposedLogPackages();

        // 1. Scan installed enabled Xposed modules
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
                if (!isXposedModule(ai)) {
                    continue;
                }
                String label = "";
                try {
                    CharSequence cs = pm.getApplicationLabel(ai);
                    label = (cs != null) ? cs.toString() : pkg;
                } catch (Throwable ignored) {
                    label = pkg;
                }
                String desc = readXposedDescription(pm, ai);
                String pkgLow = pkg.toLowerCase(Locale.US);
                String textLow = (label + " " + desc).toLowerCase(Locale.US);
                boolean inLog = activeLogPkgs.contains(pkg);

                if (containsAny(pkgLow, SUITE_PKG_HINTS)) {
                    found.add(new Item(
                        Kind.XPOSED_SUITE,
                        pkg,
                        label,
                        "Комбайн твиков (" + pkg + ")" + (inLog ? " · активен в LSPosed/Vector" : "")
                            + " — проверьте, что в нём отключены опции частоты экрана (Refresh Rate / Hz).",
                        inLog
                    ));
                    continue;
                }

                boolean pkgHit = containsAny(pkgLow, DIRECT_PKG_HINTS);
                boolean textHit = !containsAny(textLow, FALSE_POSITIVE_HINTS) && containsAny(textLow, DIRECT_TEXT_HINTS);
                if (pkgHit || textHit) {
                    String why = inLog
                        ? ("АКТИВЕН в LSPosed/Vector (" + pkg + ") — хукает те же классы герцовки и вызывает конфликты/пропуски кадров.")
                        : ("Установлен Xposed-модуль герцовки (" + pkg + ") — при одновременной работе конфликтует с OP15/16 Hz Unlock.");
                    found.add(new Item(Kind.XPOSED_DIRECT, pkg, label, why, inLog));
                }
            }
        } catch (Throwable ignored) {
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
