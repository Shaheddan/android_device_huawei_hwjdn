/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings.jdn;

import android.text.format.DateFormat;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.NumberFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Settings > Battery > Battery health, the Android 16 page: the battery's estimated
 * health, how it is worked out, its charge cycles and age (see BatteryHealth), and a few
 * tips. hwjdn can't measure capacity, so until the battery's history is set up the page asks
 * for it; "Battery history" changes it later.
 */
public class BatteryHealthActivity extends PageActivity {

    private HealthArt.Badge mBadge;
    private HealthArt.CapacityBar mBar;
    private TextView mStatus, mStatusBody, mBig, mSource, mSetUp;
    private LinearLayout mFacts;

    @Override
    protected int titleRes() {
        return R.string.health_title;
    }

    @Override
    protected void buildContent() {
        final LinearLayout hero = hero();
        mBadge = new HealthArt.Badge(this, mC.night);
        hero.addView(mBadge, lp(MATCH, dp(190)));
        mStatus = text(30, mC.onSurface, Ver.SEVENTEEN ? 650 : 400, 100f);
        mStatus.setGravity(Gravity.CENTER);
        hero.addView(mStatus, lpMargins(WRAP, WRAP, 0, 2, 0, 0));
        mStatusBody = text(15, mC.onSurfaceVariant, 400, 100f);
        mStatusBody.setGravity(Gravity.CENTER);
        mStatusBody.setLineSpacing(dp(2), 1f);
        hero.addView(mStatusBody, lpMargins(WRAP, WRAP, 0, 8, 0, 0));
        // Set up (or later: Battery history) opens the history the estimate starts from.
        mSetUp = button(mC.primary, mC.onPrimary);
        mSetUp.setOnClickListener(v -> HealthHistoryDialog.show(this, this::update));
        hero.addView(mSetUp, lpMargins(WRAP, dp(48), 0, 16, 0, 0));
        mContent.addView(hero);

        // Capacity, how it is worked out, and the other numbers.
        final LinearLayout cap = new LinearLayout(this);
        cap.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.BOTTOM);
        mBig = text(44, mC.onSurface, Ver.SEVENTEEN ? 650 : 400, 100f);
        mBig.setFontFeatureSettings("tnum");
        line.addView(mBig);
        final TextView pct = text(20, mC.onSurface, 400, 100f);
        pct.setText("%");
        pct.setPadding(dp(6), 0, 0, dp(8));
        line.addView(pct, new LinearLayout.LayoutParams(0, WRAP, 1f));
        cap.addView(line, lpMargins(MATCH, WRAP, 0, 4, 0, 0));
        mBar = new HealthArt.CapacityBar(this, mC.night);
        cap.addView(mBar, lpMargins(MATCH, dp(30), 0, 6, 0, 0));
        mSource = text(13.5f, mC.onSurfaceVariant, 400, 100f);
        mSource.setLineSpacing(dp(2), 1f);
        cap.addView(mSource, lpMargins(MATCH, WRAP, 0, 8, 0, 6));
        mFacts = new LinearLayout(this);
        mFacts.setOrientation(LinearLayout.VERTICAL);
        cap.addView(mFacts, lp(MATCH, WRAP));
        mContent.addView(expandable(R.string.health_capacity, cap, true));

        final TextView tips = text(14.5f, mC.onSurfaceVariant, 400, 100f);
        tips.setText(R.string.health_tips_body);
        tips.setLineSpacing(dp(3), 1f);
        mContent.addView(expandable(R.string.health_tips, tips, false));

        mContent.addView(footer(getString(R.string.health_footer)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        update();
    }

    private String date(long ms, boolean day) {
        final String skeleton = day ? "dMMMyyyy" : "MMMMyyyy";
        return DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton),
                new Date(ms)).toString();
    }

    private void update() {
        final BatteryHealth.Estimate e =
                BatteryHealth.estimate(this, BatteryHealth.stickyBattery(this));
        final int health = e.setUp ? e.capacityPct : -1;
        final int band = BatteryHealth.band(health);
        mBadge.setHealth(health);
        final int[] col = BatteryHealth.colors(health, mC.night);
        final int[] words = {R.string.health_normal, R.string.health_reduced, R.string.health_replace};
        final int[] bodies = {R.string.health_normal_body, R.string.health_reduced_body,
                R.string.health_replace_body};
        if (band < 0) {
            mStatus.setText(R.string.health_unknown);
            mStatus.setTextColor(mC.onSurface);
            mStatusBody.setText(R.string.health_unknown_body);
            mBig.setText("–");
        } else {
            mStatus.setText(words[band]);
            mStatus.setTextColor(col[0]);
            mStatusBody.setText(getString(bodies[band]) + "\n"
                    + getString(R.string.health_holds, health));
            mBig.setText(String.valueOf(health));
        }
        mSetUp.setText(e.setUp ? R.string.health_history : R.string.health_set_up);
        mBar.set(health, mC.night ? mC.cardHigh : PerfWidgets.withAlpha(mC.onSurface, 0.1f),
                mC.onSurfaceVariant);

        // How the number is worked out.
        final NumberFormat nf = NumberFormat.getInstance();
        mSource.setText(e.setUp
                ? getString(R.string.health_src_estimate, nf.format(e.capacityMah),
                        nf.format(BatteryHealth.DESIGN_MAH))
                : getString(R.string.health_how_estimated));

        mFacts.removeAllViews();
        if (e.setUp) {
            final String counted = e.countedCycles >= 0 && e.countStart > 0
                    ? "\n" + getString(R.string.health_cycles_counted,
                            nf.format(e.countedCycles), date(e.countStart, false))
                    : "";
            mFacts.addView(keyValue(getString(R.string.health_cycles),
                    getString(R.string.health_cycles_about, nf.format(e.totalCycles)) + counted));
            mFacts.addView(keyValue(getString(R.string.health_new_since), date(e.newSince, false)));
        } else if (e.countedCycles >= 0 && e.countStart > 0) {
            mFacts.addView(keyValue(getString(R.string.health_cycles),
                    getString(R.string.health_cycles_counted,
                            nf.format(e.countedCycles), date(e.countStart, false))));
        }
        mFacts.addView(keyValue(getString(R.string.health_design),
                getString(R.string.health_mah, nf.format(BatteryHealth.DESIGN_MAH))));
    }
}
