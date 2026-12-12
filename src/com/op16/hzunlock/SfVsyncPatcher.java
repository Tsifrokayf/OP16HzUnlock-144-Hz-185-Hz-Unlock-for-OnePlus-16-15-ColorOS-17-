package com.op16.hzunlock;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runtime zero-reboot SurfaceFlinger VSyncPredictor RAM patcher for OnePlus 16 (ColorOS 17) 200 Hz DDIC OC.
 *
 * Uses the bundled arm64 PIE helper (libop16sfpatch.so) to patch 4 instructions in live surfaceflinger RAM
 * via PTRACE_PEEKTEXT / PTRACE_POKETEXT (ordinal learned-slope divisor, validate() modulo reject bypass,
 * and 6-sample sliding window for instant 185 <-> 200 Hz self-convergence with zero flicker).
 *
 * Optionally installs a lightweight KernelSU /data/adb/service.d/op16_sf_vsync.sh hook so the fix
 * re-applies automatically after every reboot or temporary-root restore.
 */
public final class SfVsyncPatcher {
    public static final String PREF_SF_VSYNC_FIX_ENABLED = "sf_vsync_fix_enabled";

    private static final String LIB_NAME = "libop16sfpatch.so";
    private static final String PERSIST_DIR = "/data/adb/op16_sf_vsync";
    private static final String PERSIST_BIN = PERSIST_DIR + "/sf_vsync_patch";
    private static final String SERVICE_D_SCRIPT = "/data/adb/service.d/op16_sf_vsync.sh";

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static volatile Boolean sLastKnownRamPatched = null;

