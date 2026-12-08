package com.op16.hzunlock;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Schema-aware, systemless LTPO 165 -> 1 Hz ADFR XML patcher (primarily for OnePlus 15 OxygenOS/ColorOS).
 *
 * Patches <reserve_minfps_level1> inside /my_product/vendor/etc/multimedia_display_adfr2minfps_config.xml
 * via /data/adb/post-fs-data.d/op16_ltpo165.sh (bind-mounted before Display HAL composer starts at boot).
 *
 * Safety guarantees:
 * - Detects if stock XML ALREADY enables 1 Hz at 165 Hz (e.g. OnePlus 16 ColorOS 17: "1 1 33 1 165 1")
 *   and skips mounting completely.
 * - Preserves the exact token count (6 / 8 / 10) by mapping <minfps120_level> onto the hardware 165 Hz
 *   ADFR divisor ladder [165, 55, 33, 15, 11, 5, 1] (yielding "1 1 33 1 165 1 165 11 165 11" on OP15).
 * - Unmounts cleanly before mounting to prevent stacked mounts across soft-reboots.
 * - 100% reversible via disablePatch().
 */
public final class Ltpo165Patcher {
    public static final String TARGET_XML = "/my_product/vendor/etc/multimedia_display_adfr2minfps_config.xml";
    private static final String PERSIST_DIR = "/data/adb/op16_ltpo165";
    private static final String PATCHED_XML = PERSIST_DIR + "/adfr2minfps_patched.xml";
    private static final String STOCK_BACKUP = PERSIST_DIR + "/stock_backup.xml";
    private static final String POST_FS_SCRIPT = "/data/adb/post-fs-data.d/op16_ltpo165.sh";

    private static final Pattern PAT_RESERVE_MODE =
        Pattern.compile("<reserve_mode>\\s*([^<]+?)\\s*</reserve_mode>");
    private static final Pattern PAT_RESERVE_L1 =
        Pattern.compile("<reserve_minfps_level1>\\s*([^<]+?)\\s*</reserve_minfps_level1>");
    private static final Pattern PAT_MINFPS_120 =
        Pattern.compile("<minfps120_level>\\s*([^<]+?)\\s*</minfps120_level>");

    public enum State {
        STOCK_ALREADY_1HZ,
        ACTIVE_MOUNTED,
        INSTALLED_NEED_REBOOT,
        STOCK_CAPPED,
        UNSUPPORTED,
        NO_ROOT,
        ERROR
    }

    public static final class Status {
        public final State state;
        public final String currentValue;
        public final String targetValue;
        public final String detail;

        public Status(State state, String currentValue, String targetValue, String detail) {
            this.state = state;
            this.currentValue = currentValue != null ? currentValue : "";
            this.targetValue = targetValue != null ? targetValue : "";
            this.detail = detail != null ? detail : "";
        }

        public boolean isEnabledOrPending() {
            return state == State.ACTIVE_MOUNTED || state == State.INSTALLED_NEED_REBOOT;
        }
    }

    private Ltpo165Patcher() {
    }

    private static String shQuote(String s) {
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    private static String extractTag(Pattern p, String xml) {
        if (xml == null) {
            return "";
        }
        Matcher m = p.matcher(xml);
        if (m.find()) {
            return m.group(1).trim().replaceAll("\\s+", " ");
        }
        return "";
    }

    private static int[] parseIntTokens(String val) {
        if (val == null || val.trim().isEmpty()) {
            return new int[0];
        }
        String[] parts = val.trim().split("\\s+");
        int[] nums = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                nums[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                return new int[0];
            }
        }
        return nums;
    }

    private static boolean alreadyAllows1Hz(int[] tokens) {
        return tokens.length >= 2 && tokens[0] <= 1 && tokens[1] <= 1;
    }

    private static int map120TokenTo165(int v, int idx) {
        // Bright-screen (>70nit / >20nit) idle dark/bright slots drop to 1 Hz
        if (idx <= 1 && v <= 10) {
            return 1;
        }
        if (v <= 1) {
            return 1;
        }
        if (v <= 15) {
            return 11; // 165 / 15 = 11 Hz (matches 120 Hz's 10 Hz tier)
        }
        if (v <= 24) {
            return 15; // 165 / 11 = 15 Hz (matches 120 Hz's 20 Hz tier)
        }
        if (v <= 45) {
            return 33; // 165 / 5  = 33 Hz (matches 120 Hz's 30 Hz tier)
        }
        if (v <= 80) {
            return 55; // 165 / 3  = 55 Hz (matches 120 Hz's 60 Hz tier)
        }
        return 165;
    }

