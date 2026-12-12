package com.op16.hzunlock;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/**
 * Collects rich, read-only hardware diagnostics for OnePlus 15 / OnePlus 16 display panels:
 * - Active DT panel node name (e.g. AA601_P_7_A0020 / AD296_P_3_A0020 / AA688_P_3_A0041)
 * - Vendor, manufacturer, panel type, DDIC IC, panel revision, PCB version, serial number, touch controller
 * - Max DSI clock rate (MHz), MDP transfer-time-us, ADFR config, live min_fps, PWM mode
 * - Safe read-only Page 0x22 DDIC register verification (never writes timing registers; always restores Page 0x00)
 */
public final class PanelInfoHelper {
    public static final String PREF_PANEL_NAME = "panel_dt_name";
    public static final String PREF_PANEL_OP15_FAMILY = "panel_is_op15_family";
    public static final String PREF_EXP_OC_ENABLED = "exp_ddic_oc_enabled";
    public static final String PREF_EXP_OC_TARGET_HZ = "exp_ddic_oc_target_hz";

    private static final String D9_STOCK_PREFIX = "00 fc 11 10";
    private static final String D9_OC_PREFIX = "00 e1 11 10";
    private static final String D9_MID_PREFIX = "00 f0 11 10";
    private static final String D8_STOCK_PREFIX = "00 ee 00 10";
    private static final String D8_OC_PREFIX = "00 dd 00 10";

    public static final class Info {
        public boolean hasRoot = false;
        public String panelId = "";
        public String panelRevision = "";
        public String dtNodeName = "";
        public String shortPanelName = "";
        public String vendorCode = "";
        public String ddicIc = "";
        public String dtVendor = "";
        public String dtManufacture = "";
        public String dtPanelType = "";
        public String panelSn = "";
        public String pcbVersion = "";
        public String touchPanel = "";
        public String adfrConfig = "";
        public String minFps = "";
        public String pwmOnePulse = "";
        public long maxClockHz = 0L;
        public int maxTransferUs = 0;
        public String reg0A = "";
        public String reg60 = "";
        public String reg7D = "";
        public String regD8 = "";
        public String regD9 = "";
        public boolean isAA688 = false;
        public boolean isOfficialAA601 = false;
        public boolean isOfficialOcPanel = false;
        public boolean isOp15Family = false;
        public boolean ddicUsesFf5aA5 = false;
        public boolean expSignatureMatches = false;
        public int expCandidateOcHz = 0;
        public String ocCompatibilityNote = "";
    }

    private PanelInfoHelper() {
    }

