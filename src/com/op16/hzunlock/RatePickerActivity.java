package com.op16.hzunlock;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;

/**
 * Floating translucent refresh-rate selector launched when long-pressing the Quick Settings tile
 * (ACTION_QS_TILE_PREFERENCES). Tapping any rate applies it immediately and closes; tapping outside
 * dismisses cleanly without polluting Recents.
 */
public class RatePickerActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window win = getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setStatusBarColor(Color.TRANSPARENT);
            win.setNavigationBarColor(Color.TRANSPARENT);
        }

        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(0x9905070C);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
                overridePendingTransition(0, android.R.anim.fade_out);
            }
        });

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.round(screenW * 0.90f);

        View card = RefreshRateTileService.buildPickerCardView(
            this,
            new Runnable() {
                @Override
                public void run() {
                    finish();
                    overridePendingTransition(0, android.R.anim.fade_out);
                }
            },
            new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent i = new Intent(RatePickerActivity.this, SettingsActivity.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                        startActivity(i);
                    } catch (Throwable ignored) {
                    }
                    finish();
                }
            }
        );
        // Prevent clicks on the card background itself from dismissing the overlay
        card.setClickable(true);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
            cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        );
        scrim.addView(card, clp);
        setContentView(scrim);
        overridePendingTransition(android.R.anim.fade_in, 0);
    }
}
