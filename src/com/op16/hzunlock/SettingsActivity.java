package com.op16.hzunlock;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class SettingsActivity extends Activity {
    private static final int BG_PAGE = 0xFF0B0E14;
    private static final int BG_CARD = 0xFF151C2C;
    private static final int BORDER_CARD = 0xFF28344E;
    private static final int TEXT_MAIN = 0xFFEDF2F7;
    private static final int TEXT_MUTED = 0xFF94A3B8;
    private static final int ACCENT_RED = 0xFFE11D48;
    private static final int ACCENT_GREEN = 0xFF16A34A;
    private static final int ACCENT_BLUE = 0xFF2563EB;
    private static final int BTN_DARK = 0xFF1E293B;

    private final Handler mUi = new Handler(Looper.getMainLooper());
    private TextView mTvStatus;
    private TextView mTvUpdateState;
    private TextView mTvChangelog;
    private ProgressBar mProgress;
    private Button mBtnCheck;
    private Button mBtnInstall;
    private Button mBtnReboot;
    private GitHubUpdater.UpdateResult mLatestResult = null;
    private boolean mBusy = false;

    private final List<Button> mAutoChipButtons = new ArrayList<>();
    private final List<Integer> mAutoChipValues = new ArrayList<>();
    private Switch mSwAutoKeep60;
    private TextView mTvAutoState;
    private boolean mUpdatingAutoUi = false;
    private int mAutoTargetHz = 0;
    private boolean mAutoKeep60 = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (getWindow() != null) {
            getWindow().setStatusBarColor(BG_PAGE);
            getWindow().setNavigationBarColor(BG_PAGE);
        }

        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2100);
        }

        GitHubUpdater.schedulePeriodicCheck(this);
        buildUi();
        refreshDeviceInfo();
        runUpdateCheck(false);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()
        ));
    }

    private GradientDrawable roundedBox(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            gd.setStroke(dp(1), strokeColor);
        }
        return gd;
    }

    private LinearLayout makeCard(String titleText) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(BG_CARD, BORDER_CARD, 14));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);

        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextColor(TEXT_MAIN);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        tlp.bottomMargin = dp(8);
        title.setLayoutParams(tlp);
        card.addView(title);
        return card;
    }

    private Button makeButton(String text, int bgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundedBox(bgColor, 0, 10));
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG_PAGE);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(40), dp(16), dp(28));
        scroll.addView(root);

        // Header
        TextView h1 = new TextView(this);
        h1.setText("OP15/16 Hz Unlock v" + GitHubUpdater.getLocalVersionName(this));
        h1.setTextColor(TEXT_MAIN);
        h1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        h1.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(h1);

        TextView sub = new TextView(this);
        sub.setText(Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE
            + " · code " + GitHubUpdater.getLocalVersionCode(this));
        sub.setTextColor(TEXT_MUTED);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        slp.bottomMargin = dp(16);
        sub.setLayoutParams(slp);
        root.addView(sub);

        // Card 1: Manual Auto-Mode ("Автовыбор") Behavior Control (instant, no reboot)
        root.addView(buildAutoModeCard());

        // Card 2: GitHub Auto-Updater
        LinearLayout updCard = makeCard("🔄 Обновления через GitHub");

        LinearLayout swRow = new LinearLayout(this);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        swRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView swLbl = new TextView(this);
        swLbl.setText("Автопроверка обновлений (раз в сутки)");
        swLbl.setTextColor(TEXT_MAIN);
        swLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        swLbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch swAuto = new Switch(this);
        swAuto.setChecked(GitHubUpdater.isAutoCheckEnabled(this));
        swAuto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                GitHubUpdater.setAutoCheckEnabled(SettingsActivity.this, isChecked);
                Toast.makeText(
                    SettingsActivity.this,
                    isChecked ? "Автопроверка обновлений включена" : "Автопроверка отключена",
                    Toast.LENGTH_SHORT
                ).show();
            }
        });
        swRow.addView(swLbl);
        swRow.addView(swAuto);
        updCard.addView(swRow);

        mTvUpdateState = new TextView(this);
        mTvUpdateState.setText("Проверяю обновления на GitHub...");
        mTvUpdateState.setTextColor(TEXT_MUTED);
        mTvUpdateState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        ulp.topMargin = dp(10);
        mTvUpdateState.setLayoutParams(ulp);
        updCard.addView(mTvUpdateState);

        mTvChangelog = new TextView(this);
        mTvChangelog.setTextColor(TEXT_MAIN);
        mTvChangelog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mTvChangelog.setBackground(roundedBox(0xFF0E1420, BORDER_CARD, 10));
        mTvChangelog.setPadding(dp(10), dp(8), dp(10), dp(8));
        mTvChangelog.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        clp.topMargin = dp(8);
        mTvChangelog.setLayoutParams(clp);
        updCard.addView(mTvChangelog);

        mProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mProgress.setMax(100);
        mProgress.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        plp.topMargin = dp(8);
        mProgress.setLayoutParams(plp);
        updCard.addView(mProgress);

        mBtnInstall = makeButton("⬇️ Установить обновление", ACCENT_GREEN);
        mBtnInstall.setVisibility(View.GONE);
        mBtnInstall.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                downloadAndInstallLatest();
            }
        });
        updCard.addView(mBtnInstall);

        mBtnCheck = makeButton("🔄 Проверить обновления сейчас", ACCENT_BLUE);
        mBtnCheck.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runUpdateCheck(true);
            }
        });
        updCard.addView(mBtnCheck);

        mBtnReboot = makeButton("⚡ Безопасный мягкий ребут (ksud)", ACCENT_RED);
        mBtnReboot.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runSafeSoftReboot();
            }
        });
        updCard.addView(mBtnReboot);

        Button btnGitHub = makeButton("🌐 Открыть GitHub Releases", BTN_DARK);
        btnGitHub.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(GitHubUpdater.REPO_RELEASES_URL)));
                } catch (Throwable ignored) {
                }
            }
        });
        updCard.addView(btnGitHub);
        root.addView(updCard);

        // Card 2: Live Display Diagnostics
        LinearLayout diagCard = makeCard("📱 Статус экрана и диагностика (OP15 / OP16)");
        mTvStatus = new TextView(this);
        mTvStatus.setText("Загрузка параметров дисплея...");
        mTvStatus.setTextColor(TEXT_MAIN);
        mTvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mTvStatus.setTypeface(Typeface.MONOSPACE);
        diagCard.addView(mTvStatus);

        Button btnOpenDisp = makeButton("⚙️ Открыть настройки частоты обновления", BTN_DARK);
        btnOpenDisp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_DISPLAY_SETTINGS));
                } catch (Throwable ignored) {
                }
            }
        });
        diagCard.addView(btnOpenDisp);

        Button btnDump = makeButton("📋 Скопировать дамп панели (для OP15/OP16)", BTN_DARK);
        btnDump.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyDiagnosticsDump();
            }
        });
        diagCard.addView(btnDump);

        root.addView(diagCard);

        TextView note = new TextView(this);
        note.setText("После обновления модуля выполните мягкий ребут (ksud soft-reboot), чтобы новый хук применился в system_server и Настройках.");
        note.setTextColor(TEXT_MUTED);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        root.addView(note);

        setContentView(scroll);
        syncAutoModeUiFromSettings();
    }

    private List<Integer> getSupportedAutoTargetOptions() {
        List<Integer> opts = new ArrayList<>();
        opts.add(Integer.valueOf(0)); // 0 = Stock ColorOS (90/120 Hz)
        try {
            DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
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
        if (opts.size() == 1) {
            opts.add(Integer.valueOf(120));
            opts.add(Integer.valueOf(144));
            opts.add(Integer.valueOf(165));
        }
        return opts;
    }

    private LinearLayout buildAutoModeCard() {
        LinearLayout card = makeCard("🎛️ Режим «Автовыбор» (настройка)");

        TextView desc = new TextView(this);
        desc.setText("Частота для обычных приложений, когда в Настройках выбран «Автовыбор». LTPO (до 1 Гц) сохраняется, применяется сразу без ребута.");
        desc.setTextColor(TEXT_MUTED);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        dlp.bottomMargin = dp(10);
        desc.setLayoutParams(dlp);
        card.addView(desc);

        mAutoChipButtons.clear();
        mAutoChipValues.clear();
        List<Integer> opts = getSupportedAutoTargetOptions();

        // Arrange chips cleanly in rows of at most 5 buttons so text never clips
        int perRow = (opts.size() <= 5) ? opts.size() : 4;
        LinearLayout row = null;
        for (int i = 0; i < opts.size(); i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                if (i > 0) {
                    rlp.topMargin = dp(6);
                }
                row.setLayoutParams(rlp);
                card.addView(row);
            }
            final int hzVal = opts.get(i).intValue();
            Button chip = new Button(this);
            chip.setText(hzVal == 0 ? "Штатно" : (hzVal + " Гц"));
            chip.setAllCaps(false);
            chip.setSingleLine(true);
            chip.setTextColor(TEXT_MAIN);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setPadding(dp(4), dp(8), dp(4), dp(8));
            chip.setMinimumWidth(0);
            chip.setMinWidth(0);
            chip.setMinimumHeight(dp(38));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % perRow > 0) {
                clp.leftMargin = dp(6);
            }
            chip.setLayoutParams(clp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applyAutoSetting(hzVal, mAutoKeep60);
                }
            });
            mAutoChipButtons.add(chip);
            mAutoChipValues.add(Integer.valueOf(hzVal));
            row.addView(chip);
        }

        LinearLayout swRow = new LinearLayout(this);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        swRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        srlp.topMargin = dp(12);
        swRow.setLayoutParams(srlp);

        TextView swLbl = new TextView(this);
        swLbl.setText("Сохранять 60 Гц в видео, картах и камере");
        swLbl.setTextColor(TEXT_MAIN);
        swLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        swLbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mSwAutoKeep60 = new Switch(this);
        mSwAutoKeep60.setChecked(true);
        mSwAutoKeep60.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (mUpdatingAutoUi) {
                    return;
                }
                applyAutoSetting(mAutoTargetHz, isChecked);
            }
        });
        swRow.addView(swLbl);
        swRow.addView(mSwAutoKeep60);
        card.addView(swRow);

        mTvAutoState = new TextView(this);
        mTvAutoState.setTextColor(0xFF93C5FD);
        mTvAutoState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        stlp.topMargin = dp(8);
        mTvAutoState.setLayoutParams(stlp);
        card.addView(mTvAutoState);

        return card;
    }

    private void syncAutoModeUiFromSettings() {
        int hz = 0;
        boolean keep60 = true;
        try {
            hz = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_AUTO_TARGET_HZ, 0);
            keep60 = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_AUTO_KEEP_60, 1) != 0;
        } catch (Throwable ignored) {
        }
        if (hz > 0 && hz < 90) {
            hz = 0;
        }
        mAutoTargetHz = hz;
        mAutoKeep60 = keep60;
        renderAutoModeUi();
    }

    private void renderAutoModeUi() {
        mUpdatingAutoUi = true;
        try {
            for (int i = 0; i < mAutoChipButtons.size(); i++) {
                int val = mAutoChipValues.get(i).intValue();
                boolean selected = (val == mAutoTargetHz);
                Button b = mAutoChipButtons.get(i);
                b.setBackground(roundedBox(selected ? ACCENT_BLUE : BTN_DARK, selected ? 0xFF60A5FA : BORDER_CARD, 9));
                b.setTextColor(selected ? Color.WHITE : TEXT_MAIN);
            }
            if (mSwAutoKeep60 != null) {
                mSwAutoKeep60.setChecked(mAutoKeep60);
                mSwAutoKeep60.setEnabled(mAutoTargetHz > 0);
                mSwAutoKeep60.setAlpha(mAutoTargetHz > 0 ? 1.0f : 0.45f);
            }
            if (mTvAutoState != null) {
                if (mAutoTargetHz <= 0) {
                    mTvAutoState.setTextColor(TEXT_MUTED);
                    mTvAutoState.setText("Сейчас: штатно ColorOS (90 Гц в приложениях, 120 Гц в системе).");
                } else if (mAutoKeep60) {
                    mTvAutoState.setTextColor(0xFF86EFAC);
                    mTvAutoState.setText("Сейчас: до " + mAutoTargetHz + " Гц в приложениях · 60 Гц в видео/камере сохраняются · LTPO активен.");
                } else {
                    mTvAutoState.setTextColor(0xFF93C5FD);
                    mTvAutoState.setText("Сейчас: до " + mAutoTargetHz + " Гц везде (включая 60-Гц приложения, кроме камеры/AOD) · LTPO активен.");
                }
            }
        } finally {
            mUpdatingAutoUi = false;
        }
    }

    private boolean writeGlobalInt(String key, int value) {
        try {
            Settings.Global.putInt(getContentResolver(), key, value);
            return true;
        } catch (Throwable ignored) {
        }
        String res = GitHubUpdater.runSu("settings put global " + key + " " + value);
        return res.startsWith("OK:");
    }

    private void applyAutoSetting(final int targetHz, final boolean keep60) {
        mAutoTargetHz = targetHz;
        mAutoKeep60 = keep60;
        renderAutoModeUi();

        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok1 = writeGlobalInt(RefreshRateUnlockHook.KEY_AUTO_TARGET_HZ, targetHz);
                final boolean ok2 = writeGlobalInt(RefreshRateUnlockHook.KEY_AUTO_KEEP_60, keep60 ? 1 : 0);
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok1 && ok2) {
                            String msg = (targetHz <= 0)
                                ? "Автовыбор: штатный режим ColorOS (90/120 Гц)"
                                : ("Автовыбор: до " + targetHz + " Гц" + (keep60 ? " (60 Гц в видео ✓)" : " (везде)"));
                            Toast.makeText(SettingsActivity.this, msg, Toast.LENGTH_SHORT).show();
                            refreshDeviceInfo();
                        } else {
                            syncAutoModeUiFromSettings();
                            Toast.makeText(
                                SettingsActivity.this,
                                "Нужен Root (выдайте su для OP15/16 Hz Unlock), чтобы сохранить настройку Автовыбора",
                                Toast.LENGTH_LONG
                            ).show();
                        }
                    }
                });
            }
        }, "OP16HzAutoCfg").start();
    }

    private void refreshDeviceInfo() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String text = buildBasicDiagnostics();
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        mTvStatus.setText(text);
                    }
                });
            }
        }, "OP16HzDiag").start();
    }

    private String buildBasicDiagnostics() {
        StringBuilder sb = new StringBuilder();
        try {
            DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
            Display d = (dm != null) ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
            if (d != null) {
                Display.Mode cur = d.getMode();
                sb.append(String.format(
                    Locale.US, "Активный режим: %dx%d @ %.2f Гц (id=%d)\n",
                    cur.getPhysicalWidth(), cur.getPhysicalHeight(), cur.getRefreshRate(), cur.getModeId()
                ));
                List<Integer> rates = new ArrayList<>();
                for (Display.Mode m : d.getSupportedModes()) {
                    int hz = Math.round(m.getRefreshRate());
                    if (!rates.contains(Integer.valueOf(hz))) {
                        rates.add(Integer.valueOf(hz));
                    }
                }
                Collections.sort(rates);
                sb.append("DRM-частоты: ").append(rates).append(" Гц\n");
            }
        } catch (Throwable t) {
            sb.append("Display err: ").append(t.getMessage()).append('\n');
        }
        try {
            int mode = Settings.Secure.getInt(getContentResolver(), "oplus_customize_screen_refresh_rate", -1);
            int choice = Settings.Secure.getInt(getContentResolver(), "choice_mode_rate", -1);
            float minR = Settings.System.getFloat(getContentResolver(), "min_refresh_rate", -1f);
            float peakR = Settings.System.getFloat(getContentResolver(), "peak_refresh_rate", -1f);
            int autoHz = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_AUTO_TARGET_HZ, 0);
            boolean autoKeep60 = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_AUTO_KEEP_60, 1) != 0;
            sb.append(String.format(
                Locale.US, "Settings: mode=%d, choice=%d, min=%.1f, peak=%.1f\n",
                mode, choice, minR, peakR
            ));
            sb.append("Автовыбор: ").append(
                autoHz <= 0
                    ? "штатно (90/120 Гц)\n"
                    : ("до " + autoHz + " Гц" + (autoKeep60 ? " · 60 Гц в видео ✓\n" : " · принудительно\n"))
            );
        } catch (Throwable ignored) {
        }

        String panel = GitHubUpdater.runSu("cat /sys/kernel/oplus_display/panel_id 2>/dev/null");
        if (panel.startsWith("OK:")) {
            String pid = panel.substring(3).trim();
            boolean aa688 = pid.toLowerCase(Locale.US).startsWith("5c 04 00");
            sb.append("Panel ID: ").append(pid)
                .append(aa688 ? " (OP16 AA688 · 200 Гц OC ✓)" : " (штатные + OC DTBO)");
        } else {
            sb.append("Panel ID: без Root (Root не обязателен для обновлений)");
        }
        return sb.toString();
    }

    private void copyDiagnosticsDump() {
        Toast.makeText(this, "Собираю дамп дисплея...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                StringBuilder dump = new StringBuilder();
                dump.append("=== OP15/16 Hz Unlock v").append(GitHubUpdater.getLocalVersionName(SettingsActivity.this))
                    .append(" (").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                    .append(", Android ").append(Build.VERSION.RELEASE).append(") ===\n");
                dump.append(buildBasicDiagnostics()).append("\n\n");

                String rootDump = GitHubUpdater.runSu(
                    "echo '[oplus_display]'; "
                        + "echo \"panel_id=$(cat /sys/kernel/oplus_display/panel_id 2>/dev/null)\"; "
                        + "echo \"dump_info=$(cat /sys/kernel/oplus_display/dump_info 2>/dev/null)\"; "
                        + "echo \"adfr_config=$(cat /sys/kernel/oplus_display/adfr_config 2>/dev/null)\"; "
                        + "echo \"min_fps=$(cat /sys/kernel/oplus_display/min_fps 2>/dev/null)\"; "
                        + "echo '[OplusPolicy]'; "
                        + "dumpsys oplusscreenmode 2>/dev/null | grep -E 'current mode=|mSupportMaxRefreshRate=|mCurrentPickMode=|mCurrentDefaultRateId|mCurrentPickRate=|adfr support=|PRIORITY_|Refresh rate changing' | head -n 25; "
                        + "echo '[DisplayModeDirector]'; "
                        + "dumpsys display 2>/dev/null | grep -E 'mActiveModeId|PRIORITY_USER_SETTING|PRIORITY_APP_REQUEST_BASE' | head -n 12; "
                        + "echo '[SurfaceFlinger]'; "
                        + "dumpsys SurfaceFlinger 2>/dev/null | grep -E 'activeMode=|renderRate=' | head -n 4; "
                        + "echo '[DT ADFR Timings]'; "
                        + "for t in /sys/firmware/devicetree/base/soc/qcom,mdss_mdp*/*panel*/qcom,mdss-dsi-display-timings/timing* /proc/device-tree/soc/qcom,mdss_mdp*/*panel*/qcom,mdss-dsi-display-timings/timing*; do "
                        + "  [ -d \"$t\" ] || continue; "
                        + "  p=$(basename \"$(dirname \"$(dirname \"$t\")\")\"); "
                        + "  fps=$(od -An -tx4 \"$t/qcom,mdss-dsi-panel-framerate\" 2>/dev/null | tr -s ' '); "
                        + "  tbl=''; "
                        + "  [ -f \"$t/oplus,adfr-min-fps-mapping-table\" ] && tbl=$(od -An -tx1 \"$t/oplus,adfr-min-fps-mapping-table\" 2>/dev/null | tr '\\n' ' ' | tr -s ' '); "
                        + "  echo \"$p/$(basename \"$t\"): fps=$fps tbl=[$tbl]\"; "
                        + "done 2>/dev/null | awk '!seen[$0]++' | head -n 25; "
                        + "echo '[Module Logs]'; "
                        + "grep -h 'OP16HzUnlock' /data/adb/lspd/log/modules_*.log /data/adb/vector/log/modules_*.log 2>/dev/null | tail -n 20"
                );
                dump.append(rootDump);
                final String finalDump = dump.toString();
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("OP16HzUnlock Dump", finalDump));
                        }
                        Toast.makeText(
                            SettingsActivity.this,
                            "Дамп скопирован в буфер обмена (" + finalDump.length() + " симв.)",
                            Toast.LENGTH_LONG
                        ).show();
                    }
                });
            }
        }, "OP16HzDump").start();
    }

    private void runUpdateCheck(final boolean manual) {
        if (mBusy) {
            return;
        }
        mBusy = true;
        mBtnCheck.setEnabled(false);
        mTvUpdateState.setTextColor(TEXT_MUTED);
        mTvUpdateState.setText("Проверяю обновления на GitHub...");

        new Thread(new Runnable() {
            @Override
            public void run() {
                final GitHubUpdater.UpdateResult res = GitHubUpdater.checkForUpdates(SettingsActivity.this);
                if (res.ok && res.hasUpdate) {
                    GitHubUpdater.showUpdateNotification(SettingsActivity.this, res, manual);
                }
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        mBusy = false;
                        mBtnCheck.setEnabled(true);
                        mLatestResult = res;
                        if (!res.ok) {
                            mTvUpdateState.setTextColor(0xFFFCA5A5);
                            mTvUpdateState.setText("Ошибка проверки: " + res.error);
                            mBtnInstall.setVisibility(View.GONE);
                            mTvChangelog.setVisibility(View.GONE);
                        } else if (res.hasUpdate) {
                            mTvUpdateState.setTextColor(0xFF86EFAC);
                            mTvUpdateState.setText(
                                "Доступна новая версия: v" + res.localVersion + " → v" + res.remoteVersion
                                    + (res.updatedAt.isEmpty() ? "" : " (" + res.updatedAt + ")")
                            );
                            if (!res.changelog.isEmpty()) {
                                mTvChangelog.setText("Изменения:\n" + res.changelog);
                                mTvChangelog.setVisibility(View.VISIBLE);
                            } else {
                                mTvChangelog.setVisibility(View.GONE);
                            }
                            mBtnInstall.setText("⬇️ Скачать и установить v" + res.remoteVersion);
                            mBtnInstall.setVisibility(View.VISIBLE);
                        } else {
                            mTvUpdateState.setTextColor(0xFF93C5FD);
                            mTvUpdateState.setText(
                                "✓ Установлена актуальная версия v" + res.localVersion
                                    + (res.updatedAt.isEmpty() ? "" : " (манифест от " + res.updatedAt + ")")
                            );
                            if (!res.changelog.isEmpty()) {
                                mTvChangelog.setText("Текущая версия v" + res.remoteVersion + ":\n" + res.changelog);
                                mTvChangelog.setVisibility(View.VISIBLE);
                            }
                            mBtnInstall.setVisibility(View.GONE);
                        }
                    }
                });
            }
        }, "OP16HzCheck").start();
    }

    private void downloadAndInstallLatest() {
        final GitHubUpdater.UpdateResult res = mLatestResult;
        if (mBusy || res == null || !res.ok || res.downloadUrl.isEmpty()) {
            return;
        }
        mBusy = true;
        mBtnInstall.setEnabled(false);
        mBtnCheck.setEnabled(false);
        mProgress.setVisibility(View.VISIBLE);
        mProgress.setIndeterminate(true);
        mTvUpdateState.setTextColor(TEXT_MAIN);
        mTvUpdateState.setText("Скачиваю " + res.apkFile + " с GitHub...");

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File apk = GitHubUpdater.downloadApk(
                        SettingsActivity.this,
                        res.downloadUrl,
                        new GitHubUpdater.ProgressCallback() {
                            @Override
                            public void onProgress(final int percent, final String statusText) {
                                mUi.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (percent >= 0) {
                                            mProgress.setIndeterminate(false);
                                            mProgress.setProgress(percent);
                                        }
                                        mTvUpdateState.setText(statusText);
                                    }
                                });
                            }
                        }
                    );

                    mUi.post(new Runnable() {
                        @Override
                        public void run() {
                            mProgress.setIndeterminate(true);
                            mTvUpdateState.setText("Устанавливаю OP15/16 Hz Unlock v" + res.remoteVersion + "...");
                        }
                    });

                    StringBuilder suLog = new StringBuilder();
                    boolean rootInstalled = GitHubUpdater.trySilentRootInstall(apk, suLog);
                    if (rootInstalled) {
                        mUi.post(new Runnable() {
                            @Override
                            public void run() {
                                mBusy = false;
                                mProgress.setVisibility(View.GONE);
                                mBtnCheck.setEnabled(true);
                                mBtnInstall.setVisibility(View.GONE);
                                mTvUpdateState.setTextColor(0xFF86EFAC);
                                mTvUpdateState.setText("✓ Обновлено до v" + res.remoteVersion + "! Нажмите «Мягкий ребут» для активации.");
                            }
                        });
                        return;
                    }

                    // Fallback without Root: standard Android PackageInstaller Session API
                    GitHubUpdater.installViaPackageInstaller(SettingsActivity.this, apk);
                    mUi.post(new Runnable() {
                        @Override
                        public void run() {
                            mBusy = false;
                            mProgress.setVisibility(View.GONE);
                            mBtnCheck.setEnabled(true);
                            mBtnInstall.setEnabled(true);
                            mTvUpdateState.setTextColor(0xFF93C5FD);
                            mTvUpdateState.setText("Подтвердите установку в системном окне Android.");
                        }
                    });
                } catch (final Throwable t) {
                    mUi.post(new Runnable() {
                        @Override
                        public void run() {
                            mBusy = false;
                            mProgress.setVisibility(View.GONE);
                            mBtnCheck.setEnabled(true);
                            mBtnInstall.setEnabled(true);
                            mTvUpdateState.setTextColor(0xFFFCA5A5);
                            mTvUpdateState.setText("Ошибка обновления: " + t.getMessage());
                        }
                    });
                }
            }
        }, "OP16HzInstall").start();
    }

    private void runSafeSoftReboot() {
        Toast.makeText(this, "Выполняю безопасный ksud soft-reboot...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String out = GitHubUpdater.runSu(GitHubUpdater.SAFE_SOFT_REBOOT_CMD);
                if (!out.startsWith("OK:")) {
                    mUi.post(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(
                                SettingsActivity.this,
                                "Для мягкого ребута нужен Root (выдайте su или перезагрузите телефон вручную).",
                                Toast.LENGTH_LONG
                            ).show();
                        }
                    });
                }
            }
        }, "OP16HzReboot").start();
    }
}