    private static String normalizeHex(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.US).replaceAll("\\s+", " ");
    }

    private static long parseHexBe(String raw) {
        if (raw == null) {
            return 0L;
        }
        String hex = raw.replaceAll("[^0-9a-fA-F]", "");
        if (hex.isEmpty() || hex.length() > 16) {
            return 0L;
        }
        try {
            return Long.parseLong(hex, 16);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static boolean isCompatibleOp15D9Signature(String regD9Raw) {
        String d9 = normalizeHex(regD9Raw);
        String[] parts = d9.split(" ");
        if (parts.length < 7) {
            return false;
        }
        return d9.startsWith(D9_STOCK_PREFIX)
            || d9.startsWith(D9_OC_PREFIX)
            || d9.startsWith(D9_MID_PREFIX);
    }

    public static boolean isCompatibleOp16D8Signature(String regD8Raw) {
        String d8 = normalizeHex(regD8Raw);
        String[] parts = d8.split(" ");
        if (parts.length < 7) {
            return false;
        }
        return d8.startsWith(D8_STOCK_PREFIX)
            || d8.startsWith(D8_OC_PREFIX);
    }

    private static String parseCmdlineParam(String cmdline, String keyPrefix) {
        if (cmdline == null || cmdline.isEmpty()) {
            return "";
        }
        int idx = cmdline.indexOf(keyPrefix);
        if (idx < 0) {
            return "";
        }
        int start = idx + keyPrefix.length();
        int end = start;
        while (end < cmdline.length()) {
            char c = cmdline.charAt(end);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                break;
            }
            end++;
        }
        return cmdline.substring(start, end).trim();
    }

    private static void parsePanelNodeMeta(Info info) {
        String node = info.dtNodeName;
        if (node == null || node.isEmpty()) {
            return;
        }
        String s = node;
        int idx = s.indexOf("mdss_dsi_panel_");
        if (idx >= 0) {
            s = s.substring(idx + "mdss_dsi_panel_".length());
        }
        if (s.endsWith("_dsc_cmd")) {
            s = s.substring(0, s.length() - "_dsc_cmd".length());
        } else if (s.endsWith("_cmd")) {
            s = s.substring(0, s.length() - "_cmd".length());
        }
        info.shortPanelName = s;
        String[] parts = s.split("_");
        // Pattern: AA601_P_7_A0020 or AD296_P_3_A0020 or AA688_P_3_A0041
        for (int i = 0; i < parts.length; i++) {
            if ("P".equals(parts[i]) && i + 1 < parts.length) {
                info.vendorCode = "P_" + parts[i + 1];
            }
            if (parts[i].length() >= 4 && parts[i].charAt(0) == 'A' && Character.isDigit(parts[i].charAt(1))) {
                info.ddicIc = parts[i];
            }
        }
    }

    public static String vendorDisplayName(Info info) {
        if (info == null) {
            return "";
        }
        String tpLow = (info.touchPanel != null) ? info.touchPanel.toLowerCase(Locale.US) : "";
        if ("P_3".equals(info.vendorCode) || tpLow.endsWith(":boe")) {
            return info.vendorCode.isEmpty() ? "BOE" : ("BOE (" + info.vendorCode + ")");
        }
        if (tpLow.endsWith(":tianma")) {
            return info.vendorCode.isEmpty() ? "Tianma" : ("Tianma (" + info.vendorCode + ")");
        }
        if ("P_7".equals(info.vendorCode)) {
            return "Tianma / BOE (P_7)";
        }
        if ("P_B".equals(info.vendorCode)) {
            return "BOE (P_B)";
        }
        String v = info.dtVendor;
        if (v != null && !v.isEmpty() && !v.equals(info.ddicIc)) {
            if (!info.vendorCode.isEmpty() && !v.contains(info.vendorCode)) {
                return v + " (" + info.vendorCode + ")";
            }
            return v;
        }
        if (info.dtManufacture != null && !info.dtManufacture.isEmpty()) {
            return info.dtManufacture;
        }
        return info.vendorCode;
    }

    public static Info collect(Context ctx, int maxDrmHz) {
        Info info = new Info();
        String cmd =
            "PID=$(cat /sys/kernel/oplus_display/panel_id 2>/dev/null); "
                + "echo \"PID=$PID\"; "
                + "CMDLINE=$(cat /proc/cmdline 2>/dev/null); "
                + "DSI0=$(printf '%s\\n' \"$CMDLINE\" | tr ' ' '\\n' | grep -m1 'msm_drm.dsi_display0='); "
                + "echo \"DSI0=$DSI0\"; "
                + "TP0=$(printf '%s\\n' \"$CMDLINE\" | tr ' ' '\\n' | grep -m1 'touch_panel0='); "
                + "echo \"TP0=$TP0\"; "
                + "echo \"ADFR=$(cat /sys/kernel/oplus_display/adfr_config 2>/dev/null)\"; "
                + "echo \"MINFPS=$(cat /sys/kernel/oplus_display/min_fps 2>/dev/null)\"; "
                + "echo \"PWM1P=$(cat /sys/kernel/oplus_display/pwm_onepulse 2>/dev/null)\"; "
                + "PNAME=$(printf '%s' \"$DSI0\" | sed -n 's/^msm_drm.dsi_display0=\\([^:]*\\).*/\\1/p'); "
                + "echo \"PNAME=$PNAME\"; "
                + "PDIR=''; "
                + "if [ -n \"$PNAME\" ]; then "
                + "  for b in /proc/device-tree/soc/qcom,mdss_mdp* /sys/firmware/devicetree/base/soc/qcom,mdss_mdp*; do "
                + "    if [ -d \"$b/$PNAME\" ]; then PDIR=\"$b/$PNAME\"; break; fi; "
                + "  done; "
                + "fi; "
                + "if [ -n \"$PDIR\" ]; then "
                + "  echo \"DTVEND=$(tr -d '\\0' < \"$PDIR/oplus,mdss-dsi-vendor-name\" 2>/dev/null)\"; "
                + "  echo \"DTMFG=$(tr -d '\\0' < \"$PDIR/oplus,mdss-dsi-manufacture\" 2>/dev/null)\"; "
                + "  echo \"DTTYPE=$(tr -d '\\0' < \"$PDIR/oplus,mdss-dsi-panel-type\" 2>/dev/null)\"; "
                + "  TDIR=''; "
                + "  for t in timing@sdc_fhd_185 timing@sdc_fhd_165 timing@sdc_fhd_144 timing@sdc_fhd_120 timing@oplus_fhd_165 timing@oplus_fhd_144 timing@oplus_fhd_120; do "
                + "    if [ -d \"$PDIR/qcom,mdss-dsi-display-timings/$t\" ]; then TDIR=\"$PDIR/qcom,mdss-dsi-display-timings/$t\"; break; fi; "
                + "  done; "
                + "  if [ -z \"$TDIR\" ]; then "
                + "    for t in \"$PDIR/qcom,mdss-dsi-display-timings\"/timing*; do "
                + "      [ -d \"$t\" ] && TDIR=\"$t\" && break; "
                + "    done; "
                + "  fi; "
                + "  if [ -n \"$TDIR\" ]; then "
                + "    echo \"TCLK=$(od -An -tx1 \"$TDIR/qcom,mdss-dsi-panel-clockrate\" 2>/dev/null | tr -d ' \\n')\"; "
                + "    echo \"TXFER=$(od -An -tx1 \"$TDIR/qcom,mdss-mdp-transfer-time-us\" 2>/dev/null | tr -d ' \\n')\"; "
                + "  fi; "
                + "  FF5A=0; "
                + "  for sw in \"$PDIR/qcom,mdss-dsi-display-timings\"/timing*/qcom,mdss-dsi-timing-switch-command; do "
                + "    [ -f \"$sw\" ] || continue; "
                + "    if od -An -tx1 \"$sw\" 2>/dev/null | tr '\\n' ' ' | tr -s ' ' | grep -qi 'ff 5a a5'; then FF5A=1; break; fi; "
                + "  done; "
                + "  echo \"FF5A=$FF5A\"; "
                + "fi; "
                + "W=/sys/kernel/oplus_display/write_panel_reg; "
                + "PROBE_DDIC=0; "
                + "case \"$PID\" in 5c\\ 04\\ 00*|5C\\ 04\\ 00*|98\\ 04\\ 01*|67\\ 04\\ 00*) PROBE_DDIC=1 ;; esac; "
                + "case \"$PNAME\" in *_A00*|*_A01*|*_A02*) PROBE_DDIC=1 ;; esac; "
                + "[ \"$FF5A\" = '1' ] && PROBE_DDIC=1; "
                + "if [ \"$PROBE_DDIC\" = '1' ] && [ -w \"$W\" ]; then "
                + "  echo 'r 0a 1' > \"$W\"; P0A=$(cat \"$W\" 2>/dev/null); "
                + "  echo \"R0A=$P0A\"; "
                + "  case \"$P0A\" in *9c*) "
                + "    trap 'echo ff 5a a5 00 > \"$W\"' EXIT; "
                + "    echo 'r 60 1' > \"$W\"; echo \"R60=$(cat \"$W\" 2>/dev/null)\"; "
                + "    echo 'r 7d 1' > \"$W\"; echo \"R7D=$(cat \"$W\" 2>/dev/null)\"; "
                + "    echo 'ff 5a a5 22' > \"$W\"; "
                + "    echo 'r d8 7' > \"$W\"; echo \"RD8=$(cat \"$W\" 2>/dev/null)\"; "
                + "    echo 'r d9 7' > \"$W\"; echo \"RD9=$(cat \"$W\" 2>/dev/null)\"; "
                + "    echo 'ff 5a a5 00' > \"$W\"; "
                + "    trap - EXIT; "
                + "  ;; esac; "
                + "fi";

        String out = GitHubUpdater.runSu(cmd);
        if (!out.startsWith("OK:")) {
            return info;
        }
        info.hasRoot = true;
        String dsi0 = "";
        for (String line : out.substring(3).split("\\r?\\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String k = line.substring(0, eq).trim();
            String v = line.substring(eq + 1).trim();
            if ("PID".equals(k)) {
                info.panelId = v;
            } else if ("DSI0".equals(k)) {
                dsi0 = v;
            } else if ("TP0".equals(k)) {
                info.touchPanel = v.startsWith("touch_panel0=") ? v.substring("touch_panel0=".length()) : v;
                if (info.touchPanel.startsWith("0:")) {
                    info.touchPanel = info.touchPanel.substring(2);
                }
            } else if ("ADFR".equals(k)) {
                info.adfrConfig = v;
            } else if ("MINFPS".equals(k)) {
                info.minFps = v;
            } else if ("PWM1P".equals(k)) {
                info.pwmOnePulse = v;
            } else if ("PNAME".equals(k)) {
                info.dtNodeName = v;
            } else if ("DTVEND".equals(k)) {
                info.dtVendor = v;
            } else if ("DTMFG".equals(k)) {
                info.dtManufacture = v;
            } else if ("DTTYPE".equals(k)) {
                info.dtPanelType = v;
            } else if ("TCLK".equals(k)) {
                info.maxClockHz = parseHexBe(v);
            } else if ("TXFER".equals(k)) {
                info.maxTransferUs = (int) parseHexBe(v);
            } else if ("FF5A".equals(k)) {
                info.ddicUsesFf5aA5 = "1".equals(v);
            } else if ("R0A".equals(k)) {
                info.reg0A = normalizeHex(v);
            } else if ("R60".equals(k)) {
                info.reg60 = normalizeHex(v);
            } else if ("R7D".equals(k)) {
                info.reg7D = normalizeHex(v);
            } else if ("RD8".equals(k)) {
                info.regD8 = normalizeHex(v);
            } else if ("RD9".equals(k)) {
                info.regD9 = normalizeHex(v);
            }
        }

        if (!dsi0.isEmpty()) {
            String[] segs = dsi0.split(":");
            for (String seg : segs) {
                if (seg.startsWith("PanelSN-0x")) {
                    info.panelSn = seg.substring("PanelSN-0x".length());
                } else if (seg.startsWith("PcbVersion-")) {
                    info.pcbVersion = seg.substring("PcbVersion-".length());
                }
            }
        }
        parsePanelNodeMeta(info);

        String pidLow = normalizeHex(info.panelId);
        String[] pidBytes = pidLow.split(" ");
        if (pidBytes.length >= 3) {
            info.panelRevision = "rev " + pidBytes[2].toUpperCase(Locale.US);
        }

        info.isAA688 = pidLow.startsWith("5c 04 00");
        boolean isAd296 = pidLow.startsWith("67 04 00");
        info.isOfficialAA601 = pidLow.startsWith("98 04 01") || isAd296;
        info.isOfficialOcPanel = (info.isAA688 && maxDrmHz >= 185)
            || (info.isOfficialAA601 && maxDrmHz >= 160 && maxDrmHz < 180);
        boolean isKnownOp15Alt = (info.dtNodeName != null && info.dtNodeName.contains("_A0020_"))
            || (!info.isAA688 && maxDrmHz >= 140 && maxDrmHz < 180);
        info.isOp15Family = info.isOfficialAA601 || isKnownOp15Alt;
        if (info.isAA688 || info.isOfficialAA601) {
            info.ddicUsesFf5aA5 = true;
        }

        boolean expEnabled = false;
        if (ctx != null) {
            try {
                expEnabled = android.provider.Settings.Global.getInt(
                    ctx.getContentResolver(), RefreshRateUnlockHook.KEY_EXP_DDIC_OC, 0
                ) != 0;
            } catch (Throwable ignored) {
            }
        }

        if (info.isOfficialOcPanel) {
            if (info.isAA688) {
                info.ocCompatibilityNote = "Официальная панель OP16 AA688 (BOE) · 200 Гц DDIC OC ✓";
            } else if (isAd296) {
                info.ocCompatibilityNote = "Официальная панель OP15 AD296 (BOE) · 185 Гц DDIC OC ✓";
            } else {
                info.ocCompatibilityNote = "Официальная панель OP15 AA601 · 185 Гц DDIC OC ✓";
            }
        } else if (maxDrmHz >= 180 && maxDrmHz < 195) {
            info.expCandidateOcHz = 200;
            info.expSignatureMatches = isCompatibleOp16D8Signature(info.regD8);
            if (info.expSignatureMatches) {
                info.ocCompatibilityNote = expEnabled
                    ? "Эксперим. 200 Гц OC ВКЛ (D8 совместим ✓)"
                    : "Новая ревизия 185 Гц · D8 совместим ✓ (доступен эксперим. тумблер)";
            } else {
                info.ocCompatibilityNote = "Не в списке OC (D8=" + (info.regD8.isEmpty() ? "нет чтения" : ("[" + info.regD8 + "]")) + ")";
            }
        } else if (maxDrmHz >= 160 && maxDrmHz < 180) {
            info.expCandidateOcHz = 185;
            info.expSignatureMatches = isCompatibleOp15D9Signature(info.regD9);
            if (info.expSignatureMatches) {
                info.ocCompatibilityNote = expEnabled
                    ? "Эксперим. 185 Гц OC ВКЛ (D9 совместим ✓)"
                    : "Новая ревизия 165 Гц · D9 совместим ✓ (доступен эксперим. тумблер)";
            } else {
                info.ocCompatibilityNote = "Не в списке OC (D9=" + (info.regD9.isEmpty() ? "нет чтения" : ("[" + info.regD9 + "]")) + ")";
            }
        } else if (maxDrmHz >= 140 && maxDrmHz < 160) {
            info.ocCompatibilityNote = "144 Гц панель · анлок 144 Гц, LTPO 144→1 Гц и умный YouTube ✓ (DDIC OC пока для 165/185 Гц)";
        } else if (maxDrmHz >= 115 && maxDrmHz < 140) {
            info.ocCompatibilityNote = "120 Гц панель · плитка, Автовыбор, термо/заряд/эконом и умный YouTube ✓";
        }

        if (ctx != null) {
            try {
                SharedPreferences.Editor ed = ctx.getSharedPreferences(
                    RefreshRateTileService.PREFS_NAME, Context.MODE_PRIVATE
                ).edit();
                ed.putBoolean(RefreshRateTileService.PREF_PANEL_IS_AA688, info.isAA688);
                ed.putBoolean(RefreshRateTileService.PREF_PANEL_IS_AA601, info.isOfficialAA601);
                ed.putBoolean(PREF_PANEL_OP15_FAMILY, info.isOp15Family);
                ed.putBoolean(PREF_EXP_OC_ENABLED, expEnabled);
                ed.putInt(PREF_EXP_OC_TARGET_HZ, info.expCandidateOcHz);
                if (!info.shortPanelName.isEmpty()) {
                    ed.putString(PREF_PANEL_NAME, info.shortPanelName);
                }
                ed.apply();
            } catch (Throwable ignored) {
            }
        }
        return info;
    }

    public static String formatSummaryLines(Info info) {
        if (info == null || !info.hasRoot) {
            return "Panel ID: без Root (Root не обязателен для обновлений)";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("── Информация о панели ──\n");
        if (!info.shortPanelName.isEmpty()) {
            sb.append("Панель: ").append(info.shortPanelName);
            if (!info.ddicIc.isEmpty()) {
                sb.append(" (DDIC ").append(info.ddicIc).append(')');
            }
            sb.append('\n');
        }
        String vend = vendorDisplayName(info);
        if (!vend.isEmpty() || !info.touchPanel.isEmpty()) {
            if (!vend.isEmpty()) {
                sb.append("Поставщик: ").append(vend);
            }
            if (!info.touchPanel.isEmpty()) {
                if (!vend.isEmpty()) {
                    sb.append(" · ");
                }
                sb.append("Тач: ").append(info.touchPanel);
            }
            sb.append('\n');
        }
        sb.append("Panel ID: ").append(info.panelId.isEmpty() ? "?" : info.panelId);
        if (!info.panelRevision.isEmpty()) {
            sb.append(" (").append(info.panelRevision).append(')');
        }
        if (!info.pcbVersion.isEmpty()) {
            sb.append(" · PCB: ").append(info.pcbVersion);
        }
        if (!info.panelSn.isEmpty()) {
            sb.append("\nSN: ").append(info.panelSn);
        }
        if (info.maxClockHz > 0L || !info.adfrConfig.isEmpty()) {
            sb.append("\nШина / LTPO: ");
            boolean sep = false;
            if (info.maxClockHz > 0L) {
                sb.append(String.format(Locale.US, "DSI %.1f МГц", info.maxClockHz / 1_000_000.0));
                sep = true;
            }
            if (info.maxTransferUs > 0) {
                if (sep) sb.append(" · ");
                sb.append("xfer ").append(info.maxTransferUs).append(" мкс");
                sep = true;
            }
            if (!info.adfrConfig.isEmpty()) {
                if (sep) sb.append(" · ");
                sb.append("ADFR ").append(info.adfrConfig);
                sep = true;
            }
            if (!info.minFps.isEmpty()) {
                if (sep) sb.append(" · ");
                sb.append("min_fps=").append(info.minFps);
            }
        }
        if (!info.regD8.isEmpty() || !info.regD9.isEmpty()) {
            sb.append("\nDDIC Regs: 60=").append(info.reg60.isEmpty() ? "?" : info.reg60);
            if (info.isAA688 && !info.regD8.isEmpty()) {
                sb.append(" · D8=[").append(info.regD8).append(']');
            } else if (!info.regD9.isEmpty()) {
                sb.append(" · D9=[").append(info.regD9).append(']');
            }
            if (info.ddicUsesFf5aA5) {
                sb.append(" · DT ff5aa5 ✓");
            }
        } else if (info.ddicUsesFf5aA5) {
            sb.append("\nDDIC протокол: ff 5a a5 ✓");
        }
        if (!info.ocCompatibilityNote.isEmpty()) {
            sb.append("\nПрофиль OC: ").append(info.ocCompatibilityNote);
        }
        return sb.toString();
    }
}
