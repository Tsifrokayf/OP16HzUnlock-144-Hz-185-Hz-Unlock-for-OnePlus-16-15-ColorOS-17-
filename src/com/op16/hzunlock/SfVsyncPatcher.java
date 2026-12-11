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
            "[ -x " + SERVICE_D_SCRIPT + " ] && [ -x " + PERSIST_BIN + " ] && grep -q 'v2.15' "
                + SERVICE_D_SCRIPT + " 2>/dev/null && echo YES || echo NO"
        );
        return out.startsWith("OK:") && out.contains("YES");
    }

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
        boolean svc = (st != State.NO_ROOT) && checkBootServiceInstalled();
        return new Result(st, svc, out);
    }

    private static boolean installBootServiceFiles(Context ctx, String binPath) {
        String script =
            "#!/system/bin/sh\n"
                + "# OP16HzUnlock v2.15 — auto-apply SurfaceFlinger VSyncPredictor RAM patch (N=4 + rate-guarded validate)\n"
                + "BIN=\"" + PERSIST_BIN + "\"\n"
                + "[ -x \"$BIN\" ] || exit 0\n"
                + "PID=$(cat /sys/kernel/oplus_display/panel_id 2>/dev/null)\n"
                + "case \"$PID\" in 5c\\ 04\\ 00*|5C\\ 04\\ 00*|98\\ 04\\ 01*) ;; *) exit 0 ;; esac\n"
                + "(\n"
                + "  i=0\n"
                + "  while [ \"$i\" -lt 30 ]; do\n"
                + "    if pidof surfaceflinger >/dev/null 2>&1; then\n"
                + "      out=$(\"$BIN\" --apply 2>&1)\n"
                + "      case \"$out\" in\n"
                + "        *APPLIED*)\n"
                + "          cur_id=$(dumpsys SurfaceFlinger --vsync 2>/dev/null | grep -m1 'mDisplayModePtr=' | sed -n 's/.*id=\\([0-9]*\\).*/\\1/p')\n"
                + "          case \"$PID\" in\n"
                + "            5c\\ 04\\ 00*|5C\\ 04\\ 00*)\n"
                + "              if [ \"$cur_id\" = '6' ]; then\n"
                + "                service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 6 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1\n"
                + "              elif [ \"$cur_id\" = '13' ]; then\n"
                + "                service call SurfaceFlinger 1035 i32 12 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 13 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1\n"
                + "              fi\n"
                + "              ;;\n"
                + "            98\\ 04\\ 01*)\n"
                + "              if [ \"$cur_id\" = '5' ]; then\n"
                + "                service call SurfaceFlinger 1035 i32 1 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1\n"
                + "              elif [ \"$cur_id\" = '1' ]; then\n"
                + "                service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 1 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1\n"
                + "              elif [ \"$cur_id\" = '4' ]; then\n"
                + "                service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 4 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1\n"
                + "              fi\n"
                + "              ;;\n"
                + "          esac\n"
                + "          exit 0\n"
                + "          ;;\n"
                + "        *ALREADY_PATCHED*)\n"
                + "          exit 0\n"
                + "          ;;\n"
                + "      esac\n"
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
            + "pid_p=$(cat /sys/kernel/oplus_display/panel_id 2>/dev/null); "
            + "cur_id=$(dumpsys SurfaceFlinger --vsync 2>/dev/null | grep -m1 'mDisplayModePtr=' | sed -n 's/.*id=\\([0-9]*\\).*/\\1/p'); "
            + "case \"$pid_p\" in "
            + "5c\\ 04\\ 00*|5C\\ 04\\ 00*) "
            + "if [ \"$cur_id\" = '6' ]; then service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 6 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1; "
            + "elif [ \"$cur_id\" = '13' ]; then service call SurfaceFlinger 1035 i32 12 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 13 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1; fi ;; "
            + "98\\ 04\\ 01*) "
            + "if [ \"$cur_id\" = '5' ]; then service call SurfaceFlinger 1035 i32 1 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1; "
            + "elif [ \"$cur_id\" = '1' ]; then service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 1 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1; "
            + "elif [ \"$cur_id\" = '4' ]; then service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 4 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1; fi ;; "
            + "esac "
            + ";; esac; "
            + "fi; exit $rc";

        String out = GitHubUpdater.runSu(cmd);
        State st = parseState(out);
        boolean svc = false;
        if (st == State.PATCHED) {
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
            cmd.append(shQuote(bin)).append(" --revert 2>&1; rc=$?; ");
        } else {
            cmd.append("if [ -x ").append(PERSIST_BIN).append(" ]; then ").append(PERSIST_BIN)
                .append(" --revert 2>&1; rc=$?; else echo 'OK: ALREADY_STOCK'; rc=0; fi; ");
        }
        if (removeBootService) {
            cmd.append("rm -f ").append(SERVICE_D_SCRIPT).append("; rm -rf ").append(PERSIST_DIR).append("; ");
        }
        cmd.append("exit $rc");

        String out = GitHubUpdater.runSu(cmd.toString());
        State st = parseState(out);
        boolean svc = (st != State.NO_ROOT) && checkBootServiceInstalled();
        return new Result(st, svc, out);
    }

    public static void ensureAppliedAsync(final Context ctx) {
        ensureAppliedAndFlushAsync(ctx, false, 0L);
    }

    /**
     * Ensures the SurfaceFlinger VSyncPredictor RAM patch is active and, when {@code flushAfterDdicSwitch}
     * is true, runs a single resolution-safe 80 ms mode reset + immediate release (-1) after {@code delayMs}
     * (once DdicOverclockController has written P22 0xD9/0xD8) so SurfaceFlinger immediately re-calibrates
     * to the new hardware TE (5.39 ms <-> 6.04 ms on OP15 or 5.01 ms <-> 5.41 ms on OP16) even on static UI.
     */
    public static void ensureAppliedAndFlushAsync(
        final Context ctx,
        final boolean flushAfterDdicSwitch,
        final long delayMs
    ) {
        if (ctx == null || !RefreshRateTileService.isDdicOcCapable(ctx) || !isEnabled(ctx)) {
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
                    if (st.state == State.STOCK || st.state == State.PARTIAL || (st.state == State.PATCHED && !st.bootServiceInstalled)) {
                        applyPatch(appCtx, true);
                    } else if (st.state == State.PATCHED && flushAfterDdicSwitch) {
                        String flushCmd =
                            "pid_p=$(cat /sys/kernel/oplus_display/panel_id 2>/dev/null); "
                                + "cur_id=$(dumpsys SurfaceFlinger --vsync 2>/dev/null | grep -m1 'mDisplayModePtr=' | sed -n 's/.*id=\\([0-9]*\\).*/\\1/p'); "
                                + "case \"$pid_p\" in "
                                + "5c\\ 04\\ 00*|5C\\ 04\\ 00*) "
                                + "if [ \"$cur_id\" = '6' ]; then service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 6 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1; "
                                + "elif [ \"$cur_id\" = '13' ]; then service call SurfaceFlinger 1035 i32 12 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 13 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1; fi ;; "
                                + "98\\ 04\\ 01*) "
                                + "if [ \"$cur_id\" = '5' ]; then service call SurfaceFlinger 1035 i32 1 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1; "
                                + "elif [ \"$cur_id\" = '4' ]; then service call SurfaceFlinger 1035 i32 5 >/dev/null 2>&1; sleep 0.08; service call SurfaceFlinger 1035 i32 4 >/dev/null 2>&1; sleep 0.05; service call SurfaceFlinger 1035 i32 -1 >/dev/null 2>&1; fi ;; "
                                + "esac";
                        GitHubUpdater.runSu(flushCmd);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
