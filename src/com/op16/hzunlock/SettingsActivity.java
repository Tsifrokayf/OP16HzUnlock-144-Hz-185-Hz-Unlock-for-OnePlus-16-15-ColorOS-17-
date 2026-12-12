package com.op16.hzunlock;

import android.Manifest;
import android.app.Activity;
import android.app.StatusBarManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.BatteryManager;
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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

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

    private static final String PREFS_NAME = "op16hz_prefs";
    private static final String PREF_PANEL_IS_AA688 = "panel_is_aa688";
    private static final String PREF_PANEL_IS_AA601 = "panel_is_aa601";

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
    private boolean mPendingAutoInstall = false;
    private int mSoftOcHz = 0;

    private final List<Button> mQuickRateButtons = new ArrayList<>();
    private final List<Integer> mQuickRateValues = new ArrayList<>();
    private final List<Button> mQsModeButtons = new ArrayList<>();
    private final List<Integer> mQsModeValues = new ArrayList<>();
    private final List<Button> mQsCycleButtons = new ArrayList<>();
    private final List<Integer> mQsCycleValues = new ArrayList<>();
    private TextView mTvQuickRateState;
    private Switch mSwSfVsyncFix;
    private TextView mTvSfVsyncStatus;
    private boolean mUpdatingSfFixUi = false;
    private boolean mSfFixBusy = false;
    private Switch mSwLtpo165;
    private TextView mTvLtpo165Status;
    private boolean mUpdatingLtpo165Ui = false;
    private boolean mLtpo165Busy = false;
    private Switch mSwLtpo144;
    private TextView mTvLtpo144Status;
    private boolean mUpdatingLtpo144Ui = false;
    private boolean mLtpo144Idle = true;
    private Switch mSwEcoRender;
    private TextView mTvEcoRenderStatus;
    private boolean mUpdatingEcoUi = false;
    private boolean mEcoRenderMode = true;
    private LinearLayout mConflictCard;
    private LinearLayout mConflictListContainer;
    private volatile List<ConflictDetector.Item> mLastConflicts = Collections.emptyList();
    private LinearLayout mExpOcBox;
    private TextView mTvExpOcTitle;
    private Switch mSwExpOc;
    private TextView mTvExpOcStatus;
    private TextView mTvExpOcDesc;
    private boolean mUpdatingExpOcUi = false;
    private boolean mExpOcEnabled = false;
    private volatile PanelInfoHelper.Info mLastPanelInfo = null;
    private volatile boolean mAdfr165Native1Hz = false;
    private int mQuickRateHz = 0;
    private int mQsTapMode = RefreshRateTileService.TAP_MODE_CYCLE;
    private Set<Integer> mQsCycleSet = new HashSet<>();

    private final List<Button> mAutoChipButtons = new ArrayList<>();
    private final List<Integer> mAutoChipValues = new ArrayList<>();
    private Switch mSwAutoKeep60;
    private TextView mTvAutoState;
    private boolean mUpdatingAutoUi = false;
    private int mAutoTargetHz = 0;
    private boolean mAutoKeep60 = true;

    private final List<Button> mThermalTrigButtons = new ArrayList<>();
    private final List<Integer> mThermalTrigValues = new ArrayList<>();
    private final List<Button> mThermalCapButtons = new ArrayList<>();
    private final List<Integer> mThermalCapValues = new ArrayList<>();
    private TextView mTvThermalHeader;
    private TextView mTvThermalState;
    private int mThermalTriggerC = 0;
    private int mThermalCapHz = 120;

    private final List<Button> mBatPctButtons = new ArrayList<>();
    private final List<Integer> mBatPctValues = new ArrayList<>();
    private final List<Button> mBatCapButtons = new ArrayList<>();
    private final List<Integer> mBatCapValues = new ArrayList<>();
    private TextView mTvBatHeader;
    private TextView mTvBatState;
    private int mBatThresholdPct = 0;
    private int mBatCapHz = 60;

    private final List<Button> mPowerSaveButtons = new ArrayList<>();
    private final List<Integer> mPowerSaveValues = new ArrayList<>();
    private TextView mTvPowerSaveState;
    private int mPowerSaveHz = 0;

    private final List<Button> mVideoAppButtons = new ArrayList<>();
    private final List<Integer> mVideoAppValues = new ArrayList<>();
    private TextView mTvVideoAppState;
    private int mVideoAppHz = 0;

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

        GitHubUpdater.ensureHeadsUpChannel(this);
        GitHubUpdater.schedulePeriodicCheck(this);
        mPendingAutoInstall = getIntent() != null
            && getIntent().getBooleanExtra(GitHubUpdater.EXTRA_AUTO_INSTALL, false);
        buildUi();
        refreshDeviceInfo();
        refreshConflictsAsync();
        runUpdateCheck(false);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(GitHubUpdater.EXTRA_AUTO_INSTALL, false)) {
            mPendingAutoInstall = true;
            if (mLatestResult != null && mLatestResult.ok && mLatestResult.hasUpdate && !mBusy) {
                mPendingAutoInstall = false;
                downloadAndInstallLatest();
            } else {
                runUpdateCheck(true);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncAllPolicyUiFromSettings();
        refreshDeviceInfo();
        refreshConflictsAsync();
        if (mSoftOcHz > 0) {
            refreshSfVsyncStatus(true);
        }
        if (mTvLtpo165Status != null) {
            refreshLtpo165Status();
        }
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
        LinearLayout frame = new LinearLayout(this);
        frame.setOrientation(LinearLayout.VERTICAL);
        frame.setBackgroundColor(BG_PAGE);
        frame.setFitsSystemWindows(true);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG_PAGE);
        scroll.setFillViewport(true);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));
        frame.addView(scroll);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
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

        mSoftOcHz = RefreshRateTileService.getSoftOcHz(this);

        // Alert card: Conflicting Refresh-Rate / ADFR modules (hidden when none detected)
        mConflictCard = buildConflictCard();
        root.addView(mConflictCard);

        // Card 0: Quick Screen Refresh Rate Selector (including 200 Hz OC on OP16 AA688 & 185 Hz OC on OP15 AA601)
        root.addView(buildQuickRateCard());

        // Card 1: Manual Auto-Mode ("Автовыбор") Behavior Control (instant, no reboot)
        root.addView(buildAutoModeCard());

        // Card 1b: Smart Video Player LTPO Rate (YouTube, VK Video, Twitch, VLC, Kinopoisk, etc.)
        root.addView(buildVideoAppCard());

        // Card 2: Thermal Control (trigger temperature & target cap Hz)
        root.addView(buildThermalCard());

        // Card 3: Battery Level Auto-Cap (low battery % -> cap Hz)
        root.addView(buildBatteryCard());

        // Card 4: Power Save Mode Refresh Rate Control
        root.addView(buildPowerSaveCard());

        // Card 5: GitHub Auto-Updater
        LinearLayout updCard = makeCard("🔄 Обновления через GitHub");

        LinearLayout swRow = new LinearLayout(this);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        swRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView swLbl = new TextView(this);
        swLbl.setText("Всплывающие уведомления об обновлениях (в фоне)");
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

        setContentView(frame);
        syncAllPolicyUiFromSettings();
    }

    private interface IntAction {
        void onSelect(int value);
    }

    private TextView makeSectionLabel(String text, int topMarginDp) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(TEXT_MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(topMarginDp);
        lp.bottomMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void addChipGrid(
        LinearLayout parent,
        int[] values,
        String[] labels,
        int perRow,
        List<Button> outButtons,
        List<Integer> outValues,
        final IntAction onClick
    ) {
        outButtons.clear();
        outValues.clear();
        LinearLayout row = null;
        for (int i = 0; i < values.length; i++) {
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
                parent.addView(row);
            }
            final int val = values[i];
            Button chip = new Button(this);
            chip.setText(labels[i]);
            chip.setAllCaps(false);
            chip.setSingleLine(true);
            chip.setTextColor(TEXT_MAIN);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setPadding(dp(4), dp(8), dp(4), dp(8));
            chip.setMinimumWidth(0);
            chip.setMinWidth(0);
            chip.setMinimumHeight(dp(36));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % perRow > 0) {
                clp.leftMargin = dp(6);
            }
            chip.setLayoutParams(clp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onClick.onSelect(val);
                }
            });
            outButtons.add(chip);
            outValues.add(Integer.valueOf(val));
            row.addView(chip);
        }
    }

    private void styleChips(List<Button> buttons, List<Integer> values, int selectedValue, boolean enabled, int activeBg, int activeBorder) {
        for (int i = 0; i < buttons.size(); i++) {
            int val = values.get(i).intValue();
            boolean sel = (val == selectedValue);
            Button b = buttons.get(i);
            b.setEnabled(enabled);
            b.setAlpha(enabled ? 1.0f : 0.42f);
            b.setBackground(roundedBox(sel ? activeBg : BTN_DARK, sel ? activeBorder : BORDER_CARD, 9));
            b.setTextColor(sel ? Color.WHITE : TEXT_MAIN);
        }
    }

    private int getMaxSupportedDrmHz() {
        int maxHz = 165;
        try {
            DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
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

    private boolean isExperimentalOcActiveUi() {
        try {
            SharedPreferences sp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            boolean exp = sp.getBoolean(PanelInfoHelper.PREF_EXP_OC_ENABLED, false);
            boolean official = (mSoftOcHz == 200 && sp.getBoolean(PREF_PANEL_IS_AA688, false))
                || (mSoftOcHz == 185 && sp.getBoolean(PREF_PANEL_IS_AA601, false));
            return exp && !official;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private LinearLayout buildConflictCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(0xFF2A1418, 0xFFDC2626, 14));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        card.setVisibility(View.GONE);

        TextView title = new TextView(this);
        title.setText("⚠️ Обнаружены конфликтующие модули");
        title.setTextColor(0xFFFCA5A5);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        tlp.bottomMargin = dp(6);
        title.setLayoutParams(tlp);
        card.addView(title);

        TextView desc = new TextView(this);
        desc.setText("Другие модули частоты экрана / ADFR перехватывают те же методы ColorOS и вызывают сбросы, mode=8 или пропуски кадров. Рекомендуем отключить их:");
        desc.setTextColor(0xFFFECACA);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        card.addView(desc);

        mConflictListContainer = new LinearLayout(this);
        mConflictListContainer.setOrientation(LinearLayout.VERTICAL);
        card.addView(mConflictListContainer);

        Button btnRescan = makeButton("🔄 Проверить конфликты заново", BTN_DARK);
        btnRescan.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(SettingsActivity.this, "Проверяю модули...", Toast.LENGTH_SHORT).show();
                refreshConflictsAsync();
            }
        });
        card.addView(btnRescan);
        return card;
    }

    private void refreshConflictsAsync() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<ConflictDetector.Item> found = ConflictDetector.scan(SettingsActivity.this);
                mLastConflicts = found;
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        renderConflicts(found);
                    }
                });
            }
        }, "OP16HzConflicts").start();
    }

    private void renderConflicts(List<ConflictDetector.Item> items) {
        if (mConflictCard == null || mConflictListContainer == null) {
            return;
        }
        mConflictListContainer.removeAllViews();
        if (items == null || items.isEmpty()) {
            mConflictCard.setVisibility(View.GONE);
            return;
        }
        mConflictCard.setVisibility(View.VISIBLE);
        for (final ConflictDetector.Item item : items) {
            boolean isSuiteAdvisory = (item.kind == ConflictDetector.Kind.XPOSED_SUITE);
            boolean isSuiteActive = (item.kind == ConflictDetector.Kind.XPOSED_SUITE_ACTIVE);
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(roundedBox(0xFF1A0F14, isSuiteAdvisory ? 0xFFF59E0B : 0xFFEF4444, 10));
            box.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            blp.topMargin = dp(8);
            box.setLayoutParams(blp);

            String prefix = (item.kind == ConflictDetector.Kind.ROOT_MODULE)
                ? "🧩 Root-модуль: "
                : (isSuiteActive
                    ? "⚠️ Активный конфликт: "
                    : (isSuiteAdvisory ? "🧰 Комбайн твиков: " : "⚡ Xposed-модуль: "));
            TextView tvTitle = new TextView(this);
            tvTitle.setText(prefix + item.title);
            tvTitle.setTextColor(isSuiteAdvisory ? 0xFFFDE047 : 0xFFFCA5A5);
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            box.addView(tvTitle);

            TextView tvReason = new TextView(this);
            tvReason.setText(item.reason);
            tvReason.setTextColor(TEXT_MAIN);
            tvReason.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rlp.topMargin = dp(4);
            tvReason.setLayoutParams(rlp);
            box.addView(tvReason);

            if (!isSuiteAdvisory) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                aLp.topMargin = dp(8);
                row.setLayoutParams(aLp);

                final Button btnDis = new Button(this);
                btnDis.setText(isSuiteActive ? ("Выключить герцовку в " + item.title) : "Отключить модуль");
                btnDis.setAllCaps(false);
                btnDis.setTextColor(Color.WHITE);
                btnDis.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
                btnDis.setTypeface(Typeface.DEFAULT_BOLD);
                btnDis.setBackground(roundedBox(ACCENT_RED, 0xFFFB7185, 9));
                btnDis.setPadding(dp(10), dp(8), dp(10), dp(8));
                btnDis.setMinimumHeight(dp(38));
                btnDis.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                btnDis.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        disableConflictItem(item, btnDis);
                    }
                });
                row.addView(btnDis);

                if (item.kind == ConflictDetector.Kind.XPOSED_DIRECT || isSuiteActive) {
                    Button btnInfo = new Button(this);
                    btnInfo.setText("О приложении");
                    btnInfo.setAllCaps(false);
                    btnInfo.setTextColor(TEXT_MAIN);
                    btnInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
                    btnInfo.setTypeface(Typeface.DEFAULT_BOLD);
                    btnInfo.setBackground(roundedBox(BTN_DARK, BORDER_CARD, 9));
                    btnInfo.setPadding(dp(10), dp(8), dp(10), dp(8));
                    btnInfo.setMinimumHeight(dp(38));
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    ilp.leftMargin = dp(8);
                    btnInfo.setLayoutParams(ilp);
                    btnInfo.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            try {
                                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                                i.setData(Uri.parse("package:" + item.id));
                                startActivity(i);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                    row.addView(btnInfo);
                }
                box.addView(row);
            } else {
                TextView tvTip = new TextView(this);
                tvTip.setText("ℹ️ Отключать целиком не нужно — просто снимите внутри него галочку «Частота обновления / Refresh Rate».");
                tvTip.setTextColor(0xFFFDE047);
                tvTip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
                LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                tipLp.topMargin = dp(6);
                tvTip.setLayoutParams(tipLp);
                box.addView(tvTip);
            }
            mConflictListContainer.addView(box);
        }
    }

    private void disableConflictItem(final ConflictDetector.Item item, final Button btn) {
        final boolean isSuiteFlags = (item.kind == ConflictDetector.Kind.XPOSED_SUITE_ACTIVE);
        if (btn != null) {
            btn.setEnabled(false);
            btn.setText("Отключаю...");
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = ConflictDetector.disableItem(item);
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            Toast.makeText(
                                SettingsActivity.this,
                                isSuiteFlags
                                    ? ("✓ Опции герцовки в " + item.title + " отключены (сам комбайн продолжает работать)! Выполните мягкий ребут.")
                                    : ("✓ Отключён: " + item.title + "! Выполните мягкий ребут (кнопка ниже)."),
                                Toast.LENGTH_LONG
                            ).show();
                            refreshConflictsAsync();
                            refreshDeviceInfo();
                        } else {
                            if (btn != null) {
                                btn.setEnabled(true);
                                btn.setText(isSuiteFlags ? ("Выключить герцовку в " + item.title) : "Отключить модуль");
                            }
                            Toast.makeText(
                                SettingsActivity.this,
                                "Не удалось отключить автоматически (нужен Root / su)",
                                Toast.LENGTH_LONG
                            ).show();
                        }
                    }
                });
            }
        }, "OP16HzDisableConflict").start();
    }

    private LinearLayout buildQuickRateCard() {
        int softOc = mSoftOcHz;
        boolean expOc = isExperimentalOcActiveUi();
        LinearLayout card = makeCard(
            softOc > 0
                ? ("🚀 Частота экрана (до " + softOc + " Гц " + (expOc ? "эксперим. OC" : "OC") + ")")
                : "🚀 Быстрый выбор частоты экрана"
        );

        String quickSubtitle;
        if (softOc == 200) {
            quickSubtitle = expOc
                ? "Мгновенное переключение · 200 Гц = экспериментальный DDIC-разгон 199.7 Гц:"
                : "Мгновенное переключение без захода в Настройки · 200 Гц = DDIC-разгон 199.7 Гц (OP16 AA688):";
        } else if (softOc == 185) {
            quickSubtitle = expOc
                ? "Мгновенное переключение · 185 Гц = экспериментальный DDIC-разгон 185.5 Гц:"
                : "Мгновенное переключение без захода в Настройки · 185 Гц = DDIC-разгон 185.5 Гц (OP15 AA601 / AD296):";
        } else {
            quickSubtitle = "Мгновенное переключение режима экрана без перезагрузки:";
        }
        card.addView(makeSectionLabel(quickSubtitle, 0));

        List<Integer> opts = RefreshRateTileService.getAllQuickRates(this);

        int[] vals = new int[opts.size()];
        String[] lbls = new String[opts.size()];
        for (int i = 0; i < opts.size(); i++) {
            int v = opts.get(i).intValue();
            vals[i] = v;
            lbls[i] = (v == 0) ? "Авто" : (v + " Гц");
        }
        int perRow = (vals.length == 6 || vals.length == 9) ? 3 : 4;
        addChipGrid(card, vals, lbls, perRow, mQuickRateButtons, mQuickRateValues, new IntAction() {
            @Override
            public void onSelect(int val) {
                applyQuickRateSetting(val);
            }
        });

        mTvQuickRateState = new TextView(this);
        mTvQuickRateState.setTextColor(TEXT_MUTED);
        mTvQuickRateState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        slp.topMargin = dp(8);
        mTvQuickRateState.setLayoutParams(slp);
        card.addView(mTvQuickRateState);

        if (softOc > 0) {
            LinearLayout fixBox = new LinearLayout(this);
            fixBox.setOrientation(LinearLayout.VERTICAL);
            fixBox.setBackground(roundedBox(0xFF0E1420, BORDER_CARD, 10));
            fixBox.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            flp.topMargin = dp(10);
            fixBox.setLayoutParams(flp);

            LinearLayout fixRow = new LinearLayout(this);
            fixRow.setOrientation(LinearLayout.HORIZONTAL);
            fixRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView fixTitle = new TextView(this);
            fixTitle.setText("✨ Фикс плавности " + softOc + " Гц (RAM)");
            fixTitle.setTextColor(TEXT_MAIN);
            fixTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            fixTitle.setTypeface(Typeface.DEFAULT_BOLD);
            fixTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            mSwSfVsyncFix = new Switch(this);
            mUpdatingSfFixUi = true;
            mSwSfVsyncFix.setChecked(SfVsyncPatcher.isEnabled(this));
            mUpdatingSfFixUi = false;
            mSwSfVsyncFix.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    if (mUpdatingSfFixUi) {
                        return;
                    }
                    toggleSfVsyncFix(isChecked);
                }
            });

            fixRow.addView(fixTitle);
            fixRow.addView(mSwSfVsyncFix);
            fixBox.addView(fixRow);

            mTvSfVsyncStatus = new TextView(this);
            mTvSfVsyncStatus.setText("Проверяю SurfaceFlinger VSyncPredictor...");
            mTvSfVsyncStatus.setTextColor(TEXT_MUTED);
            mTvSfVsyncStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            stLp.topMargin = dp(4);
            mTvSfVsyncStatus.setLayoutParams(stLp);
            fixBox.addView(mTvSfVsyncStatus);

            TextView fixDesc = new TextView(this);
            String sawRange = (softOc == 200) ? "5.01 ↔ 5.39 мс" : "5.39 ↔ 6.04 мс";
            fixDesc.setText("Убирает микроподёргивания на медленном скролле и пилу " + sawRange + ". Работает в RAM без прошивки и перезагрузки (автозапуск KSU service.d).");
            fixDesc.setTextColor(TEXT_MUTED);
            fixDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            dlp.topMargin = dp(4);
            fixDesc.setLayoutParams(dlp);
            fixBox.addView(fixDesc);

            card.addView(fixBox);
        }

        if (getMaxSupportedDrmHz() >= 165) {
            LinearLayout ltpoBox = new LinearLayout(this);
            ltpoBox.setOrientation(LinearLayout.VERTICAL);
            ltpoBox.setBackground(roundedBox(0xFF0E1420, BORDER_CARD, 10));
            ltpoBox.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            llp.topMargin = dp(10);
            ltpoBox.setLayoutParams(llp);

            LinearLayout ltpoRow = new LinearLayout(this);
            ltpoRow.setOrientation(LinearLayout.HORIZONTAL);
            ltpoRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView ltpoTitle = new TextView(this);
            ltpoTitle.setText("🔋 LTPO 165 → 1 Гц (ADFR XML)");
            ltpoTitle.setTextColor(TEXT_MAIN);
            ltpoTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            ltpoTitle.setTypeface(Typeface.DEFAULT_BOLD);
            ltpoTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            mSwLtpo165 = new Switch(this);
            mSwLtpo165.setEnabled(false);
            mSwLtpo165.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    if (mUpdatingLtpo165Ui) {
                        return;
                    }
                    toggleLtpo165(isChecked);
                }
            });

            ltpoRow.addView(ltpoTitle);
            ltpoRow.addView(mSwLtpo165);
            ltpoBox.addView(ltpoRow);

            mTvLtpo165Status = new TextView(this);
            mTvLtpo165Status.setText("Проверяю таблицу ADFR 165 Гц...");
            mTvLtpo165Status.setTextColor(TEXT_MUTED);
            mTvLtpo165Status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            stLp.topMargin = dp(4);
            mTvLtpo165Status.setLayoutParams(stLp);
            ltpoBox.addView(mTvLtpo165Status);

            TextView ltpoDesc = new TextView(this);
            ltpoDesc.setText("Для OnePlus 15: разрешает аппаратному LTPO опускать частоту в режиме 165 Гц до 1 Гц (вместо 33 Гц) через безопасный post-fs-data.d патч XML. Требуется перезагрузка.");
            ltpoDesc.setTextColor(TEXT_MUTED);
            ltpoDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            dlp.topMargin = dp(4);
            ltpoDesc.setLayoutParams(dlp);
            ltpoBox.addView(ltpoDesc);

            card.addView(ltpoBox);
        }

        if (getMaxSupportedDrmHz() >= 144) {
            LinearLayout ltpo144Box = new LinearLayout(this);
            ltpo144Box.setOrientation(LinearLayout.VERTICAL);
            ltpo144Box.setBackground(roundedBox(0xFF0E1420, BORDER_CARD, 10));
            ltpo144Box.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams l144Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            l144Lp.topMargin = dp(10);
            ltpo144Box.setLayoutParams(l144Lp);

            LinearLayout ltpo144Row = new LinearLayout(this);
            ltpo144Row.setOrientation(LinearLayout.HORIZONTAL);
            ltpo144Row.setGravity(Gravity.CENTER_VERTICAL);

            TextView ltpo144Title = new TextView(this);
            ltpo144Title.setText(getMaxSupportedDrmHz() >= 165
                ? "🔋 Авто-LTPO в простое (144 / сток 165 → 1 Гц)"
                : "🔋 LTPO 144 → 1 Гц (авто в простое)");
            ltpo144Title.setTextColor(TEXT_MAIN);
            ltpo144Title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            ltpo144Title.setTypeface(Typeface.DEFAULT_BOLD);
            ltpo144Title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            mSwLtpo144 = new Switch(this);
            mUpdatingLtpo144Ui = true;
            mSwLtpo144.setChecked(mLtpo144Idle);
            mUpdatingLtpo144Ui = false;
            mSwLtpo144.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    if (mUpdatingLtpo144Ui) {
                        return;
                    }
                    applyLtpo144IdleSetting(isChecked);
                }
            });

            ltpo144Row.addView(ltpo144Title);
            ltpo144Row.addView(mSwLtpo144);
            ltpo144Box.addView(ltpo144Row);

            mTvLtpo144Status = new TextView(this);
            mTvLtpo144Status.setTextColor(0xFF86EFAC);
            mTvLtpo144Status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            LinearLayout.LayoutParams st144Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            st144Lp.topMargin = dp(4);
            mTvLtpo144Status.setLayoutParams(st144Lp);
            ltpo144Box.addView(mTvLtpo144Status);

            TextView ltpo144Desc = new TextView(this);
            ltpo144Desc.setText(getMaxSupportedDrmHz() >= 165
                ? "Через 1.5–2 сек после отпускания пальца (PointerEventListener) переводит 144 Гц и стоковый 165 Гц (если не включён патч ADFR XML) в нативный LTPO 1–120 Гц (до 1 Гц), а при касании возвращает частоту за <1 мс. На 165 Гц с ADFR XML, на 185 Гц OC, в играх и UfoHzTest не мешает. Без ребута."
                : "В заводском DTBO у 144 Гц нет таблицы ADFR. Через 1.5 сек после отпускания пальца переводит экран в штатный LTPO 1–120 Гц (до 1 Гц), а при касании мгновенно возвращает 144 Гц. В играх и UfoHzTest отключается автоматически. Без ребута.");
            ltpo144Desc.setTextColor(TEXT_MUTED);
            ltpo144Desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
            LinearLayout.LayoutParams d144Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            d144Lp.topMargin = dp(4);
            ltpo144Desc.setLayoutParams(d144Lp);
            ltpo144Box.addView(ltpo144Desc);

            card.addView(ltpo144Box);
        }

        // Eco Render Mode toggle (ON by default): keeps stock ColorOS OTI + adaptive min_refresh_rate=0 in everyday apps
        LinearLayout ecoBox = new LinearLayout(this);
        ecoBox.setOrientation(LinearLayout.VERTICAL);
        ecoBox.setBackground(roundedBox(0xFF0E1420, BORDER_CARD, 10));
        ecoBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams ecoLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        ecoLp.topMargin = dp(10);
        ecoBox.setLayoutParams(ecoLp);

        LinearLayout ecoRow = new LinearLayout(this);
        ecoRow.setOrientation(LinearLayout.HORIZONTAL);
        ecoRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView ecoTitle = new TextView(this);
        ecoTitle.setText("🌿 Энергоэффективный рендер (OTI + адапт. min)");
        ecoTitle.setTextColor(TEXT_MAIN);
        ecoTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        ecoTitle.setTypeface(Typeface.DEFAULT_BOLD);
        ecoTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mSwEcoRender = new Switch(this);
        mUpdatingEcoUi = true;
        mSwEcoRender.setChecked(mEcoRenderMode);
        mUpdatingEcoUi = false;
        mSwEcoRender.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (mUpdatingEcoUi) {
                    return;
                }
                applyEcoRenderSetting(isChecked);
            }
        });

        ecoRow.addView(ecoTitle);
        ecoRow.addView(mSwEcoRender);
        ecoBox.addView(ecoRow);

        mTvEcoRenderStatus = new TextView(this);
        mTvEcoRenderStatus.setTextColor(0xFF86EFAC);
        mTvEcoRenderStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams ecoStLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        ecoStLp.topMargin = dp(4);
        mTvEcoRenderStatus.setLayoutParams(ecoStLp);
        ecoBox.addView(mTvEcoRenderStatus);

        TextView ecoDesc = new TextView(this);
        ecoDesc.setText("Рекомендуется: в обычных приложениях (Telegram, браузер, чтение) оставляет штатный OTI и min=0, снижая нагрев и расход батареи. В играх, UfoHzTest и при DDIC-разгоне (185/200 Гц) автоматически включает полную фиксацию. Без ребута.");
        ecoDesc.setTextColor(TEXT_MUTED);
        ecoDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        LinearLayout.LayoutParams ecoDLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        ecoDLp.topMargin = dp(4);
        ecoDesc.setLayoutParams(ecoDLp);
        ecoBox.addView(ecoDesc);

        card.addView(ecoBox);

        // Experimental DDIC OC toggle: ONLY shown on non-whitelisted panel revisions!
        mExpOcBox = new LinearLayout(this);
        mExpOcBox.setOrientation(LinearLayout.VERTICAL);
        mExpOcBox.setBackground(roundedBox(0xFF171324, 0xFFD97706, 10));
        mExpOcBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        expLp.topMargin = dp(10);
        mExpOcBox.setLayoutParams(expLp);
        mExpOcBox.setVisibility(View.GONE);

        LinearLayout expRow = new LinearLayout(this);
        expRow.setOrientation(LinearLayout.HORIZONTAL);
        expRow.setGravity(Gravity.CENTER_VERTICAL);

        mTvExpOcTitle = new TextView(this);
        mTvExpOcTitle.setText("🧪 Экспериментальный DDIC-разгон");
        mTvExpOcTitle.setTextColor(0xFFFDE68A);
        mTvExpOcTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mTvExpOcTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mTvExpOcTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mSwExpOc = new Switch(this);
        mUpdatingExpOcUi = true;
        mSwExpOc.setChecked(mExpOcEnabled);
        mUpdatingExpOcUi = false;
        mSwExpOc.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (mUpdatingExpOcUi) {
                    return;
                }
                applyExpDdicOcSetting(isChecked);
            }
        });

        expRow.addView(mTvExpOcTitle);
        expRow.addView(mSwExpOc);
        mExpOcBox.addView(expRow);

        mTvExpOcStatus = new TextView(this);
        mTvExpOcStatus.setTextColor(TEXT_MUTED);
        mTvExpOcStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams expStLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        expStLp.topMargin = dp(4);
        mTvExpOcStatus.setLayoutParams(expStLp);
        mExpOcBox.addView(mTvExpOcStatus);

        mTvExpOcDesc = new TextView(this);
        mTvExpOcDesc.setText("Отображается только для ревизий панелей вне проверенного списка. Перед записью модуль строго проверяет сигнатуру DDIC (0x0A, 0x60, Page 0x22) и сохраняет заводские байты вашей матрицы — при несовпадении запись отменяется без риска.");
        mTvExpOcDesc.setTextColor(TEXT_MUTED);
        mTvExpOcDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        LinearLayout.LayoutParams expDLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        expDLp.topMargin = dp(4);
        mTvExpOcDesc.setLayoutParams(expDLp);
        mExpOcBox.addView(mTvExpOcDesc);

        card.addView(mExpOcBox);

        // Quick Settings Tile section (status bar shade shortcut)
        card.addView(makeSectionLabel("Плитка «Частота Гц» в шторке (тап — смена, удержание — окно выбора):", 10));
        int[] qsVals = new int[]{RefreshRateTileService.TAP_MODE_CYCLE, RefreshRateTileService.TAP_MODE_PICKER};
        String[] qsLbls = new String[]{"Цикл по тапу", "Окно по тапу"};
        addChipGrid(card, qsVals, qsLbls, 2, mQsModeButtons, mQsModeValues, new IntAction() {
            @Override
            public void onSelect(int val) {
                mQsTapMode = val;
                RefreshRateTileService.setTapMode(SettingsActivity.this, val);
                renderQuickRateUi();
                Toast.makeText(
                    SettingsActivity.this,
                    val == RefreshRateTileService.TAP_MODE_CYCLE
                        ? "Плитка: смена частоты по тапу, выбор по удержанию"
                        : "Плитка: всплывающее окно выбора по тапу",
                    Toast.LENGTH_SHORT
                ).show();
            }
        });

        card.addView(makeSectionLabel("Частоты в цикле при тапе по плитке (минимум 2):", 8));
        addChipGrid(card, vals, lbls, perRow, mQsCycleButtons, mQsCycleValues, new IntAction() {
            @Override
            public void onSelect(int val) {
                Integer key = Integer.valueOf(val);
                if (mQsCycleSet.contains(key)) {
                    if (mQsCycleSet.size() <= 2) {
                        Toast.makeText(SettingsActivity.this, "В цикле должно остаться минимум 2 режима", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    mQsCycleSet.remove(key);
                } else {
                    mQsCycleSet.add(key);
                }
                RefreshRateTileService.saveSelectedCycleSet(SettingsActivity.this, mQsCycleSet);
                renderQuickRateUi();
            }
        });

        Button btnAddTile = makeButton("📌 Добавить плитку «Частота Гц» в шторку", BTN_DARK);
        btnAddTile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestAddQsTile();
            }
        });
        card.addView(btnAddTile);
        return card;
    }

    private void requestAddQsTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                StatusBarManager sbm = (StatusBarManager) getSystemService(Context.STATUS_BAR_SERVICE);
                if (sbm != null) {
                    sbm.requestAddTileService(
                        new ComponentName(this, RefreshRateTileService.class),
                        getString(R.string.qs_tile_label),
                        Icon.createWithResource(this, R.drawable.ic_qs_hz),
                        getMainExecutor(),
                        new java.util.function.Consumer<Integer>() {
                            @Override
                            public void accept(Integer result) {
                                int r = (result != null) ? result.intValue() : -1;
                                if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                                    Toast.makeText(SettingsActivity.this, "✓ Плитка «Частота Гц» добавлена в шторку!", Toast.LENGTH_SHORT).show();
                                    RefreshRateTileService.requestTileRefresh(SettingsActivity.this);
                                } else if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                    Toast.makeText(SettingsActivity.this, "Плитка «Частота Гц» уже есть в шторке", Toast.LENGTH_SHORT).show();
                                    RefreshRateTileService.requestTileRefresh(SettingsActivity.this);
                                } else if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                                    Toast.makeText(SettingsActivity.this, "Добавление отменено — плитку можно добавить вручную в редакторе шторки", Toast.LENGTH_SHORT).show();
                                } else {
                                    Toast.makeText(SettingsActivity.this, "Откройте шторку → Изменить плитки → добавьте «Частота Гц»", Toast.LENGTH_LONG).show();
                                }
                            }
                        }
                    );
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        Toast.makeText(this, "Откройте шторку → Изменить плитки → перетащите «Частота Гц»", Toast.LENGTH_LONG).show();
    }

    private void renderQuickRateUi() {
        int softOc = mSoftOcHz;
        for (int i = 0; i < mQuickRateButtons.size(); i++) {
            int val = mQuickRateValues.get(i).intValue();
            boolean sel = (val == mQuickRateHz);
            boolean isOc = (softOc > 0 && val == softOc);
            int bg = sel ? (isOc ? ACCENT_RED : ACCENT_BLUE) : BTN_DARK;
            int border = sel ? (isOc ? 0xFFFB7185 : 0xFF60A5FA) : (isOc ? 0xFF7F1D1D : BORDER_CARD);
            Button b = mQuickRateButtons.get(i);
            b.setBackground(roundedBox(bg, border, 9));
            b.setTextColor(sel ? Color.WHITE : (isOc ? 0xFFFCA5A5 : TEXT_MAIN));
        }
        styleChips(mQsModeButtons, mQsModeValues, mQsTapMode, true, ACCENT_BLUE, 0xFF60A5FA);
        boolean cycleActive = (mQsTapMode == RefreshRateTileService.TAP_MODE_CYCLE);
        for (int i = 0; i < mQsCycleButtons.size(); i++) {
            int val = mQsCycleValues.get(i).intValue();
            boolean inCycle = mQsCycleSet.contains(Integer.valueOf(val));
            boolean isOc = (softOc > 0 && val == softOc);
            int bg = inCycle ? (isOc ? ACCENT_RED : ACCENT_GREEN) : BTN_DARK;
            int border = inCycle ? (isOc ? 0xFFFB7185 : 0xFF4ADE80) : BORDER_CARD;
            Button b = mQsCycleButtons.get(i);
            b.setEnabled(cycleActive);
            b.setAlpha(cycleActive ? 1.0f : 0.42f);
            b.setBackground(roundedBox(bg, border, 9));
            b.setTextColor(inCycle ? Color.WHITE : TEXT_MUTED);
        }
        if (mTvQuickRateState != null) {
            boolean expOc = isExperimentalOcActiveUi();
            if (softOc == 200 && mQuickRateHz == 200) {
                mTvQuickRateState.setTextColor(0xFFFCA5A5);
                mTvQuickRateState.setText(
                    expOc
                        ? "Активен эксперим. разгон DDIC 200 Гц (199.7 Гц · база DRM 185 Гц)."
                        : "Активен разгон DDIC 200 Гц (199.7 Гц · панель OP16 AA688 · база DRM 185 Гц)."
                );
            } else if (softOc == 185 && mQuickRateHz == 185) {
                mTvQuickRateState.setTextColor(0xFFFCA5A5);
                mTvQuickRateState.setText(
                    expOc
                        ? "Активен эксперим. разгон DDIC 185 Гц (185.5 Гц · база DRM 165 Гц)."
                        : "Активен разгон DDIC 185 Гц (185.5 Гц · панель OP15 AA601 / AD296 · база DRM 165 Гц)."
                );
            } else if (mQuickRateHz == 0) {
                mTvQuickRateState.setTextColor(0xFF86EFAC);
                mTvQuickRateState.setText("Активен «Автовыбор» (настраивается карточкой ниже · LTPO 1 Гц).");
            } else if (mQuickRateHz == 120) {
                mTvQuickRateState.setTextColor(0xFF93C5FD);
                mTvQuickRateState.setText("Активно 120 Гц (штатный режим + полный LTPO 1–120 Гц).");
            } else if (mQuickRateHz == 60 || mQuickRateHz == 90) {
                mTvQuickRateState.setTextColor(TEXT_MUTED);
                mTvQuickRateState.setText("Активно " + mQuickRateHz + " Гц (базовый режим · LTPO 1 Гц).");
            } else if (mQuickRateHz == 144) {
                mTvQuickRateState.setTextColor(0xFF86EFAC);
                mTvQuickRateState.setText(
                    mLtpo144Idle
                        ? "Активно 144 Гц + авто-LTPO 1 Гц в простое (в играх и тестах держит 144 Гц)."
                        : "Активно 144 Гц (постоянные 144 Гц без снижения в простое)."
                );
            } else if (softOc == 185 && mQuickRateHz == 165) {
                mTvQuickRateState.setTextColor(0xFF93C5FD);
                mTvQuickRateState.setText("Активно 165 Гц (постоянная разблокированная · аппаратный LTPO 1–165 Гц).");
            } else {
                mTvQuickRateState.setTextColor(0xFF93C5FD);
                mTvQuickRateState.setText("Активно " + mQuickRateHz + " Гц (постоянная разблокированная частота).");
            }
        }
        if (mSwLtpo144 != null) {
            mUpdatingLtpo144Ui = true;
            mSwLtpo144.setChecked(mLtpo144Idle);
            mUpdatingLtpo144Ui = false;
        }
        if (mTvLtpo144Status != null) {
            if (mLtpo144Idle) {
                mTvLtpo144Status.setTextColor(0xFF86EFAC);
                if (getMaxSupportedDrmHz() >= 165) {
                    mTvLtpo144Status.setText(mAdfr165Native1Hz
                        ? "✓ АКТИВЕН (144 Гц ↔ 1 Гц · на 165 Гц работает прямой аппаратный 1 Гц)"
                        : "✓ АКТИВЕН (144 и сток 165 Гц → 120 → 1 Гц в простое · пауза в играх)");
                } else {
                    mTvLtpo144Status.setText("✓ АКТИВЕН (144 Гц при касании ↔ 1 Гц в простое · пауза в играх)");
                }
            } else {
                mTvLtpo144Status.setTextColor(TEXT_MUTED);
                mTvLtpo144Status.setText("Выкл (без авто-сброса 144/165 Гц в 120 Гц в простое)");
            }
        }
        if (mSwEcoRender != null) {
            mUpdatingEcoUi = true;
            mSwEcoRender.setChecked(mEcoRenderMode);
            mUpdatingEcoUi = false;
        }
        if (mTvEcoRenderStatus != null) {
            if (mEcoRenderMode) {
                mTvEcoRenderStatus.setTextColor(0xFF86EFAC);
                mTvEcoRenderStatus.setText("✓ АКТИВЕН (штатный OTI + min=0 в обычных приложениях · фикс в играх/UFO)");
            } else {
                mTvEcoRenderStatus.setTextColor(0xFFFDE047);
                mTvEcoRenderStatus.setText("Жёсткий лок (min=peak и пауза OTI везде · повышенный расход и нагрев)");
            }
        }
    }

    private void applyEcoRenderSetting(final boolean enabled) {
        mEcoRenderMode = enabled;
        renderQuickRateUi();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = writeGlobalInt(RefreshRateUnlockHook.KEY_ECO_RENDER_MODE, enabled ? 1 : 0);
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            Toast.makeText(
                                SettingsActivity.this,
                                enabled
                                    ? "✓ Энергоэффективный рендер включён (меньше нагрев и расход, без ребута)"
                                    : "Включён жёсткий лок min=peak (повышенный расход батареи)",
                                Toast.LENGTH_SHORT
                            ).show();
                            refreshDeviceInfo();
                        } else {
                            syncAllPolicyUiFromSettings();
                            Toast.makeText(SettingsActivity.this, "Нужен Root (su), чтобы сохранить настройку", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "OP16EcoCfg").start();
    }

    private void applyQuickRateSetting(final int hz) {
        mQuickRateHz = hz;
        renderQuickRateUi();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = RefreshRateTileService.applyRateSync(SettingsActivity.this, hz);
                if (ok) {
                    try {
                        Thread.sleep(200L);
                    } catch (InterruptedException ignored) {
                    }
                }
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            boolean isOc = (mSoftOcHz > 0 && hz == mSoftOcHz);
                            String msg = (hz == 0)
                                ? "Выбран режим «Автовыбор»"
                                : (isOc
                                    ? ("Включён разгон DDIC " + hz + " Гц (" + RefreshRateTileService.getSoftOcRealHzText(hz) + ")")
                                    : ("Включена частота " + hz + " Гц"));
                            Toast.makeText(SettingsActivity.this, msg, Toast.LENGTH_SHORT).show();
                            RefreshRateTileService.requestTileRefresh(SettingsActivity.this);
                            refreshDeviceInfo();
                            if (mSoftOcHz > 0) {
                                refreshSfVsyncStatus(true);
                            }
                        } else {
                            syncAllPolicyUiFromSettings();
                            Toast.makeText(SettingsActivity.this, "Нужен Root (su) для смены частоты экрана", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "OP16HzQuickRate").start();
    }

    private void renderSfVsyncResult(SfVsyncPatcher.Result res) {
        if (mTvSfVsyncStatus == null || res == null) {
            return;
        }
        boolean ocNow = SfVsyncPatcher.isOcConfigured(this);
        boolean enabledPref = SfVsyncPatcher.isEnabled(this);
        switch (res.state) {
            case PATCHED:
                mTvSfVsyncStatus.setTextColor(0xFF86EFAC);
                mTvSfVsyncStatus.setText(
                    res.bootServiceInstalled
                        ? "✓ АКТИВЕН в RAM (±0.00 мс · автозапуск KSU service.d ✓)"
                        : "✓ АКТИВЕН в RAM (±0.00 мс · без автозапуска)"
                );
                break;
            case PARTIAL:
                mTvSfVsyncStatus.setTextColor(0xFFFDE047);
                mTvSfVsyncStatus.setText("Частично применён — переключите тумблер для обновления патча");
                break;
            case STOCK:
                if (enabledPref && !ocNow) {
                    mTvSfVsyncStatus.setTextColor(0xFF93C5FD);
                    int baseHz = (mSoftOcHz == 200) ? 185 : 165;
                    mTvSfVsyncStatus.setText("✓ Готов (на 60–" + baseHz + " Гц чистый сток SF · сам включится на " + mSoftOcHz + " Гц)");
                } else {
                    mTvSfVsyncStatus.setTextColor(TEXT_MUTED);
                    mTvSfVsyncStatus.setText("Выключен (сток SurfaceFlinger VSyncPredictor)");
                }
                break;
            case UNSUPPORTED:
                mTvSfVsyncStatus.setTextColor(0xFFFCA5A5);
                mTvSfVsyncStatus.setText("Сборка SurfaceFlinger не распознана (безопасно пропущено)");
                break;
            case NO_ROOT:
                mTvSfVsyncStatus.setTextColor(0xFFFCA5A5);
                mTvSfVsyncStatus.setText("Нужен Root (su) для RAM-патча SurfaceFlinger");
                break;
            default:
                mTvSfVsyncStatus.setTextColor(0xFFFCA5A5);
                mTvSfVsyncStatus.setText("Ошибка проверки патча: " + res.raw);
                break;
        }
    }

    private void refreshSfVsyncStatus(final boolean autoSyncIfNeeded) {
        final int softOc = mSoftOcHz;
        if (softOc <= 0 || mSfFixBusy) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                SfVsyncPatcher.Result res = SfVsyncPatcher.queryStatus(SettingsActivity.this);
                boolean ocNow = SfVsyncPatcher.isOcConfigured(SettingsActivity.this);
                boolean wantPatched = autoSyncIfNeeded && SfVsyncPatcher.isEnabled(SettingsActivity.this) && ocNow;
                if (wantPatched) {
                    if (res.state == SfVsyncPatcher.State.STOCK
                        || res.state == SfVsyncPatcher.State.PARTIAL
                        || (res.state == SfVsyncPatcher.State.PATCHED && !res.bootServiceInstalled)) {
                        res = SfVsyncPatcher.applyPatch(SettingsActivity.this, true);
                    }
                } else if (autoSyncIfNeeded && (res.state == SfVsyncPatcher.State.PATCHED || res.state == SfVsyncPatcher.State.PARTIAL)) {
                    // Auto-revert SurfaceFlinger back to 100% stock when not using 185/200 Hz DDIC OC!
                    res = SfVsyncPatcher.revertPatch(SettingsActivity.this, false);
                }
                final SfVsyncPatcher.Result finalRes = res;
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        renderSfVsyncResult(finalRes);
                        if (mSwSfVsyncFix != null) {
                            mUpdatingSfFixUi = true;
                            mSwSfVsyncFix.setChecked(SfVsyncPatcher.isEnabled(SettingsActivity.this));
                            mUpdatingSfFixUi = false;
                        }
                    }
                });
            }
        }, "OP16SfStatus").start();
    }

    private void toggleSfVsyncFix(final boolean enable) {
        if (mSfFixBusy) {
            return;
        }
        mSfFixBusy = true;
        if (mSwSfVsyncFix != null) {
            mSwSfVsyncFix.setEnabled(false);
        }
        final boolean ocNow = SfVsyncPatcher.isOcConfigured(this);
        if (mTvSfVsyncStatus != null) {
            mTvSfVsyncStatus.setTextColor(0xFF93C5FD);
            mTvSfVsyncStatus.setText(
                enable
                    ? (ocNow ? "Применяю RAM-патч SurfaceFlinger..." : "Включаю авто-фикс для режима " + mSoftOcHz + " Гц...")
                    : "Возвращаю стоковый SurfaceFlinger..."
            );
        }
        SfVsyncPatcher.setEnabled(this, enable);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final SfVsyncPatcher.Result res;
                if (enable) {
                    res = ocNow
                        ? SfVsyncPatcher.applyPatch(SettingsActivity.this, true)
                        : SfVsyncPatcher.queryStatus(SettingsActivity.this);
                } else {
                    res = SfVsyncPatcher.revertPatch(SettingsActivity.this, true);
                }
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        mSfFixBusy = false;
                        if (mSwSfVsyncFix != null) {
                            mSwSfVsyncFix.setEnabled(true);
                        }
                        renderSfVsyncResult(res);
                        if (enable && ocNow && res.state == SfVsyncPatcher.State.PATCHED) {
                            Toast.makeText(
                                SettingsActivity.this,
                                "✓ Фикс плавности " + mSoftOcHz + " Гц применён в RAM (без перезагрузки)!",
                                Toast.LENGTH_SHORT
                            ).show();
                        } else if (enable && !ocNow) {
                            Toast.makeText(
                                SettingsActivity.this,
                                "✓ Включено: активируется автоматически при переходе на " + mSoftOcHz + " Гц (на 60–165 Гц чистый сток)",
                                Toast.LENGTH_LONG
                            ).show();
                        } else if (!enable && res.state == SfVsyncPatcher.State.STOCK) {
                            Toast.makeText(
                                SettingsActivity.this,
                                "✓ SurfaceFlinger возвращён к стоку",
                                Toast.LENGTH_SHORT
                            ).show();
                        } else if (enable && ocNow && res.state != SfVsyncPatcher.State.PATCHED) {
                            SfVsyncPatcher.setEnabled(SettingsActivity.this, false);
                            if (mSwSfVsyncFix != null) {
                                mUpdatingSfFixUi = true;
                                mSwSfVsyncFix.setChecked(false);
                                mUpdatingSfFixUi = false;
                            }
                            Toast.makeText(
                                SettingsActivity.this,
                                "Не удалось применить RAM-патч (нужен Root / совместимая сборка)",
                                Toast.LENGTH_LONG
                            ).show();
                        }
                        refreshDeviceInfo();
                    }
                });
            }
        }, "OP16SfToggle").start();
    }

    private void renderLtpo165Status(Ltpo165Patcher.Status st) {
        if (mTvLtpo165Status == null || st == null) {
            return;
        }
        mUpdatingLtpo165Ui = true;
        try {
            switch (st.state) {
                case STOCK_ALREADY_1HZ:
                    mTvLtpo165Status.setTextColor(0xFF86EFAC);
                    mTvLtpo165Status.setText("✓ Уже включено с завода (" + st.currentValue + " · до 1 Гц)");
                    if (mSwLtpo165 != null) {
                        mSwLtpo165.setChecked(true);
                        mSwLtpo165.setEnabled(false);
                        mSwLtpo165.setAlpha(0.55f);
                    }
                    break;
                case ACTIVE_MOUNTED:
                    mTvLtpo165Status.setTextColor(0xFF86EFAC);
                    mTvLtpo165Status.setText("✓ АКТИВЕН (" + st.currentValue + " · смонтирован)");
                    if (mSwLtpo165 != null) {
                        mSwLtpo165.setChecked(true);
                        mSwLtpo165.setEnabled(true);
                        mSwLtpo165.setAlpha(1.0f);
                    }
                    break;
                case INSTALLED_NEED_REBOOT:
                    mTvLtpo165Status.setTextColor(0xFFFDE047);
                    mTvLtpo165Status.setText("✓ Патч установлен (" + st.targetValue + ") — перезагрузите устройство");
                    if (mSwLtpo165 != null) {
                        mSwLtpo165.setChecked(true);
                        mSwLtpo165.setEnabled(true);
                        mSwLtpo165.setAlpha(1.0f);
                    }
                    break;
                case STOCK_CAPPED:
                    mTvLtpo165Status.setTextColor(TEXT_MUTED);
                    mTvLtpo165Status.setText("Выкл · сток: [" + st.currentValue + "] → можно открыть до 1 Гц");
                    if (mSwLtpo165 != null) {
                        mSwLtpo165.setChecked(false);
                        mSwLtpo165.setEnabled(true);
                        mSwLtpo165.setAlpha(1.0f);
                    }
                    break;
                case NO_ROOT:
                    mTvLtpo165Status.setTextColor(0xFFFCA5A5);
                    mTvLtpo165Status.setText("Нужен Root (su) для проверки/патча ADFR XML");
                    if (mSwLtpo165 != null) {
                        mSwLtpo165.setChecked(false);
                        mSwLtpo165.setEnabled(false);
                        mSwLtpo165.setAlpha(0.45f);
                    }
                    break;
                case UNSUPPORTED:
                    mTvLtpo165Status.setTextColor(TEXT_MUTED);
                    mTvLtpo165Status.setText("Не применимо для этой прошивки (" + st.detail + ")");
                    if (mSwLtpo165 != null) {
                        mSwLtpo165.setChecked(false);
                        mSwLtpo165.setEnabled(false);
                        mSwLtpo165.setAlpha(0.45f);
                    }
                    break;
                default:
                    mTvLtpo165Status.setTextColor(0xFFFCA5A5);
                    mTvLtpo165Status.setText("Ошибка ADFR XML: " + st.detail);
                    if (mSwLtpo165 != null) {
                        mSwLtpo165.setEnabled(true);
                        mSwLtpo165.setAlpha(1.0f);
                    }
                    break;
            }
        } finally {
            mUpdatingLtpo165Ui = false;
        }
    }

    private void refreshLtpo165Status() {
        if (mTvLtpo165Status == null || mLtpo165Busy) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Ltpo165Patcher.Status st = Ltpo165Patcher.queryStatus();
                final boolean native1Hz = (st.state == Ltpo165Patcher.State.STOCK_ALREADY_1HZ
                    || st.state == Ltpo165Patcher.State.ACTIVE_MOUNTED);
                if (st.state == Ltpo165Patcher.State.STOCK_ALREADY_1HZ
                    || st.state == Ltpo165Patcher.State.ACTIVE_MOUNTED
                    || st.state == Ltpo165Patcher.State.STOCK_CAPPED
                    || st.state == Ltpo165Patcher.State.INSTALLED_NEED_REBOOT) {
                    int want = native1Hz ? 1 : 0;
                    int cur = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_ADFR_165_1HZ, -1);
                    if (cur != want) {
                        writeGlobalInt(RefreshRateUnlockHook.KEY_ADFR_165_1HZ, want);
                    }
                }
                mAdfr165Native1Hz = native1Hz;
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        renderLtpo165Status(st);
                        renderQuickRateUi();
                    }
                });
            }
        }, "OP16LtpoStatus").start();
    }

    private void toggleLtpo165(final boolean enable) {
        if (mLtpo165Busy) {
            return;
        }
        mLtpo165Busy = true;
        if (mSwLtpo165 != null) {
            mSwLtpo165.setEnabled(false);
        }
        if (mTvLtpo165Status != null) {
            mTvLtpo165Status.setTextColor(0xFF93C5FD);
            mTvLtpo165Status.setText(enable ? "Устанавливаю post-fs-data.d патч ADFR XML..." : "Удаляю патч ADFR XML...");
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Ltpo165Patcher.Status st = enable
                    ? Ltpo165Patcher.enablePatch(SettingsActivity.this)
                    : Ltpo165Patcher.disablePatch();
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        mLtpo165Busy = false;
                        renderLtpo165Status(st);
                        if (enable && st.isEnabledOrPending()) {
                            Toast.makeText(
                                SettingsActivity.this,
                                "✓ Патч LTPO 165 → 1 Гц установлен! Перезагрузите телефон для активации.",
                                Toast.LENGTH_LONG
                            ).show();
                        } else if (!enable && (st.state == Ltpo165Patcher.State.STOCK_CAPPED || st.state == Ltpo165Patcher.State.STOCK_ALREADY_1HZ)) {
                            Toast.makeText(
                                SettingsActivity.this,
                                "✓ Патч LTPO 165 → 1 Гц удалён (сток вернётся после перезагрузки)",
                                Toast.LENGTH_SHORT
                            ).show();
                        } else if (enable && st.state != Ltpo165Patcher.State.STOCK_ALREADY_1HZ) {
                            Toast.makeText(
                                SettingsActivity.this,
                                "Не удалось установить патч ADFR XML: " + st.detail,
                                Toast.LENGTH_LONG
                            ).show();
                        }
                        refreshDeviceInfo();
                    }
                });
            }
        }, "OP16LtpoToggle").start();
    }

    private void applyLtpo144IdleSetting(final boolean enabled) {
        mLtpo144Idle = enabled;
        renderQuickRateUi();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = writeGlobalInt(RefreshRateUnlockHook.KEY_LTPO_144_IDLE, enabled ? 1 : 0);
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            Toast.makeText(
                                SettingsActivity.this,
                                enabled
                                    ? "✓ LTPO 144 → 1 Гц в простое включён (без ребута)"
                                    : "LTPO 144 Гц выключен (постоянные 144 Гц)",
                                Toast.LENGTH_SHORT
                            ).show();
                            refreshDeviceInfo();
                        } else {
                            syncAllPolicyUiFromSettings();
                            Toast.makeText(
                                SettingsActivity.this,
                                "Нужен Root (su), чтобы сохранить настройку LTPO 144 Гц",
                                Toast.LENGTH_LONG
                            ).show();
                        }
                    }
                });
            }
        }, "OP16Ltpo144Cfg").start();
    }

    private void updateExperimentalOcBox(PanelInfoHelper.Info info) {
        if (mExpOcBox == null) {
            return;
        }
        boolean show = (info != null && info.hasRoot && !info.isOfficialOcPanel && info.expCandidateOcHz > 0);
        if (!show) {
            mExpOcBox.setVisibility(View.GONE);
            return;
        }
        mExpOcBox.setVisibility(View.VISIBLE);
        String panelLabel = !info.shortPanelName.isEmpty() ? info.shortPanelName : info.panelId;
        if (mTvExpOcTitle != null) {
            mTvExpOcTitle.setText("🧪 Эксперим. DDIC-разгон (" + info.expCandidateOcHz + " Гц · " + panelLabel + ")");
        }
        if (mSwExpOc != null) {
            mUpdatingExpOcUi = true;
            mSwExpOc.setChecked(mExpOcEnabled);
            mUpdatingExpOcUi = false;
        }
        if (mTvExpOcStatus != null) {
            String regTxt = (info.expCandidateOcHz == 200)
                ? ("D8=" + (info.regD8.isEmpty() ? "нет чтения" : ("[" + info.regD8 + "]")))
                : ("D9=" + (info.regD9.isEmpty() ? "нет чтения" : ("[" + info.regD9 + "]")));
            String protoTxt = info.ddicUsesFf5aA5 ? " · DT ff5aa5 ✓" : "";
            if (mExpOcEnabled && info.expSignatureMatches) {
                mTvExpOcStatus.setTextColor(0xFF86EFAC);
                mTvExpOcStatus.setText("✓ ВКЛЮЧЁН · " + regTxt + protoTxt + " совместим! Доступен режим " + info.expCandidateOcHz + " Гц и RAM-фикс.");
            } else if (mExpOcEnabled) {
                mTvExpOcStatus.setTextColor(0xFFFDE047);
                mTvExpOcStatus.setText("⚠️ Включён, но " + regTxt + " не совпал — защита DDIC заблокирует запись. Скопируйте дамп автору.");
            } else if (info.expSignatureMatches) {
                mTvExpOcStatus.setTextColor(0xFF93C5FD);
                mTvExpOcStatus.setText("✓ Сигнатура " + regTxt + protoTxt + " совместима с " + info.expCandidateOcHz + " Гц DDIC OC! Можно включить для теста.");
            } else {
                mTvExpOcStatus.setTextColor(0xFFFDBA74);
                mTvExpOcStatus.setText("⚠️ Сигнатура " + regTxt + " отличается от проверенных (запись в DDIC защищена проверкой префикса).");
            }
        }
    }

    private void applyExpDdicOcSetting(final boolean enabled) {
        mExpOcEnabled = enabled;
        final int prevSoftOc = mSoftOcHz;
        if (mSwExpOc != null) {
            mSwExpOc.setEnabled(false);
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (!enabled && prevSoftOc > 0 && mQuickRateHz == prevSoftOc) {
                    int baseHz = (prevSoftOc == 200) ? 185 : 165;
                    RefreshRateTileService.applyRateSync(SettingsActivity.this, baseHz);
                }
                final boolean ok = writeGlobalInt(RefreshRateUnlockHook.KEY_EXP_DDIC_OC, enabled ? 1 : 0);
                if (ok) {
                    try {
                        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                            .edit()
                            .putBoolean(PanelInfoHelper.PREF_EXP_OC_ENABLED, enabled)
                            .apply();
                    } catch (Throwable ignored) {
                    }
                    RefreshRateTileService.requestTileRefresh(SettingsActivity.this);
                }
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mSwExpOc != null) {
                            mSwExpOc.setEnabled(true);
                        }
                        if (ok) {
                            Toast.makeText(
                                SettingsActivity.this,
                                enabled
                                    ? "✓ Экспериментальный DDIC-разгон включён (для первого запуска сделайте мягкий ребут)"
                                    : "Экспериментальный DDIC-разгон отключён",
                                Toast.LENGTH_LONG
                            ).show();
                            int nextSoftOc = RefreshRateTileService.getSoftOcHz(SettingsActivity.this);
                            if (nextSoftOc != mSoftOcHz && !isFinishing()) {
                                recreate();
                            } else {
                                updateExperimentalOcBox(mLastPanelInfo);
                                refreshDeviceInfo();
                            }
                        } else {
                            syncAllPolicyUiFromSettings();
                            Toast.makeText(
                                SettingsActivity.this,
                                "Нужен Root (su), чтобы переключить экспериментальный DDIC-разгон",
                                Toast.LENGTH_LONG
                            ).show();
                        }
                    }
                });
            }
        }, "OP16ExpOcCfg").start();
    }

    private LinearLayout buildVideoAppCard() {
        LinearLayout card = makeCard("🎬 Видеоплееры (YouTube и др.)");

        card.addView(makeSectionLabel(
            "Умный режим (по умолчанию): полный скролл 120/144/165/185/200 Гц в YouTube, а через 2 сек просмотра видео — фиксация 60 Гц (без прыжков 30↔165 и 30↔120):",
            0
        ));

        mVideoAppButtons.clear();
        mVideoAppValues.clear();
        int[][] rowsVals = new int[][]{
            new int[]{0, -1},
            new int[]{60, 90, 120}
        };
        String[][] rowsLbls = new String[][]{
            new String[]{"Умный (60 Гц видео)", "Всегда макс"},
            new String[]{"60 Гц", "90 Гц", "120 Гц"}
        };
        for (int r = 0; r < rowsVals.length; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            if (r > 0) {
                rlp.topMargin = dp(6);
            }
            row.setLayoutParams(rlp);
            for (int c = 0; c < rowsVals[r].length; c++) {
                final int val = rowsVals[r][c];
                Button chip = new Button(this);
                chip.setText(rowsLbls[r][c]);
                chip.setAllCaps(false);
                chip.setSingleLine(true);
                chip.setTextColor(TEXT_MAIN);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                chip.setTypeface(Typeface.DEFAULT_BOLD);
                chip.setPadding(dp(4), dp(8), dp(4), dp(8));
                chip.setMinimumWidth(0);
                chip.setMinWidth(0);
                chip.setMinimumHeight(dp(36));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (c > 0) {
                    clp.leftMargin = dp(6);
                }
                chip.setLayoutParams(clp);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        applyVideoAppSetting(val);
                    }
                });
                mVideoAppButtons.add(chip);
                mVideoAppValues.add(Integer.valueOf(val));
                row.addView(chip);
            }
            card.addView(row);
        }

        mTvVideoAppState = new TextView(this);
        mTvVideoAppState.setTextColor(TEXT_MUTED);
        mTvVideoAppState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        slp.topMargin = dp(8);
        mTvVideoAppState.setLayoutParams(slp);
        card.addView(mTvVideoAppState);
        return card;
    }

    private LinearLayout buildThermalCard() {
        LinearLayout card = makeCard("🌡️ Термоконтроль частоты");

        mTvThermalHeader = makeSectionLabel("Порог температуры батареи", 0);
        card.addView(mTvThermalHeader);

        int[] trigVals = new int[]{0, 42, 44, 45, 47, 49};
        String[] trigLbls = new String[]{"Штатно", "42 °C", "44 °C", "45 °C", "47 °C", "49 °C"};
        addChipGrid(card, trigVals, trigLbls, 3, mThermalTrigButtons, mThermalTrigValues, new IntAction() {
            @Override
            public void onSelect(int val) {
                applyThermalSetting(val, mThermalCapHz);
            }
        });

        card.addView(makeSectionLabel("Сбрасывать при нагреве до:", 10));

        int maxHz = getMaxSupportedDrmHz();
        int[] capVals;
        int capPerRow;
        if (maxHz >= 185) {
            capVals = new int[]{60, 90, 120, 144, 165, 185};
            capPerRow = 3;
        } else if (maxHz >= 165) {
            capVals = new int[]{60, 90, 120, 144, 165};
            capPerRow = 5;
        } else {
            capVals = new int[]{60, 90, 120, 144};
            capPerRow = 4;
        }
        String[] capLbls = new String[capVals.length];
        for (int i = 0; i < capVals.length; i++) {
            capLbls[i] = capVals[i] + " Гц";
        }
        addChipGrid(card, capVals, capLbls, capPerRow, mThermalCapButtons, mThermalCapValues, new IntAction() {
            @Override
            public void onSelect(int val) {
                applyThermalSetting(mThermalTriggerC, val);
            }
        });

        mTvThermalState = new TextView(this);
        mTvThermalState.setTextColor(TEXT_MUTED);
        mTvThermalState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        slp.topMargin = dp(8);
        mTvThermalState.setLayoutParams(slp);
        card.addView(mTvThermalState);
        return card;
    }

    private LinearLayout buildBatteryCard() {
        LinearLayout card = makeCard("🔋 Частота от уровня заряда");

        mTvBatHeader = makeSectionLabel("Снижать частоту при заряде ниже (отключается на зарядке):", 0);
        card.addView(mTvBatHeader);

        int[] pctVals = new int[]{0, 10, 15, 20, 25, 30};
        String[] pctLbls = new String[]{"Выкл", "≤ 10%", "≤ 15%", "≤ 20%", "≤ 25%", "≤ 30%"};
        addChipGrid(card, pctVals, pctLbls, 3, mBatPctButtons, mBatPctValues, new IntAction() {
            @Override
            public void onSelect(int val) {
                applyBatterySetting(val, mBatCapHz);
            }
        });

        card.addView(makeSectionLabel("Ограничивать частоту до:", 10));

        int maxHz = getMaxSupportedDrmHz();
        int[] capVals;
        int capPerRow;
        if (maxHz >= 185) {
            capVals = new int[]{60, 90, 120, 144, 165, 185};
            capPerRow = 3;
        } else if (maxHz >= 165 && mSoftOcHz == 185) {
            capVals = new int[]{60, 90, 120, 144, 165};
            capPerRow = 5;
        } else {
            capVals = new int[]{60, 90, 120, 144};
            capPerRow = 4;
        }
        String[] capLbls = new String[capVals.length];
        for (int i = 0; i < capVals.length; i++) {
            capLbls[i] = capVals[i] + " Гц";
        }
        addChipGrid(card, capVals, capLbls, capPerRow, mBatCapButtons, mBatCapValues, new IntAction() {
            @Override
            public void onSelect(int val) {
                applyBatterySetting(mBatThresholdPct, val);
            }
        });

        mTvBatState = new TextView(this);
        mTvBatState.setTextColor(TEXT_MUTED);
        mTvBatState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        slp.topMargin = dp(8);
        mTvBatState.setLayoutParams(slp);
        card.addView(mTvBatState);
        return card;
    }

    private LinearLayout buildPowerSaveCard() {
        LinearLayout card = makeCard("⚡ Режим экономии энергии");

        card.addView(makeSectionLabel("Частота экрана при включённом энергосбережении (ColorOS / OxygenOS):", 0));

        int[] psVals;
        String[] psLbls;
        int psPerRow = 3;
        if (mSoftOcHz == 200) {
            psVals = new int[]{0, 60, 90, 120, 144, 165, 185, 200, -1};
            psLbls = new String[]{"Штатно", "60 Гц", "90 Гц", "120 Гц", "144 Гц", "165 Гц", "185 Гц", "200 Гц", "Не снижать"};
        } else if (mSoftOcHz == 185) {
            psVals = new int[]{0, 60, 90, 120, 144, 165, 185, -1};
            psLbls = new String[]{"Штатно", "60 Гц", "90 Гц", "120 Гц", "144 Гц", "165 Гц", "185 Гц", "Не снижать"};
            psPerRow = 4;
        } else {
            psVals = new int[]{0, 60, 90, 120, 144, -1};
            psLbls = new String[]{"Штатно", "60 Гц", "90 Гц", "120 Гц", "144 Гц", "Не снижать"};
        }
        addChipGrid(card, psVals, psLbls, psPerRow, mPowerSaveButtons, mPowerSaveValues, new IntAction() {
            @Override
            public void onSelect(int val) {
                applyPowerSaveSetting(val);
            }
        });

        mTvPowerSaveState = new TextView(this);
        mTvPowerSaveState.setTextColor(TEXT_MUTED);
        mTvPowerSaveState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        slp.topMargin = dp(8);
        mTvPowerSaveState.setLayoutParams(slp);
        card.addView(mTvPowerSaveState);
        return card;
    }

    private void syncAllPolicyUiFromSettings() {
        syncAutoModeUiFromSettings();
        mQsTapMode = RefreshRateTileService.getTapMode(this);
        mQsCycleSet = new HashSet<>(RefreshRateTileService.getSelectedCycleSet(this));
        try {
            int mode = Settings.Secure.getInt(getContentResolver(), "oplus_customize_screen_refresh_rate", 0);
            int choice = Settings.Secure.getInt(getContentResolver(), "choice_mode_rate", 165);
            if (mode == 0) {
                mQuickRateHz = 0;
            } else if (mode == 2) {
                mQuickRateHz = 60;
            } else if (mode == 1) {
                mQuickRateHz = 90;
            } else if (mode == 3) {
                mQuickRateHz = 120;
            } else if (mode == 4) {
                mQuickRateHz = 144;
            } else if (mode == 7) {
                mQuickRateHz = (choice == 185 && mSoftOcHz == 185) ? 185 : 165;
            } else if (mode == 8) {
                if (getMaxSupportedDrmHz() < 180) {
                    mQuickRateHz = (choice == 185 && mSoftOcHz == 185) ? 185 : 165;
                } else {
                    mQuickRateHz = (choice == 200 && mSoftOcHz == 200) ? 200 : 185;
                }
            } else {
                mQuickRateHz = choice;
            }
            mThermalTriggerC = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_THERMAL_TRIGGER_C, 0);
            mThermalCapHz = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_THERMAL_CAP_HZ, 120);
            mBatThresholdPct = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_BATTERY_LEVEL_PCT, 0);
            mBatCapHz = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_BATTERY_CAP_HZ, 60);
            mPowerSaveHz = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_POWERSAVE_HZ, 0);
            mVideoAppHz = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_VIDEO_APP_HZ, 0);
            if (mVideoAppHz != -1 && mVideoAppHz != 0 && mVideoAppHz != 60 && mVideoAppHz != 90 && mVideoAppHz != 120) {
                mVideoAppHz = 0;
            }
            mLtpo144Idle = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_LTPO_144_IDLE, 1) != 0;
            mExpOcEnabled = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_EXP_DDIC_OC, 0) != 0;
            mEcoRenderMode = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_ECO_RENDER_MODE, 1) != 0;
        } catch (Throwable ignored) {
        }
        renderQuickRateUi();
        renderExtraPolicyCards();
        if (mLastPanelInfo != null) {
            updateExperimentalOcBox(mLastPanelInfo);
        }
    }

    private void renderExtraPolicyCards() {
        float liveTempC = 0.0f;
        int livePct = -1;
        boolean liveCharging = false;
        boolean lowPowerOn = false;
        try {
            Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int tenths = bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                if (tenths > 0) {
                    liveTempC = tenths / 10.0f;
                }
                int lv = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int sc = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (lv >= 0 && sc > 0) {
                    livePct = (lv * 100) / sc;
                }
                int plugged = bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                int status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                liveCharging = (plugged != 0) || (status == BatteryManager.BATTERY_STATUS_CHARGING);
            }
            lowPowerOn = Settings.Global.getInt(getContentResolver(), "low_power", 0) == 1
                || Settings.System.getInt(getContentResolver(), "super_powersave_mode_state", 0) == 1;
        } catch (Throwable ignored) {
        }

        // Video App card
        styleChips(mVideoAppButtons, mVideoAppValues, mVideoAppHz, true, ACCENT_GREEN, 0xFF4ADE80);
        if (mTvVideoAppState != null) {
            if (mVideoAppHz == 0) {
                mTvVideoAppState.setTextColor(0xFF86EFAC);
                mTvVideoAppState.setText("Активно: Умный режим — скролл на полных 120/144/165/185/200 Гц, при просмотре видео чёткие 60 Гц (30 Гц / 1 Гц) без прыжков.");
            } else if (mVideoAppHz < 0) {
                mTvVideoAppState.setTextColor(0xFF93C5FD);
                mTvVideoAppState.setText("Сейчас: Всегда макс — видеоплееры не переключаются при просмотре видео.");
            } else if (mVideoAppHz == 120) {
                mTvVideoAppState.setTextColor(0xFF86EFAC);
                mTvVideoAppState.setText("Активно: 120 Гц + LTPO 1–120 Гц (кратно 24/30/60 fps · плавный скролл ленты и без прыжков 30↔165 Гц).");
            } else if (mVideoAppHz == 90) {
                mTvVideoAppState.setTextColor(0xFF93C5FD);
                mTvVideoAppState.setText("Активно: 90 Гц + LTPO 1–90 Гц (кратно 30 fps · баланс плавности и автономности).");
            } else {
                mTvVideoAppState.setTextColor(0xFF86EFAC);
                mTvVideoAppState.setText("Активно: 60 Гц + LTPO 1–60 Гц (кратно 30/60 fps · максимальная экономия заряда в видео).");
            }
        }

        // Thermal card
        if (mTvThermalHeader != null) {
            String tSuffix = (liveTempC > 0.0f)
                ? String.format(Locale.US, " (сейчас %.1f °C):", liveTempC)
                : ":";
            mTvThermalHeader.setText("Порог температуры батареи" + tSuffix);
        }
        styleChips(mThermalTrigButtons, mThermalTrigValues, mThermalTriggerC, true, ACCENT_RED, 0xFFFB7185);
        styleChips(mThermalCapButtons, mThermalCapValues, mThermalCapHz, mThermalTriggerC > 0, ACCENT_BLUE, 0xFF60A5FA);
        if (mTvThermalState != null) {
            if (mThermalTriggerC <= 0) {
                mTvThermalState.setTextColor(TEXT_MUTED);
                mTvThermalState.setText("Сейчас: штатный термоконтроль ColorOS (~40–43 °C → 120/90 Гц).");
            } else {
                float rel = Math.max(35.0f, mThermalTriggerC - 1.5f);
                int emerg = Math.max(50, mThermalTriggerC + 3);
                mTvThermalState.setTextColor(0xFFFCA5A5);
                mTvThermalState.setText(String.format(
                    Locale.US,
                    "Порог %d °C (снятие < %.1f °C) → сброс до %d Гц · аварийка ≥ %d °C.",
                    mThermalTriggerC, rel, mThermalCapHz, emerg
                ));
            }
        }

        // Battery level card
        if (mTvBatHeader != null) {
            String bSuffix = (livePct >= 0)
                ? (" (сейчас " + livePct + "%" + (liveCharging ? " ⚡" : "") + "):")
                : ":";
            mTvBatHeader.setText("Снижать частоту при заряде ниже" + bSuffix);
        }
        styleChips(mBatPctButtons, mBatPctValues, mBatThresholdPct, true, ACCENT_GREEN, 0xFF4ADE80);
        styleChips(mBatCapButtons, mBatCapValues, mBatCapHz, mBatThresholdPct > 0, ACCENT_BLUE, 0xFF60A5FA);
        if (mTvBatState != null) {
            if (mBatThresholdPct <= 0) {
                mTvBatState.setTextColor(TEXT_MUTED);
                mTvBatState.setText("Сейчас: отключено (частота не зависит от % заряда).");
            } else {
                mTvBatState.setTextColor(0xFF86EFAC);
                mTvBatState.setText("При ≤ " + mBatThresholdPct + "% (не на зарядке) → " + mBatCapHz
                    + " Гц + LTPO 1 Гц · снятие при ≥ " + (mBatThresholdPct + 2) + "% или зарядке.");
            }
        }

        // Power Save card
        int softOc = mSoftOcHz;
        for (int i = 0; i < mPowerSaveButtons.size(); i++) {
            int val = mPowerSaveValues.get(i).intValue();
            boolean sel = (val == mPowerSaveHz);
            boolean isOc = (softOc > 0 && val == softOc);
            int bg = sel ? (isOc ? ACCENT_RED : ACCENT_BLUE) : BTN_DARK;
            int border = sel ? (isOc ? 0xFFFB7185 : 0xFF60A5FA) : (isOc ? 0xFF7F1D1D : BORDER_CARD);
            Button b = mPowerSaveButtons.get(i);
            b.setBackground(roundedBox(bg, border, 9));
            b.setTextColor(sel ? Color.WHITE : (isOc ? 0xFFFCA5A5 : TEXT_MAIN));
        }
        if (mTvPowerSaveState != null) {
            String psBadge = lowPowerOn ? "Энергосбережение: ВКЛ · " : "Энергосбережение: выкл · ";
            if (mPowerSaveHz == 0) {
                mTvPowerSaveState.setTextColor(TEXT_MUTED);
                mTvPowerSaveState.setText(psBadge + "штатно ColorOS (60 Гц).");
            } else if (mPowerSaveHz == -1) {
                mTvPowerSaveState.setTextColor(0xFF93C5FD);
                String ocNote = (softOc > 0) ? (", включая " + softOc + " Гц") : "";
                mTvPowerSaveState.setText(psBadge + "частота НЕ снижается (держится выбранный режим" + ocNote + ").");
            } else if (softOc > 0 && mPowerSaveHz == softOc) {
                mTvPowerSaveState.setTextColor(0xFFFCA5A5);
                mTvPowerSaveState.setText(psBadge + "держит " + softOc + " Гц DDIC OC ("
                    + RefreshRateTileService.getSoftOcRealHzText(softOc) + ") + LTPO 1 Гц.");
            } else {
                mTvPowerSaveState.setTextColor(0xFF86EFAC);
                mTvPowerSaveState.setText(psBadge + "держит " + mPowerSaveHz + " Гц + LTPO 1 Гц.");
            }
        }
    }

    private void applyVideoAppSetting(final int vidHz) {
        mVideoAppHz = vidHz;
        renderExtraPolicyCards();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = writeGlobalInt(RefreshRateUnlockHook.KEY_VIDEO_APP_HZ, vidHz);
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            String msg = (vidHz == 0)
                                ? "Видеоплееры: умный режим (скролл макс + 60 Гц в видео)"
                                : (vidHz < 0
                                    ? "Видеоплееры: всегда максимальная частота"
                                    : ("Видеоплееры: " + vidHz + " Гц + LTPO 1 Гц"));
                            Toast.makeText(SettingsActivity.this, msg, Toast.LENGTH_SHORT).show();
                            refreshDeviceInfo();
                        } else {
                            syncAllPolicyUiFromSettings();
                            Toast.makeText(SettingsActivity.this, "Нужен Root (su), чтобы сохранить настройку видеоплееров", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "OP16HzVideoCfg").start();
    }

    private void applyThermalSetting(final int triggerC, final int capHz) {
        mThermalTriggerC = triggerC;
        mThermalCapHz = capHz;
        renderExtraPolicyCards();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok1 = writeGlobalInt(RefreshRateUnlockHook.KEY_THERMAL_TRIGGER_C, triggerC);
                final boolean ok2 = writeGlobalInt(RefreshRateUnlockHook.KEY_THERMAL_CAP_HZ, capHz);
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok1 && ok2) {
                            String msg = (triggerC <= 0)
                                ? "Термоконтроль: штатный режим ColorOS"
                                : ("Термоконтроль: ≥ " + triggerC + " °C → " + capHz + " Гц");
                            Toast.makeText(SettingsActivity.this, msg, Toast.LENGTH_SHORT).show();
                            refreshDeviceInfo();
                        } else {
                            syncAllPolicyUiFromSettings();
                            Toast.makeText(SettingsActivity.this, "Нужен Root (su), чтобы сохранить термоконтроль", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "OP16HzThermalCfg").start();
    }

    private void applyBatterySetting(final int pct, final int capHz) {
        mBatThresholdPct = pct;
        mBatCapHz = capHz;
        renderExtraPolicyCards();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok1 = writeGlobalInt(RefreshRateUnlockHook.KEY_BATTERY_LEVEL_PCT, pct);
                final boolean ok2 = writeGlobalInt(RefreshRateUnlockHook.KEY_BATTERY_CAP_HZ, capHz);
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok1 && ok2) {
                            String msg = (pct <= 0)
                                ? "Ограничение по заряду отключено"
                                : ("Заряд ≤ " + pct + "% → " + capHz + " Гц");
                            Toast.makeText(SettingsActivity.this, msg, Toast.LENGTH_SHORT).show();
                            refreshDeviceInfo();
                        } else {
                            syncAllPolicyUiFromSettings();
                            Toast.makeText(SettingsActivity.this, "Нужен Root (su), чтобы сохранить настройку заряда", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "OP16HzBatCfg").start();
    }

    private void applyPowerSaveSetting(final int psHz) {
        mPowerSaveHz = psHz;
        renderExtraPolicyCards();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = writeGlobalInt(RefreshRateUnlockHook.KEY_POWERSAVE_HZ, psHz);
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            String msg = (psHz == 0)
                                ? "Энергосбережение: штатно (60 Гц)"
                                : (psHz == -1 ? "Энергосбережение: частота не снижается" : ("Энергосбережение: " + psHz + " Гц"));
                            Toast.makeText(SettingsActivity.this, msg, Toast.LENGTH_SHORT).show();
                            refreshDeviceInfo();
                            if (mSoftOcHz > 0) {
                                refreshSfVsyncStatus(true);
                            }
                        } else {
                            syncAllPolicyUiFromSettings();
                            Toast.makeText(SettingsActivity.this, "Нужен Root (su), чтобы сохранить энергосбережение", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "OP16HzPsCfg").start();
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
        if (mSoftOcHz > 0 && !opts.contains(Integer.valueOf(mSoftOcHz))) {
            opts.add(Integer.valueOf(mSoftOcHz));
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

        // Arrange chips cleanly in balanced rows (3x2 for 6 items on OP16, 4x1 on OP15)
        int perRow = (opts.size() == 6) ? 3 : ((opts.size() <= 5) ? opts.size() : 4);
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
            int softOc = mSoftOcHz;
            for (int i = 0; i < mAutoChipButtons.size(); i++) {
                int val = mAutoChipValues.get(i).intValue();
                boolean selected = (val == mAutoTargetHz);
                boolean isOc = (softOc > 0 && val == softOc);
                int bg = selected ? (isOc ? ACCENT_RED : ACCENT_BLUE) : BTN_DARK;
                int border = selected ? (isOc ? 0xFFFB7185 : 0xFF60A5FA) : (isOc ? 0xFF7F1D1D : BORDER_CARD);
                Button b = mAutoChipButtons.get(i);
                b.setBackground(roundedBox(bg, border, 9));
                b.setTextColor(selected ? Color.WHITE : (isOc ? 0xFFFCA5A5 : TEXT_MAIN));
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
                } else if (softOc > 0 && mAutoTargetHz == softOc) {
                    String realTxt = RefreshRateTileService.getSoftOcRealHzText(softOc);
                    mTvAutoState.setTextColor(0xFFFCA5A5);
                    mTvAutoState.setText(
                        mAutoKeep60
                            ? ("Сейчас: до " + softOc + " Гц DDIC OC (" + realTxt + ") в приложениях · 60 Гц в видео/камере · LTPO 1 Гц.")
                            : ("Сейчас: до " + softOc + " Гц DDIC OC (" + realTxt + ") везде (кроме камеры/AOD) · LTPO 1 Гц.")
                    );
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
                            if (mSoftOcHz > 0) {
                                refreshSfVsyncStatus(true);
                            }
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
                sb.append("DRM-частоты: ").append(rates).append(" Гц")
                    .append(mSoftOcHz > 0 ? (" + " + mSoftOcHz + " Гц DDIC OC\n") : "\n");
            }
        } catch (Throwable t) {
            sb.append("Display err: ").append(t.getMessage()).append('\n');
        }
        int curMode = -1;
        int curChoice = -1;
        int curAutoHz = 0;
        int curPsHz = 0;
        boolean curLowPower = false;
        try {
            int mode = Settings.Secure.getInt(getContentResolver(), "oplus_customize_screen_refresh_rate", -1);
            int choice = Settings.Secure.getInt(getContentResolver(), "choice_mode_rate", -1);
            float minR = Settings.System.getFloat(getContentResolver(), "min_refresh_rate", -1f);
            float peakR = Settings.System.getFloat(getContentResolver(), "peak_refresh_rate", -1f);
            int autoHz = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_AUTO_TARGET_HZ, 0);
            boolean autoKeep60 = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_AUTO_KEEP_60, 1) != 0;
            int thTrig = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_THERMAL_TRIGGER_C, 0);
            int thCap = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_THERMAL_CAP_HZ, 120);
            int batPct = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_BATTERY_LEVEL_PCT, 0);
            int batCap = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_BATTERY_CAP_HZ, 60);
            int psHz = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_POWERSAVE_HZ, 0);
            int vidHz = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_VIDEO_APP_HZ, 0);
            boolean ltpo144Idle = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_LTPO_144_IDLE, 1) != 0;
            boolean ecoRender = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_ECO_RENDER_MODE, 1) != 0;
            int hookAliveCode = Settings.Global.getInt(getContentResolver(), RefreshRateUnlockHook.KEY_HOOK_ALIVE_CODE, 0);
            int localCode = GitHubUpdater.getLocalVersionCode(this);
            curMode = mode;
            curChoice = choice;
            curAutoHz = autoHz;
            curPsHz = psHz;
            curLowPower = Settings.Global.getInt(getContentResolver(), "low_power", 0) == 1
                || Settings.System.getInt(getContentResolver(), "super_powersave_mode_state", 0) == 1;
            sb.append(String.format(
                Locale.US, "Settings: mode=%d, choice=%d, min=%.1f, peak=%.1f\n",
                mode, choice, minR, peakR
            ));
            if (hookAliveCode == 0) {
                boolean warnOld = ((mode >= 7) || (mode == 4 && !ltpo144Idle))
                    && minR >= 0.0f && minR < 100.0f && !curLowPower && !ecoRender;
                if (warnOld) {
                    sb.append("⚠️ Хук «System Framework» (system_server) не активен — отметьте «System Framework (system_server)» в LSPosed/Vector и сделайте ребут!\n");
                } else {
                    sb.append("ℹ️ После обновления модуля выполните мягкий ребут, чтобы активировать новый хук в system_server.\n");
                }
            } else if (hookAliveCode < localCode) {
                sb.append("ℹ️ В RAM активна прошлая версия хука (code ").append(hookAliveCode)
                    .append(" < ").append(localCode).append(") — сделайте мягкий ребут.\n");
            }
            sb.append("Автовыбор: ").append(
                autoHz <= 0
                    ? "штатно (90/120 Гц)"
                    : ("до " + autoHz + " Гц" + (autoKeep60 ? " · 60 Гц в видео ✓" : " · принудительно"))
            ).append(" · Видео: ").append(
                vidHz == 0 ? "умный (60 Гц видео)" : (vidHz < 0 ? "всегда макс" : (vidHz + " Гц LTPO"))
            ).append(" · LTPO 144: ").append(
                ltpo144Idle ? "авто 1 Гц" : "выкл"
            ).append('\n');
            sb.append("Рендер: ").append(
                ecoRender ? "эко (OTI + адапт. min)" : "жёсткий лок (min=peak)"
            ).append(" · Термо: ").append(
                thTrig <= 0 ? "штатно" : ("≥" + thTrig + "°C→" + thCap + " Гц")
            ).append(" · Заряд: ").append(
                batPct <= 0 ? "выкл" : ("≤" + batPct + "%→" + batCap + " Гц")
            ).append(" · Эконом: ").append(
                psHz == 0 ? "штатно" : (psHz == -1 ? "не снижать" : (psHz + " Гц"))
            ).append('\n');
        } catch (Throwable ignored) {
        }

        final PanelInfoHelper.Info pInfo = PanelInfoHelper.collect(this, getMaxSupportedDrmHz());
        mLastPanelInfo = pInfo;
        mUi.post(new Runnable() {
            @Override
            public void run() {
                updateExperimentalOcBox(pInfo);
            }
        });
        if (pInfo.hasRoot) {
            final int detectedSoftOc = RefreshRateTileService.getSoftOcHz(this);
            if (detectedSoftOc != mSoftOcHz) {
                RefreshRateTileService.requestTileRefresh(this);
                mUi.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!isFinishing()) {
                            recreate();
                        }
                    }
                });
            }
            sb.append(PanelInfoHelper.formatSummaryLines(pInfo));
            if (detectedSoftOc > 0) {
                int effMode = curMode;
                if (curLowPower && curPsHz == -1) {
                    try {
                        int pre = Settings.System.getInt(getContentResolver(), "power_save_pre_refresh_state", -1);
                        if (pre >= 0 && pre != 2) {
                            effMode = pre;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                int baseModeId = (detectedSoftOc == 200) ? 8 : 7;
                boolean ocActive = (curLowPower && curPsHz == detectedSoftOc)
                    || ((!curLowPower || curPsHz == -1) && effMode == 0 && curAutoHz == detectedSoftOc)
                    || ((!curLowPower || curPsHz == -1) && effMode == baseModeId && curChoice == detectedSoftOc);
                String expTag = pInfo.isOfficialOcPanel ? "" : " · эксперим.";
                String ocDetail = (detectedSoftOc == 200)
                    ? (ocActive ? ("АКТИВЕН (199.7 Гц · reg 00 dd" + expTag + ")") : ("выкл (штатная сетка · reg 00 ee" + expTag + ")"))
                    : (ocActive ? ("АКТИВЕН (185.5 Гц · reg 00 e1" + expTag + ")") : ("выкл (штатная сетка · reg 00 fc" + expTag + ")"));
                sb.append("\nDDIC ").append(detectedSoftOc).append(" Гц OC: ").append(ocDetail);
                SfVsyncPatcher.Result sfRes = SfVsyncPatcher.queryStatus(this);
                sb.append("\nVSyncPredictor ").append(detectedSoftOc).append(" Гц: ");
                if (sfRes.state == SfVsyncPatcher.State.PATCHED) {
                    sb.append(sfRes.bootServiceInstalled ? "АКТИВЕН (RAM · KSU service.d ✓)" : "АКТИВЕН (RAM)");
                } else if (sfRes.state == SfVsyncPatcher.State.STOCK) {
                    sb.append("выкл (сток)");
                } else if (sfRes.state == SfVsyncPatcher.State.PARTIAL) {
                    sb.append("частично (обновите в модуле)");
                } else if (sfRes.state == SfVsyncPatcher.State.UNSUPPORTED) {
                    sb.append("неподдерживаемая сборка");
                } else {
                    sb.append(sfRes.state.name());
                }
            }
            Ltpo165Patcher.Status ltpoSt = Ltpo165Patcher.queryStatus();
            if (ltpoSt.state == Ltpo165Patcher.State.STOCK_ALREADY_1HZ) {
                mAdfr165Native1Hz = true;
                sb.append("\nLTPO 165 Гц: 1 Гц с завода (").append(ltpoSt.currentValue).append(")");
            } else if (ltpoSt.state == Ltpo165Patcher.State.ACTIVE_MOUNTED) {
                mAdfr165Native1Hz = true;
                sb.append("\nLTPO 165 Гц: АКТИВЕН до 1 Гц (").append(ltpoSt.currentValue).append(")");
            } else if (ltpoSt.state == Ltpo165Patcher.State.INSTALLED_NEED_REBOOT) {
                mAdfr165Native1Hz = false;
                sb.append("\nLTPO 165 Гц: ADFR XML установлен (нужен ребут) · пока работает авто-сброс 165→120→1 Гц");
            } else if (ltpoSt.state == Ltpo165Patcher.State.STOCK_CAPPED) {
                mAdfr165Native1Hz = false;
                sb.append("\nLTPO 165 Гц: авто-сброс 165→120→1 Гц в простое ✓ (сток XML: ").append(ltpoSt.currentValue)
                    .append(" · ADFR XML нужен для 1 Гц на 185 Гц OC)");
            }
        } else {
            sb.append("Panel ID: без Root (Root не обязателен для обновлений)");
        }
        List<ConflictDetector.Item> conflicts = mLastConflicts;
        if (conflicts != null && !conflicts.isEmpty()) {
            sb.append("\nКонфликты: найдено ").append(conflicts.size()).append(" (см. карточку сверху)");
        } else {
            String suiteNote = ConflictDetector.getLastCleanSuiteNote();
            sb.append("\nКонфликты: не найдены ✓");
            if (suiteNote != null && !suiteNote.isEmpty()) {
                sb.append(" (").append(suiteNote).append(')');
            }
        }
        return sb.toString();
    }

    private void copyDiagnosticsDump() {
        Toast.makeText(this, "Собираю дамп дисплея...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<ConflictDetector.Item> liveConflicts = ConflictDetector.scan(SettingsActivity.this);
                mLastConflicts = liveConflicts;
                StringBuilder dump = new StringBuilder();
                dump.append("=== OP15/16 Hz Unlock v").append(GitHubUpdater.getLocalVersionName(SettingsActivity.this))
                    .append(" (").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                    .append(", Android ").append(Build.VERSION.RELEASE).append(") ===\n");
                dump.append(buildBasicDiagnostics()).append("\n\n");

                dump.append("[Conflicts]\n");
                if (liveConflicts == null || liveConflicts.isEmpty()) {
                    dump.append("none\n");
                } else {
                    for (ConflictDetector.Item c : liveConflicts) {
                        dump.append(c.kind.name()).append(" | ").append(c.id).append(" | ").append(c.title)
                            .append(" | active=").append(c.activeConfirmed).append('\n');
                    }
                }

                String rootDump = GitHubUpdater.runSu(
                    "echo '[Panel CMDLINE & DT]'; "
                        + "CMDLINE=$(cat /proc/cmdline 2>/dev/null); "
                        + "DSI0=$(printf '%s\\n' \"$CMDLINE\" | tr ' ' '\\n' | grep -m1 'msm_drm.dsi_display0='); "
                        + "TP0=$(printf '%s\\n' \"$CMDLINE\" | tr ' ' '\\n' | grep -m1 'touch_panel0='); "
                        + "echo \"$DSI0\"; echo \"$TP0\"; "
                        + "PNAME=$(printf '%s' \"$DSI0\" | sed -n 's/^msm_drm.dsi_display0=\\([^:]*\\).*/\\1/p'); "
                        + "PDIR=''; "
                        + "if [ -n \"$PNAME\" ]; then "
                        + "  for b in /proc/device-tree/soc/qcom,mdss_mdp* /sys/firmware/devicetree/base/soc/qcom,mdss_mdp*; do "
                        + "    if [ -d \"$b/$PNAME\" ]; then PDIR=\"$b/$PNAME\"; break; fi; "
                        + "  done; "
                        + "fi; "
                        + "FF5A_D=0; "
                        + "if [ -n \"$PDIR\" ]; then "
                        + "  echo \"dt_vendor=$(tr -d '\\0' < \"$PDIR/oplus,mdss-dsi-vendor-name\" 2>/dev/null) mfg=$(tr -d '\\0' < \"$PDIR/oplus,mdss-dsi-manufacture\" 2>/dev/null) type=$(tr -d '\\0' < \"$PDIR/oplus,mdss-dsi-panel-type\" 2>/dev/null)\"; "
                        + "  for sw in \"$PDIR/qcom,mdss-dsi-display-timings\"/timing*/qcom,mdss-dsi-timing-switch-command; do "
                        + "    [ -f \"$sw\" ] || continue; "
                        + "    if od -An -tx1 \"$sw\" 2>/dev/null | tr '\\n' ' ' | tr -s ' ' | grep -qi 'ff 5a a5'; then FF5A_D=1; break; fi; "
                        + "  done; "
                        + "  echo \"dt_ff5aa5=$FF5A_D\"; "
                        + "fi; "
                        + "echo '[oplus_display]'; "
                        + "echo \"panel_id=$(cat /sys/kernel/oplus_display/panel_id 2>/dev/null)\"; "
                        + "echo \"dump_info=$(cat /sys/kernel/oplus_display/dump_info 2>/dev/null)\"; "
                        + "echo \"adfr_config=$(cat /sys/kernel/oplus_display/adfr_config 2>/dev/null)\"; "
                        + "echo \"min_fps=$(cat /sys/kernel/oplus_display/min_fps 2>/dev/null)\"; "
                        + "echo \"exp_ddic_oc=$(settings get global op16hz_exp_ddic_oc 2>/dev/null)\"; "
                        + "echo '[DDIC Regs]'; "
                        + "W=/sys/kernel/oplus_display/write_panel_reg; "
                        + "PID_D=$(cat /sys/kernel/oplus_display/panel_id 2>/dev/null); "
                        + "PROBE_D=0; "
                        + "case \"$PID_D\" in 5c\\ 04\\ 00*|5C\\ 04\\ 00*|98\\ 04\\ 01*|67\\ 04\\ 00*) PROBE_D=1;; esac; "
                        + "case \"$PNAME\" in *_A00*|*_A01*|*_A02*) PROBE_D=1;; esac; "
                        + "[ \"$FF5A_D\" = '1' ] && PROBE_D=1; "
                        + "if [ \"$PROBE_D\" = '1' ] && [ -w \"$W\" ]; then "
                        + "echo 'r 0a 1' > \"$W\"; P0A=$(cat \"$W\" 2>/dev/null); "
                        + "case \"$P0A\" in *9c*) "
                        + "trap 'echo ff 5a a5 00 > \"$W\"' EXIT; "
                        + "echo 'r 60 1' > \"$W\"; R60=$(cat \"$W\" 2>/dev/null); "
                        + "echo 'r 7d 1' > \"$W\"; R7D=$(cat \"$W\" 2>/dev/null); "
                        + "echo 'ff 5a a5 22' > \"$W\"; "
                        + "echo 'r d8 7' > \"$W\"; RD8=$(cat \"$W\" 2>/dev/null); "
                        + "echo 'r d9 7' > \"$W\"; RD9=$(cat \"$W\" 2>/dev/null); "
                        + "echo 'ff 5a a5 00' > \"$W\"; "
                        + "trap - EXIT; "
                        + "echo \"0A=[$P0A] 60=[$R60] 7D=[$R7D] D8=[$RD8] D9=[$RD9]\"; "
                        + ";; *) echo \"0A=[$P0A]\";; esac; fi; "
                        + "echo '[OplusPolicy]'; "
                        + "dumpsys oplusscreenmode 2>/dev/null | grep -E 'current mode=|mSupportMaxRefreshRate=|mCurrentPickMode=|mCurrentDefaultRateId|mCurrentPickRate=|adfr support=|PRIORITY_|Refresh rate changing' | head -n 25; "
                        + "echo '[TouchIdle]'; "
                        + "dumpsys oplusscreenmode 2>/dev/null | grep -E 'TouchIdle|OtiHist|OtiHigh|OtiDisable|OtiPause|mDisableOti|adfr support=' | head -n 12; "
                        + "echo '[DisplayModeDirector]'; "
                        + "dumpsys display 2>/dev/null | grep -E 'mActiveModeId|PRIORITY_USER_SETTING|PRIORITY_APP_REQUEST_BASE' | head -n 12; "
                        + "echo '[SurfaceFlinger]'; "
                        + "dumpsys SurfaceFlinger 2>/dev/null | grep -E 'activeMode=|renderRate=' | head -n 4; "
                        + "dumpsys SurfaceFlinger --vsync 2>/dev/null | grep -E 'hwVsyncState=|mDisplayModePtr=|For ideal period' | head -n 10; "
                        + "echo '[SfVsyncPatch]'; "
                        + "B=" + (SfVsyncPatcher.resolveBinaryPath(SettingsActivity.this) != null
                            ? ("'" + SfVsyncPatcher.resolveBinaryPath(SettingsActivity.this).replace("'", "'\"'\"'") + "'")
                            : "/data/adb/op16_sf_vsync/sf_vsync_patch") + "; "
                        + "[ -x \"$B\" ] && \"$B\" --status 2>&1 || echo 'NO_BIN'; "
                        + "echo '[ADFR XML]'; "
                        + "grep -q ' " + Ltpo165Patcher.TARGET_XML + " ' /proc/mounts 2>/dev/null && echo 'mounted=1' || echo 'mounted=0'; "
                        + "grep -E '<(reserve_mode|panelnit_level|minfps120_level|reserve_panelnit_level|reserve_minfps_level1)>' " + Ltpo165Patcher.TARGET_XML + " 2>/dev/null; "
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
                        + "grep -h 'OP16HzUnlock' /data/adb/lspd/log/modules_*.log /data/adb/vector/log/modules_*.log 2>/dev/null | tail -n 30"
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
                            if (mPendingAutoInstall) {
                                mPendingAutoInstall = false;
                                downloadAndInstallLatest();
                            }
                        } else {
                            mPendingAutoInstall = false;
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