    /**
     * Derives the exact 165 Hz LTPO table matching the device's XML token count (6 / 8 / 10).
     * On OnePlus 15 (10 tokens): "1 1 33 1 165 1 165 11 165 11".
     * On OnePlus 16 (6 tokens):  "1 1 33 1 165 1".
     */
    public static String computeTarget165Table(String stockL1, String minfps120) {
        int[] l1 = parseIntTokens(stockL1);
        if (l1.length < 4) {
            return null;
        }
        int[] m120 = parseIntTokens(minfps120);
        if (m120.length == l1.length) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < m120.length; i++) {
                if (i > 0) {
                    sb.append(' ');
                }
                sb.append(map120TokenTo165(m120[i], i));
            }
            return sb.toString();
        }
        if (l1.length == 10) {
            return "1 1 33 1 165 1 165 11 165 11";
        }
        if (l1.length == 8) {
            return "1 1 33 1 165 1 165 11";
        }
        if (l1.length == 6) {
            return "1 1 33 1 165 1";
        }
        return null;
    }

    public static Status queryStatus() {
        String probe = GitHubUpdater.runSu(
            "if [ ! -f " + TARGET_XML + " ]; then echo NO_XML; exit 0; fi; "
                + "mounted=0; grep -q ' " + TARGET_XML + " ' /proc/mounts 2>/dev/null && mounted=1; "
                + "script=0; [ -x " + POST_FS_SCRIPT + " ] && [ -f " + PATCHED_XML + " ] && script=1; "
                + "echo \"META:$mounted:$script\"; "
                + "echo '---LIVE---'; "
                + "grep -E '<(reserve_mode|reserve_minfps_level1|minfps120_level)>' " + TARGET_XML + " 2>/dev/null; "
                + "if [ -f " + STOCK_BACKUP + " ]; then echo '---STOCK---'; "
                + "grep -E '<(reserve_mode|reserve_minfps_level1|minfps120_level)>' " + STOCK_BACKUP + " 2>/dev/null; fi"
        );
        if (!probe.startsWith("OK:")) {
            String low = probe.toLowerCase(Locale.US);
            if (low.contains("permission") || low.contains("denied") || low.contains("inaccessible")
                || low.contains("cannot run") || probe.startsWith("ERR(127)") || probe.startsWith("ERR:")) {
                return new Status(State.NO_ROOT, "", "", probe);
            }
            return new Status(State.ERROR, "", "", probe);
        }
        String body = probe.substring(3).trim();
        if (body.startsWith("NO_XML")) {
            return new Status(State.UNSUPPORTED, "", "", "XML не найден на устройстве");
        }

        boolean mounted = false;
        boolean script = false;
        int metaIdx = body.indexOf("META:");
        if (metaIdx >= 0) {
            int nl = body.indexOf('\n', metaIdx);
            String metaLine = (nl > metaIdx) ? body.substring(metaIdx + 5, nl).trim() : body.substring(metaIdx + 5).trim();
            String[] p = metaLine.split(":");
            if (p.length >= 2) {
                mounted = "1".equals(p[0]);
                script = "1".equals(p[1]);
            }
        }

        String liveSection = body;
        String stockSection = "";
        int stockIdx = body.indexOf("---STOCK---");
        if (stockIdx >= 0) {
            liveSection = body.substring(0, stockIdx);
            stockSection = body.substring(stockIdx);
        }

        String mode = extractTag(PAT_RESERVE_MODE, liveSection);
        String liveL1 = extractTag(PAT_RESERVE_L1, liveSection);
        String live120 = extractTag(PAT_MINFPS_120, liveSection);
        String stockL1 = stockSection.isEmpty() ? liveL1 : extractTag(PAT_RESERVE_L1, stockSection);
        String stock120 = stockSection.isEmpty() ? live120 : extractTag(PAT_MINFPS_120, stockSection);

        if (liveL1.isEmpty() || (!mode.isEmpty() && !"165".equals(mode))) {
            return new Status(State.UNSUPPORTED, liveL1, "", "reserve_mode=" + mode);
        }

        String target = computeTarget165Table(stockL1.isEmpty() ? liveL1 : stockL1,
            stock120.isEmpty() ? live120 : stock120);
        if (target == null) {
            return new Status(State.UNSUPPORTED, liveL1, "", "Нестандартный формат reserve_minfps_level1");
        }

        if (mounted && script) {
            return new Status(State.ACTIVE_MOUNTED, liveL1, target, "mounted");
        }
        if (script) {
            return new Status(State.INSTALLED_NEED_REBOOT, liveL1, target, "pending_reboot");
        }
        int[] liveToks = parseIntTokens(liveL1);
        if (alreadyAllows1Hz(liveToks)) {
            return new Status(State.STOCK_ALREADY_1HZ, liveL1, target, "stock_1hz");
        }
        return new Status(State.STOCK_CAPPED, liveL1, target, "stock_capped");
    }

    /**
     * Installs /data/adb/op16_ltpo165/adfr2minfps_patched.xml and /data/adb/post-fs-data.d/op16_ltpo165.sh
     * so Display HAL loads the patched 165 -> 1 Hz LTPO table on boot.
     */
    public static Status enablePatch(Context ctx) {
        Status cur = queryStatus();
        if (cur.state == State.STOCK_ALREADY_1HZ || cur.state == State.UNSUPPORTED || cur.state == State.NO_ROOT) {
            return cur;
        }
        if (cur.targetValue.isEmpty()) {
            return new Status(State.UNSUPPORTED, cur.currentValue, "", "target empty");
        }

        // Read full stock XML (prefer existing backup if currently mounted)
        String fullRes = GitHubUpdater.runSu(
            "if [ -f " + STOCK_BACKUP + " ]; then cat " + STOCK_BACKUP + "; else cat " + TARGET_XML + "; fi"
        );
        if (!fullRes.startsWith("OK:")) {
            return new Status(State.ERROR, cur.currentValue, cur.targetValue, fullRes);
        }
        String stockXml = fullRes.substring(3);
        Matcher m = PAT_RESERVE_L1.matcher(stockXml);
        if (!m.find()) {
            return new Status(State.UNSUPPORTED, cur.currentValue, cur.targetValue, "missing tag");
        }
        String patchedXml = m.replaceFirst("<reserve_minfps_level1>" + cur.targetValue + "</reserve_minfps_level1>");
        if (!patchedXml.contains("<reserve_minfps_level1>" + cur.targetValue + "</reserve_minfps_level1>")
            || !patchedXml.contains("</root>")) {
            return new Status(State.ERROR, cur.currentValue, cur.targetValue, "replace verify failed");
        }

        String bootScript =
            "#!/system/bin/sh\n"
                + "# OP16HzUnlock — systemless LTPO 165 -> 1 Hz ADFR XML bind-mount\n"
                + "TARGET=\"" + TARGET_XML + "\"\n"
                + "PATCHED=\"" + PATCHED_XML + "\"\n"
                + "[ -f \"$TARGET\" ] && [ -f \"$PATCHED\" ] || exit 0\n"
                + "grep -q '<reserve_minfps_level1>' \"$PATCHED\" 2>/dev/null || exit 0\n"
                + "grep -q '</root>' \"$PATCHED\" 2>/dev/null || exit 0\n"
                + "i=0\n"
                + "while grep -q \" $TARGET \" /proc/mounts 2>/dev/null && [ \"$i\" -lt 5 ]; do\n"
                + "  umount \"$TARGET\" 2>/dev/null || umount -l \"$TARGET\" 2>/dev/null\n"
                + "  i=$((i + 1))\n"
                + "done\n"
                + "chmod 644 \"$PATCHED\"\n"
                + "chown 0:0 \"$PATCHED\"\n"
                + "chcon u:object_r:vendor_configs_file:s0 \"$PATCHED\" 2>/dev/null || chcon u:object_r:system_file:s0 \"$PATCHED\" 2>/dev/null || true\n"
                + "mount --bind \"$PATCHED\" \"$TARGET\" 2>/dev/null || true\n";

        File tmpStock = new File(ctx.getCacheDir(), "op16_adfr_stock.xml");
        File tmpPatched = new File(ctx.getCacheDir(), "op16_adfr_patched.xml");
        File tmpScript = new File(ctx.getCacheDir(), "op16_ltpo165.sh");
        try {
            writeUtf8(tmpStock, stockXml);
            writeUtf8(tmpPatched, patchedXml);
            writeUtf8(tmpScript, bootScript);

            String cmd = "mkdir -p " + PERSIST_DIR + " /data/adb/post-fs-data.d"
                + " && ([ -f " + STOCK_BACKUP + " ] || cp -f " + shQuote(tmpStock.getAbsolutePath()) + " " + STOCK_BACKUP + ")"
                + " && cp -f " + shQuote(tmpPatched.getAbsolutePath()) + " " + PATCHED_XML
                + " && chmod 644 " + PATCHED_XML + " " + STOCK_BACKUP
                + " && chown 0:0 " + PATCHED_XML + " " + STOCK_BACKUP
                + " && (chcon u:object_r:vendor_configs_file:s0 " + PATCHED_XML + " 2>/dev/null || true)"
                + " && cp -f " + shQuote(tmpScript.getAbsolutePath()) + " " + POST_FS_SCRIPT
                + " && chmod 755 " + POST_FS_SCRIPT;
            String out = GitHubUpdater.runSu(cmd);
            if (!out.startsWith("OK:")) {
                return new Status(State.ERROR, cur.currentValue, cur.targetValue, out);
            }
            return queryStatus();
        } catch (Throwable t) {
            return new Status(State.ERROR, cur.currentValue, cur.targetValue, t.getMessage());
        } finally {
            tmpStock.delete();
            tmpPatched.delete();
            tmpScript.delete();
        }
    }

    public static Status disablePatch() {
        String cmd = "i=0; while grep -q ' " + TARGET_XML + " ' /proc/mounts 2>/dev/null && [ \"$i\" -lt 5 ]; do "
            + "umount " + TARGET_XML + " 2>/dev/null || umount -l " + TARGET_XML + " 2>/dev/null; i=$((i + 1)); done; "
            + "rm -f " + POST_FS_SCRIPT + "; rm -rf " + PERSIST_DIR + "; echo DONE";
        String out = GitHubUpdater.runSu(cmd);
        if (!out.startsWith("OK:")) {
            return new Status(State.ERROR, "", "", out);
        }
        return queryStatus();
    }

    private static void writeUtf8(File f, String content) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(f, false)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        }
    }
}