    public static boolean isOcConfigured(Context ctx) {
        if (ctx == null) {
            return false;
        }
        int softOc = RefreshRateTileService.getSoftOcHz(ctx);
        if (softOc <= 0) {
            return false;
        }
        if (RefreshRateTileService.readCurrentQuickRate(ctx) == softOc) {
            return true;
        }
        try {
            int autoHz = android.provider.Settings.Global.getInt(
                ctx.getContentResolver(), RefreshRateUnlockHook.KEY_AUTO_TARGET_HZ, 0
            );
            int mode = android.provider.Settings.Secure.getInt(
                ctx.getContentResolver(), "oplus_customize_screen_refresh_rate", 0
            );
            if (mode == 0 && autoHz == softOc) {
                return true;
            }
            int psHz = android.provider.Settings.Global.getInt(
                ctx.getContentResolver(), RefreshRateUnlockHook.KEY_POWERSAVE_HZ, 0
            );
            boolean lowPower = android.provider.Settings.Global.getInt(
                ctx.getContentResolver(), "low_power", 0
            ) == 1;
            if (lowPower && psHz == softOc) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public enum State {
        PATCHED,
        STOCK,
        PARTIAL,
        UNSUPPORTED,
        NO_ROOT,
        MISSING_BIN,
        ERROR
    }

    public static final class Result {
        public final State state;
        public final boolean bootServiceInstalled;
        public final String raw;

        public Result(State state, boolean bootServiceInstalled, String raw) {
            this.state = state;
            this.bootServiceInstalled = bootServiceInstalled;
            this.raw = raw != null ? raw : "";
        }

        public boolean isPatched() {
            return state == State.PATCHED;
        }
    }

    private SfVsyncPatcher() {
    }

    public static boolean isEnabled(Context ctx) {
        if (ctx == null) {
            return true;
        }
        try {
            SharedPreferences sp = ctx.getSharedPreferences(RefreshRateTileService.PREFS_NAME, Context.MODE_PRIVATE);
            return sp.getBoolean(PREF_SF_VSYNC_FIX_ENABLED, true);
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        if (ctx == null) {
            return;
        }
        try {
            ctx.getSharedPreferences(RefreshRateTileService.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_SF_VSYNC_FIX_ENABLED, enabled)
                .apply();
        } catch (Throwable ignored) {
        }
    }

    public static String resolveBinaryPath(Context ctx) {
        if (ctx != null && ctx.getApplicationInfo() != null && ctx.getApplicationInfo().nativeLibraryDir != null) {
            File f = new File(ctx.getApplicationInfo().nativeLibraryDir, LIB_NAME);
            if (f.exists() && f.length() > 1024L) {
                return f.getAbsolutePath();
            }
        }
        return null;
    }

    private static String shQuote(String s) {
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    private static State parseState(String suOut) {
        if (suOut == null || suOut.isEmpty()) {
            return State.ERROR;
        }
        String low = suOut.toLowerCase(Locale.US);
        if (low.contains("signature mismatch") || low.contains("disk scan counts") || low.contains("unsupported")) {
            return State.UNSUPPORTED;
        }
        if (suOut.startsWith("OK:")) {
            String body = suOut.substring(3).trim();
            if (body.contains("OK: PATCHED") || body.contains("OK: ALREADY_PATCHED") || body.contains("OK: APPLIED")) {
                return State.PATCHED;
            }
            if (body.contains("OK: STOCK") || body.contains("OK: ALREADY_STOCK") || body.contains("OK: REVERTED")) {
                return State.STOCK;
            }
            if (body.contains("OK: PARTIAL")) {
                return State.PARTIAL;
            }
        }
        if (suOut.startsWith("ERR:") || suOut.startsWith("ERR(127):") || suOut.startsWith("ERR(13):")
            || low.contains("cannot run program") || low.contains("permission denied")
            || low.contains("inaccessible") || low.contains("no such file")) {
            return State.NO_ROOT;
        }
        return State.ERROR;
    }

    private static boolean checkBootServiceInstalled() {
        String out = GitHubUpdater.runSu(
            "[ -x " + SERVICE_D_SCRIPT + " ] && [ -x " + PERSIST_BIN + " ] && grep -q 'v2.23' "
                + SERVICE_D_SCRIPT + " 2>/dev/null && echo YES || echo NO"
        );
        return out.startsWith("OK:") && out.contains("YES");
    }

    /**
     * Universal resolution-safe SurfaceFlinger mode flush for ANY OnePlus device/panel:
     * picks an alternate mode inside the EXACT SAME resolution group as the active mode,
     * toggles alt -> cur -> -1 (80 ms) so VSyncPredictor shrinks its history ring buffer immediately
     * without hardcoding mode IDs (works on OP15, OP16, OP15R, OP15T, Ace 6/6T, Turbo 6/7, etc.).
     */
    private static final String DYNAMIC_SF_FLUSH_SH =
        "SF_M=$(dumpsys SurfaceFlinger --vsync 2>/dev/null | grep -m1 'mDisplayModePtr='); "
            + "cur_id=$(printf '%s' \"$SF_M\" | sed -n 's/.*id=\\([0-9]*\\).*/\\1/p'); "
            + "cur_grp=$(printf '%s' \"$SF_M\" | sed -n 's/.*group=\\([0-9]*\\).*/\\1/p'); "
            + "if [ -n \"$cur_id\" ]; then "
            + "  alt_id=''; "
            + "  if [ -n \"$cur_grp\" ]; then "
            + "    alt_id=$(dumpsys SurfaceFlinger 2>/dev/null | grep -E \"id=[0-9]+,.*group=${cur_grp},\" | sed -n 's/.*id=\\([0-9]*\\).*/\\1/p' | grep -vx \"$cur_id\" | head -n1); "
            + "  fi; "
            + "  if [ -z \"$alt_id\" ]; then "
            + "    case \"$cur_id\" in 6) alt_id=5;; 13) alt_id=12;; 5) alt_id=1;; *) alt_id=0;; esac; "
            + "  fi; "
            + "  if [ -n \"$alt_id\" ] && [ \"$alt_id\" != \"$cur_id\" ]; then "
            + "    service call SurfaceFlinger 1035 i32 \"$alt_id\" >/dev/null 2>&1; "
            + "    sleep 0.08; "
            + "    service call SurfaceFlinger 1035 i32 \"$cur_id\" >/dev/null 2>&1; "
            + "    sleep 0.05; "
            + "    service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1; "
            + "  fi; "
            + "fi";

    public static Result queryStatus(Context ctx) {
        String bin = resolveBinaryPath(ctx);
        String cmd;
        if (bin != null) {
            cmd = shQuote(bin) + " --status 2>&1";
        } else {
            cmd = "[ -x " + PERSIST_BIN + " ] && " + PERSIST_BIN + " --status 2>&1 || echo MISSING_BIN";
        }
        String out = GitHubUpdater.runSu(cmd);
        if (out.startsWith("OK:") && out.contains("MISSING_BIN")) {
            return new Result(State.MISSING_BIN, false, out);
        }
        State st = parseState(out);
        if (st == State.PATCHED || st == State.PARTIAL) {
            sLastKnownRamPatched = Boolean.TRUE;
        } else if (st == State.STOCK) {
            sLastKnownRamPatched = Boolean.FALSE;
        }
        boolean svc = (st != State.NO_ROOT) && checkBootServiceInstalled();
        return new Result(st, svc, out);
    }

    private static boolean installBootServiceFiles(Context ctx, String binPath) {
        String script =
            "#!/system/bin/sh\n"
                + "# OP16HzUnlock v2.23 — on-demand SurfaceFlinger VSyncPredictor RAM patch (ONLY when 185/200 Hz DDIC OC is configured)\n"
                + "BIN=\"" + PERSIST_BIN + "\"\n"
                + "[ -x \"$BIN\" ] || exit 0\n"
                + "PID=$(cat /sys/kernel/oplus_display/panel_id 2>/dev/null)\n"
                + "(\n"
                + "  i=0\n"
                + "  while [ \"$i\" -lt 35 ]; do\n"
                + "    if pidof surfaceflinger >/dev/null 2>&1; then\n"
                + "      MODE=$(settings get --user 0 secure oplus_customize_screen_refresh_rate 2>/dev/null)\n"
                + "      if [ -n \"$MODE\" ] && [ \"$MODE\" != 'null' ]; then\n"
                + "        EXP=$(settings get global op16hz_exp_ddic_oc 2>/dev/null)\n"
                + "        CHOICE=$(settings get --user 0 secure choice_mode_rate 2>/dev/null)\n"
                + "        AUTO_HZ=$(settings get global op16hz_auto_target_hz 2>/dev/null)\n"
                + "        NEED_OC=0\n"
                + "        case \"$PID\" in\n"
                + "          5c\\ 04\\ 00*|5C\\ 04\\ 00*)\n"
                + "            if [ \"$MODE\" = '8' ] && [ \"$CHOICE\" = '200' ]; then NEED_OC=1; fi\n"
                + "            if [ \"$MODE\" = '0' ] && [ \"$AUTO_HZ\" = '200' ]; then NEED_OC=1; fi\n"
                + "            ;;\n"
                + "          98\\ 04\\ 01*|67\\ 04\\ 00*)\n"
                + "            if [ \"$MODE\" = '7' ] && [ \"$CHOICE\" = '185' ]; then NEED_OC=1; fi\n"
                + "            if [ \"$MODE\" = '0' ] && [ \"$AUTO_HZ\" = '185' ]; then NEED_OC=1; fi\n"
                + "            ;;\n"
                + "          *)\n"
                + "            if [ \"$EXP\" = '1' ]; then\n"
                + "              if [ \"$CHOICE\" = '185' ] || [ \"$CHOICE\" = '200' ] || [ \"$AUTO_HZ\" = '185' ] || [ \"$AUTO_HZ\" = '200' ]; then NEED_OC=1; fi\n"
                + "            fi\n"
                + "            ;;\n"
                + "        esac\n"
                + "        [ \"$NEED_OC\" = '1' ] || exit 0\n"
                + "        out=$(\"$BIN\" --apply 2>&1)\n"
                + "        case \"$out\" in\n"
                + "          *APPLIED*)\n"
                + "            " + DYNAMIC_SF_FLUSH_SH + "\n"
                + "            exit 0\n"
                + "            ;;\n"
                + "          *ALREADY_PATCHED*)\n"
                + "            exit 0\n"
                + "            ;;\n"
                + "        esac\n"
                + "      fi\n"
                + "    fi\n"
                + "    sleep 1\n"
                + "    i=$((i + 1))\n"
                + "  done\n"
                + ") </dev/null >/dev/null 2>&1 &\n";

        File tmp = new File(ctx.getCacheDir(), "op16_sf_vsync.sh");
        try (FileOutputStream fos = new FileOutputStream(tmp, false)) {
            fos.write(script.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        } catch (Throwable t) {
            return false;
        }
        String installCmd = "mkdir -p " + PERSIST_DIR + " /data/adb/service.d"
            + " && cp -f " + shQuote(binPath) + " " + PERSIST_BIN
            + " && chmod 755 " + PERSIST_BIN
            + " && cp -f " + shQuote(tmp.getAbsolutePath()) + " " + SERVICE_D_SCRIPT
            + " && chmod 755 " + SERVICE_D_SCRIPT;
        String res = GitHubUpdater.runSu(installCmd);
        try {
            tmp.delete();
        } catch (Throwable ignored) {
        }
        return res.startsWith("OK:");
    }

    /**
     * Applies the live RAM patch (zero reboot) and optionally installs the KSU service.d auto-runner.
     * If transitioning from STOCK -> APPLIED while already in 185/200 Hz DRM mode, performs a single
     * resolution-safe 80 ms mode reset + immediate release (-1) so any pre-existing 20-sample history
     * ring buffer shrinks immediately to the patched 6-sample window.
     */
    public static Result applyPatch(Context ctx, boolean installBootService) {
        if (!RefreshRateTileService.isDdicOcCapable(ctx)) {
            return new Result(State.UNSUPPORTED, false, "Panel does not use DDIC OC");
        }
        String bin = resolveBinaryPath(ctx);
        if (bin == null) {
            return new Result(State.MISSING_BIN, false, "Missing " + LIB_NAME);
        }

        String cmd = "out=$(" + shQuote(bin) + " --apply 2>&1); rc=$?; echo \"$out\"; "
            + "if [ $rc -eq 0 ]; then "
            + "case \"$out\" in *APPLIED*) "
            + DYNAMIC_SF_FLUSH_SH
            + " ;; esac; "
            + "fi; exit $rc";

        String out = GitHubUpdater.runSu(cmd);
        State st = parseState(out);
        boolean svc = false;
        if (st == State.PATCHED) {
            sLastKnownRamPatched = Boolean.TRUE;
            if (installBootService) {
                svc = installBootServiceFiles(ctx, bin);
            } else {
                svc = checkBootServiceInstalled();
            }
        }
        return new Result(st, svc, out);
    }

    public static Result revertPatch(Context ctx, boolean removeBootService) {
        String bin = resolveBinaryPath(ctx);
        StringBuilder cmd = new StringBuilder();
        if (bin != null) {
            cmd.append("out=$(").append(shQuote(bin)).append(" --revert 2>&1); rc=$?; echo \"$out\"; ");
        } else {
            cmd.append("if [ -x ").append(PERSIST_BIN).append(" ]; then out=$(").append(PERSIST_BIN)
                .append(" --revert 2>&1); rc=$?; echo \"$out\"; else out='OK: ALREADY_STOCK'; echo \"$out\"; rc=0; fi; ");
        }
        cmd.append("case \"$out\" in *REVERTED*) ").append(DYNAMIC_SF_FLUSH_SH).append(" ;; esac; ");
        if (removeBootService) {
            cmd.append("rm -f ").append(SERVICE_D_SCRIPT).append("; rm -rf ").append(PERSIST_DIR).append("; ");
        }
        cmd.append("exit $rc");

        String out = GitHubUpdater.runSu(cmd.toString());
        State st = parseState(out);
        if (st == State.STOCK) {
            sLastKnownRamPatched = Boolean.FALSE;
        }
        boolean svc = (st != State.NO_ROOT) && checkBootServiceInstalled();
        return new Result(st, svc, out);
    }

    public static void ensureAppliedAsync(final Context ctx) {
        syncWithCurrentModeAsync(ctx, false, 0L);
    }

    /**
     * Strictly on-demand SurfaceFlinger RAM patch lifecycle:
     * - When DDIC OC (185 Hz OP15 / 200 Hz OP16) is actually configured AND user enabled the fix:
     *   ensures VSyncPredictor is patched and optionally flushes SF mode group.
     * - When on ANY stock rate (Auto / 60 / 90 / 120 / 144 / 165 Hz OP15 / 185 Hz OP16):
     *   auto-reverts SurfaceFlinger RAM back to 100% stock (N=20, full validate()) without deleting
     *   the user's preference or service.d script, preventing any VSync drift/stutter on stock 165 Hz!
     */
    public static void syncWithCurrentModeAsync(
        final Context ctx,
        final boolean flushAfterDdicSwitch,
        final long delayMs
    ) {
        if (ctx == null || !RefreshRateTileService.isDdicOcCapable(ctx)) {
            return;
        }
        final boolean wantPatch = isEnabled(ctx) && isOcConfigured(ctx);
        if (!wantPatch && Boolean.FALSE.equals(sLastKnownRamPatched)) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (delayMs > 0L) {
                        Thread.sleep(delayMs);
                    }
                    Result st = queryStatus(appCtx);
                    if (wantPatch) {
                        if (st.state == State.STOCK || st.state == State.PARTIAL || (st.state == State.PATCHED && !st.bootServiceInstalled)) {
                            applyPatch(appCtx, true);
                        } else if (st.state == State.PATCHED && flushAfterDdicSwitch) {
                            String flushCmd =
                                "pid_p=$(cat /sys/kernel/oplus_display/panel_id 2>/dev/null); "
                                    + "exp_p=$(settings get global op16hz_exp_ddic_oc 2>/dev/null); "
                                    + "ALLOW=0; "
                                    + "case \"$pid_p\" in 5c\\ 04\\ 00*|5C\\ 04\\ 00*|98\\ 04\\ 01*|67\\ 04\\ 00*) ALLOW=1;; esac; "
                                    + "[ \"$exp_p\" = '1' ] && ALLOW=1; "
                                    + "if [ \"$ALLOW\" = '1' ]; then "
                                    + DYNAMIC_SF_FLUSH_SH
                                    + "; fi";
                            GitHubUpdater.runSu(flushCmd);
                        }
                    } else {
                        if (st.state == State.PATCHED || st.state == State.PARTIAL) {
                            revertPatch(appCtx, false);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public static void ensureAppliedAndFlushAsync(
        final Context ctx,
        final boolean flushAfterDdicSwitch,
        final long delayMs
    ) {
        syncWithCurrentModeAsync(ctx, flushAfterDdicSwitch, delayMs);
    }
}
