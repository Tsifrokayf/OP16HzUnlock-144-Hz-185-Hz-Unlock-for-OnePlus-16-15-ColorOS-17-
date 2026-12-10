package com.op16.hzunlock;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GitHubUpdater {
    public static final String REPO_RELEASES_URL =
        "https://github.com/Tsifrokayf/OP16HzUnlock-144-Hz-185-Hz-Unlock-for-OnePlus-16-15-ColorOS-17-/releases";
    private static final String OWN_MANIFEST_URL =
        "https://raw.githubusercontent.com/Tsifrokayf/OP16HzUnlock-144-Hz-185-Hz-Unlock-for-OnePlus-16-15-ColorOS-17-/main/updates.json";
    private static final String OWN_GITHUB_API_LATEST =
        "https://api.github.com/repos/Tsifrokayf/OP16HzUnlock-144-Hz-185-Hz-Unlock-for-OnePlus-16-15-ColorOS-17-/releases/latest";
    private static final String[] FALLBACK_MANIFEST_URLS = new String[]{
        "https://tsifrokayf.github.io/ColorOS-Globalizer/updates.json",
        "https://raw.githubusercontent.com/Tsifrokayf/ColorOS-Globalizer/main/docs/updates.json",
    };

    public static final String PREFS_NAME = "op16hz_updater_prefs";
    public static final String KEY_AUTO_CHECK = "auto_check_enabled";
    public static final String KEY_LAST_NOTIFIED_CODE = "last_notified_code";
    public static final String KEY_LAST_CHECK_TIME = "last_check_time";
    public static final String EXTRA_FROM_NOTIF = "from_update_notif";
    public static final String EXTRA_AUTO_INSTALL = "auto_install_update";

    private static final String LEGACY_CHANNEL_ID = "op16hz_updates";
    private static final String CHANNEL_ID = "op16hz_updates_headsup_v2";
    private static final int NOTIF_ID = 16021;
    private static final int JOB_ID_PERIODIC = 1601;
    private static final int JOB_ID_ONESHOT = 1602;
    private static final long PERIODIC_INTERVAL_MS = 4L * 60L * 60L * 1000L; // every 4 hours
    private static final long THROTTLED_CHECK_COOLDOWN_MS = 30L * 60L * 1000L; // 30 min on shade pull
    private static final java.util.concurrent.atomic.AtomicBoolean sBgChecking =
        new java.util.concurrent.atomic.AtomicBoolean(false);

    public static final String SAFE_SOFT_REBOOT_CMD =
        "for p in $(ps -A -o PID,ARGS 2>/dev/null | grep -E 'encored|copg_proxy\\.sh|/modules/COPG/controller' | grep -v grep | awk '{print $1}'); do "
            + "[ \"$p\" = \"$$\" ] || [ \"$p\" = \"$PPID\" ] && continue; "
            + "kill -9 \"$p\" 2>/dev/null || true; done; "
            + "if [ -x /data/adb/service.d/op16_sf_vsync.sh ]; then (sleep 10; /data/adb/service.d/op16_sf_vsync.sh) </dev/null >/dev/null 2>&1 & fi; "
            + "if [ -x /data/adb/ksud ]; then /data/adb/ksud soft-reboot; "
            + "elif [ -x /data/adb/ksu/bin/ksud ]; then /data/adb/ksu/bin/ksud soft-reboot; "
            + "else setprop ctl.restart zygote; fi";

    public static final class UpdateResult {
        public final boolean ok;
        public final boolean hasUpdate;
        public final String localVersion;
        public final int localCode;
        public final String remoteVersion;
        public final int remoteCode;
        public final String apkFile;
        public final String downloadUrl;
        public final String changelog;
        public final String updatedAt;
        public final String source;
        public final String error;

        public UpdateResult(
            boolean ok,
            boolean hasUpdate,
            String localVersion,
            int localCode,
            String remoteVersion,
            int remoteCode,
            String apkFile,
            String downloadUrl,
            String changelog,
            String updatedAt,
            String source,
            String error
        ) {
            this.ok = ok;
            this.hasUpdate = hasUpdate;
            this.localVersion = localVersion;
            this.localCode = localCode;
            this.remoteVersion = remoteVersion;
            this.remoteCode = remoteCode;
            this.apkFile = apkFile;
            this.downloadUrl = downloadUrl;
            this.changelog = changelog;
            this.updatedAt = updatedAt;
            this.source = source;
            this.error = error;
        }
    }

    public interface ProgressCallback {
        void onProgress(int percent, String statusText);
    }

    private GitHubUpdater() {
    }

    public static boolean isAutoCheckEnabled(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_AUTO_CHECK, true);
    }

    public static void setAutoCheckEnabled(Context ctx, boolean enabled) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putBoolean(KEY_AUTO_CHECK, enabled).apply();
        if (enabled) {
            schedulePeriodicCheck(ctx);
        } else {
            cancelScheduledChecks(ctx);
        }
    }

    public static void schedulePeriodicCheck(Context ctx) {
        if (!isAutoCheckEnabled(ctx)) {
            return;
        }
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) {
            return;
        }
        try {
            ComponentName comp = new ComponentName(ctx, UpdateCheckJobService.class);
            JobInfo job = new JobInfo.Builder(JOB_ID_PERIODIC, comp)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIODIC_INTERVAL_MS)
                .setPersisted(true)
                .build();
            js.schedule(job);
        } catch (Throwable ignored) {
        }
    }

    public static void scheduleBootOneShotCheck(Context ctx) {
        if (!isAutoCheckEnabled(ctx)) {
            return;
        }
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) {
            return;
        }
        try {
            ComponentName comp = new ComponentName(ctx, UpdateCheckJobService.class);
            JobInfo job = new JobInfo.Builder(JOB_ID_ONESHOT, comp)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(35_000L)
                .setOverrideDeadline(5L * 60L * 1000L)
                .build();
            js.schedule(job);
        } catch (Throwable ignored) {
        }
    }

    public static void cancelScheduledChecks(Context ctx) {
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js != null) {
            js.cancel(JOB_ID_PERIODIC);
            js.cancel(JOB_ID_ONESHOT);
        }
    }

    public static String getLocalVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return (pi.versionName != null) ? pi.versionName : "2.2";
        } catch (Throwable ignored) {
            return "2.2";
        }
    }

    public static int getLocalVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return (int) pi.getLongVersionCode();
        } catch (Throwable ignored) {
            return 11;
        }
    }

    private static String httpGetString(String urlStr, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "OP16HzUnlock-Updater/2.1");
        conn.setRequestProperty("Cache-Control", "no-cache");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            conn.disconnect();
            throw new RuntimeException("HTTP " + code);
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
            new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)
        )) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } finally {
            conn.disconnect();
        }
        return sb.toString();
    }

    private static int compareSemver(String a, String b) {
        String[] pa = a.replaceFirst("^[vV]", "").split("[^0-9]+");
        String[] pb = b.replaceFirst("^[vV]", "").split("[^0-9]+");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = (i < pa.length && !pa[i].isEmpty()) ? safeParseInt(pa[i]) : 0;
            int vb = (i < pb.length && !pb[i].isEmpty()) ? safeParseInt(pb[i]) : 0;
            if (va != vb) {
                return Integer.compare(va, vb);
            }
        }
        return 0;
    }

    private static int safeParseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static UpdateResult checkForUpdates(Context ctx) {
        String localVer = getLocalVersionName(ctx);
        int localCode = getLocalVersionCode(ctx);
        String pkg = ctx.getPackageName();
        long bust = System.currentTimeMillis() / 60000L;
        String lastErr = "Сеть недоступна";

        // 1. Primary: OP16HzUnlock own repository updates.json (no GitHub API rate limits)
        try {
            String raw = httpGetString(OWN_MANIFEST_URL + "?t=" + bust, 12_000);
            JSONObject p = new JSONObject(raw);
            String remVer = p.optString("version", "");
            int remCode = p.optInt("versionCode", 0);
            String url = p.optString("url", "");
            String file = p.optString("file", "OP16HzUnlock-" + remVer + ".apk");
            String changelog = p.optString("changelog", "");
            String updatedAt = p.optString("updated_at", "");
            if (!remVer.isEmpty() && !url.isEmpty()) {
                boolean newer = (remCode > 0)
                    ? (remCode > localCode)
                    : (compareSemver(remVer, localVer) > 0);
                saveLastCheckTime(ctx);
                return new UpdateResult(
                    true, newer, localVer, localCode,
                    remVer, remCode, file, url, changelog, updatedAt, OWN_MANIFEST_URL, null
                );
            }
        } catch (Throwable t) {
            lastErr = (t.getMessage() != null) ? t.getMessage() : t.toString();
        }

        // 2. Secondary: OP16HzUnlock own repository GitHub Releases API (latest release)
        try {
            String raw = httpGetString(OWN_GITHUB_API_LATEST, 12_000);
            JSONObject rel = new JSONObject(raw);
            JSONArray assets = rel.optJSONArray("assets");
            if (assets != null) {
                Pattern pat = Pattern.compile("OP16HzUnlock-([0-9.]+)\\.apk", Pattern.CASE_INSENSITIVE);
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) {
                        continue;
                    }
                    String name = a.optString("name", "");
                    Matcher m = pat.matcher(name);
                    if (m.find()) {
                        String remVer = m.group(1);
                        String url = a.optString("browser_download_url", "");
                        String body = rel.optString("body", "");
                        String pub = rel.optString("published_at", "");
                        boolean newer = compareSemver(remVer, localVer) > 0;
                        saveLastCheckTime(ctx);
                        return new UpdateResult(
                            true, newer, localVer, localCode,
                            remVer, 0, name, url, body, pub, "github-api", null
                        );
                    }
                }
            }
        } catch (Throwable t) {
            lastErr = lastErr + " / API: " + t.getMessage();
        }

        // 3. Fallback mirror: ColorOS-Globalizer updates.json manifest
        for (String base : FALLBACK_MANIFEST_URLS) {
            try {
                String raw = httpGetString(base + "?t=" + bust, 12_000);
                JSONObject root = new JSONObject(raw);
                String updatedAt = root.optString("updated_at", "");
                JSONArray patches = root.optJSONArray("patches");
                if (patches != null) {
                    for (int i = 0; i < patches.length(); i++) {
                        JSONObject p = patches.optJSONObject(i);
                        if (p == null) {
                            continue;
                        }
                        if (pkg.equals(p.optString("target"))) {
                            String remVer = p.optString("version", "");
                            int remCode = p.optInt("versionCode", 0);
                            String url = p.optString("url", "");
                            String file = p.optString("file", "OP16HzUnlock-" + remVer + ".apk");
                            String changelog = p.optString("changelog", "");
                            boolean newer = (remCode > 0)
                                ? (remCode > localCode)
                                : (compareSemver(remVer, localVer) > 0);
                            saveLastCheckTime(ctx);
                            return new UpdateResult(
                                true, newer, localVer, localCode,
                                remVer, remCode, file, url, changelog, updatedAt, base, null
                            );
                        }
                    }
                }
            } catch (Throwable t) {
                lastErr = (t.getMessage() != null) ? t.getMessage() : t.toString();
            }
        }

        return new UpdateResult(
            false, false, localVer, localCode,
            "", 0, "", "", "", "", "", lastErr
        );
    }

    private static void saveLastCheckTime(Context ctx) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECK_TIME, System.currentTimeMillis())
            .apply();
    }

    /**
     * Triggers a non-blocking background update check (at most once per 30 minutes)
     * e.g. when the user pulls down Quick Settings, so heads-up update banners appear
     * promptly without ever opening the app (even under aggressive OEM Doze).
     */
    public static void checkInBackgroundThrottled(Context ctx) {
        if (ctx == null || !isAutoCheckEnabled(ctx)) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        try {
            SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            long last = prefs.getLong(KEY_LAST_CHECK_TIME, 0L);
            if (System.currentTimeMillis() - last < THROTTLED_CHECK_COOLDOWN_MS) {
                return;
            }
        } catch (Throwable ignored) {
        }
        if (!sBgChecking.compareAndSet(false, true)) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    schedulePeriodicCheck(appCtx);
                    UpdateResult res = checkForUpdates(appCtx);
                    if (res.ok && res.hasUpdate) {
                        showUpdateNotification(appCtx, res, false);
                    }
                } catch (Throwable ignored) {
                } finally {
                    sBgChecking.set(false);
                }
            }
        }, "OP16HzBgUpd").start();
    }

    public static void ensureHeadsUpChannel(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            try {
                nm.deleteNotificationChannel(LEGACY_CHANNEL_ID);
            } catch (Throwable ignored) {
            }
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                "Обновления OP15/16 Hz Unlock (всплывающие)",
                NotificationManager.IMPORTANCE_HIGH
            );
            ch.setDescription("Всплывающие уведомления о новых версиях модуля на GitHub");
            ch.enableVibration(true);
            ch.setShowBadge(true);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {
        }
    }

    public static void showUpdateNotification(Context ctx, UpdateResult res, boolean force) {
        if (res == null || !res.ok || !res.hasUpdate) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
            && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            // Opportunistically self-grant POST_NOTIFICATIONS when Root is available
            runSu("pm grant " + ctx.getPackageName() + " android.permission.POST_NOTIFICATIONS 2>/dev/null");
            if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        int notifyKey = (res.remoteCode > 0) ? res.remoteCode : res.remoteVersion.hashCode();
        if (!force && prefs.getInt(KEY_LAST_NOTIFIED_CODE, 0) == notifyKey) {
            return;
        }

        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        ensureHeadsUpChannel(ctx);

        Intent openIntent = new Intent(ctx, SettingsActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        openIntent.putExtra(EXTRA_FROM_NOTIF, true);
        PendingIntent pi = PendingIntent.getActivity(
            ctx, 2101, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent installIntent = new Intent(ctx, SettingsActivity.class);
        installIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        installIntent.putExtra(EXTRA_FROM_NOTIF, true);
        installIntent.putExtra(EXTRA_AUTO_INSTALL, true);
        PendingIntent piInstall = PendingIntent.getActivity(
            ctx, 2102, installIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String title = "Вышла OP15/16 Hz Unlock v" + res.remoteVersion;
        String shortText = "v" + res.localVersion + " → v" + res.remoteVersion + " · нажмите, чтобы обновиться";
        String summary = "v" + res.localVersion + " → v" + res.remoteVersion
            + (res.changelog.isEmpty() ? "" : "\n" + res.changelog);
        Notification.Action installAction = new Notification.Action.Builder(
            null,
            "⬇️ Установить v" + res.remoteVersion,
            piInstall
        ).build();

        @SuppressWarnings("deprecation")
        Notification notif = new Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_hz)
            .setContentTitle(title)
            .setContentText(shortText)
            .setStyle(new Notification.BigTextStyle().bigText(summary))
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setPriority(Notification.PRIORITY_HIGH)
            .setDefaults(Notification.DEFAULT_ALL)
            .setContentIntent(pi)
            .addAction(installAction)
            .setAutoCancel(true)
            .build();

        nm.notify(NOTIF_ID, notif);
        prefs.edit().putInt(KEY_LAST_NOTIFIED_CODE, notifyKey).apply();
    }

    public static File downloadApk(Context ctx, String urlStr, ProgressCallback cb) throws Exception {
        File outFile = new File(ctx.getCacheDir(), "op16hz_update.apk");
        if (outFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            outFile.delete();
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(20_000);
        conn.setReadTimeout(120_000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "OP16HzUnlock-Updater/2.1");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            conn.disconnect();
            throw new RuntimeException("Ошибка загрузки (HTTP " + code + ")");
        }
        long total = conn.getContentLengthLong();
        long read = 0L;
        byte[] buf = new byte[16384];
        try (InputStream is = new BufferedInputStream(conn.getInputStream());
             FileOutputStream fos = new FileOutputStream(outFile)) {
            int n;
            while ((n = is.read(buf)) != -1) {
                fos.write(buf, 0, n);
                read += n;
                if (cb != null) {
                    int pct = (total > 0) ? (int) Math.min(100L, (read * 100L) / total) : -1;
                    cb.onProgress(pct, String.format(Locale.US, "Загрузка: %d КБ", read / 1024L));
                }
            }
            fos.flush();
        } finally {
            conn.disconnect();
        }
        if (outFile.length() < 4096L) {
            throw new RuntimeException("Скачанный файл слишком мал (" + outFile.length() + " Б)");
        }
        return outFile;
    }

    public static String runSu(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)
            )) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            int rc = p.waitFor();
            return (rc == 0 ? "OK:" : "ERR(" + rc + "):") + sb.toString().trim();
        } catch (Throwable t) {
            return "ERR:" + t.getMessage();
        }
    }

    public static boolean trySilentRootInstall(File apkFile, StringBuilder outLog) {
        String p = apkFile.getAbsolutePath().replace("'", "'\\''");
        String cmd = "cp -f '" + p + "' /data/local/tmp/op16hz_upd.apk "
            + "&& pm install -r -g /data/local/tmp/op16hz_upd.apk; "
            + "RC=$?; rm -f /data/local/tmp/op16hz_upd.apk; exit $RC";
        String res = runSu(cmd);
        if (outLog != null) {
            outLog.append(res);
        }
        return res.startsWith("OK:");
    }

    /**
     * Installs downloaded APK via Android's standard PackageInstaller Session API (no Root required).
     */
    public static void installViaPackageInstaller(Context ctx, File apkFile) throws Exception {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
            new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(ctx.getPackageName());
        int sessionId = pi.createSession(params);
        try (PackageInstaller.Session session = pi.openSession(sessionId)) {
            try (InputStream in = new FileInputStream(apkFile);
                 OutputStream out = session.openWrite("base.apk", 0, apkFile.length())) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
                session.fsync(out);
            }
            Intent callbackIntent = new Intent(ctx, InstallResultReceiver.class);
            callbackIntent.setAction(InstallResultReceiver.ACTION_INSTALL_RESULT);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent statusReceiver = PendingIntent.getBroadcast(ctx, sessionId, callbackIntent, flags);
            session.commit(statusReceiver.getIntentSender());
        }
    }
}
