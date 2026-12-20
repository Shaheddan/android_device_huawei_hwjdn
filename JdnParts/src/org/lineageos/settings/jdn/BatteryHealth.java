/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings.jdn;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;

/**
 * Battery health estimate for jdn.
 *
 * The PM8916 fuel gauge is voltage-mode with no coulomb counter, so this tablet cannot
 * measure its battery's real full capacity the way a Pixel does. What it can give is a real
 * charge-cycle count: the vm-bms adds up every rise in charge and counts a cycle per 100 %
 * (kernel "qcom,batt-aging-comp"), keeps it in the PMIC, and the bq24296m driver passes it to
 * the health HAL, so it arrives here as BatteryManager.EXTRA_CYCLE_COUNT.
 *
 * Capacity = 100 % - calendar wear - cycle wear:
 *  - calendar wear grows with the square root of the battery's age (the passivation layer
 *    on the anode grows that way), from the month the user says the battery was new;
 *  - cycle wear is close to linear in full cycles: the cycles the tablet counted, plus, for
 *    the time before it counted, cycles estimated from how often the user says it was
 *    charged.
 * The constants come from kiwi (Honor 5X), where they were fitted to typical LiCoO2 cells
 * like its ATL HB396481EBC: about 90 % after a year of daily use and about 84 % after 500
 * cycles over 20 months. There is no such data for this tablet's HB3080G1EBW, so they are
 * kept as they are. It is an estimate and the page says so.
 */
final class BatteryHealth {

    /**
     * HB3080G1EBW (battery profile HB3080G1EBW_SONY_SWD): charge_full_design = 4650000 uAh
     * on the 2026-11-12 probe. The box says 4800 mAh, the typical capacity; 4650 is the
     * rated one the fuel gauge works with.
     */
    static final int DESIGN_MAH = 4650;
    /** A battery estimated below this still works; the model is not trusted any lower. */
    static final int LOWEST_PCT = 40;

    static final double CALENDAR_PCT_PER_SQRT_YEAR = 3.0;
    static final double CYCLE_PCT = 0.025;

    static final int USAGE_UNSET = -1;
    static final int USAGE_DAILY = 0;
    static final int USAGE_OFTEN = 1;
    static final int USAGE_RARELY = 2;
    /** Full cycles a day for each answer (a daily tablet uses about three quarters a day). */
    private static final double[] CYCLES_PER_DAY = { 0.75, 0.35, 0.1 };

    static final double DAY_MS = 24d * 60 * 60 * 1000;
    static final double YEAR_MS = 365.25 * DAY_MS;

    // Stored in the same device-protected preferences file as the bypass settings.
    private static final String KEY_KERNEL_LAST = "health_kernel_last";
    private static final String KEY_KERNEL_OFFSET = "health_kernel_offset";
    private static final String KEY_COUNT_START = "health_count_start";
    private static final String KEY_COUNT_START_TOTAL = "health_count_start_total";
    private static final String KEY_PRE_COUNTED = "health_pre_counted";
    private static final String KEY_NEW_SINCE = "health_new_since";
    private static final String KEY_USAGE = "health_usage";

    private BatteryHealth() {}

    /** What the page shows. -1 means "not known". */
    static final class Estimate {
        boolean setUp;
        /** Estimated capacity in % of the design capacity. */
        int capacityPct = -1;
        int capacityMah = -1;
        /** Cycles the tablet counted itself since {@link #countStart}. */
        int countedCycles = -1;
        /** Cycles before the tablet counted: estimated, or counted before JdnParts saw them. */
        int earlierCycles = -1;
        int totalCycles = -1;
        long countStart;
        long newSince;
        int usage = USAGE_UNSET;
        double ageYears = -1;
    }

    static SharedPreferences prefs(Context c) {
        return c.createDeviceProtectedStorageContext().getSharedPreferences(
                c.getPackageName() + "_preferences", Context.MODE_PRIVATE);
    }

    static Intent stickyBattery(Context c) {
        // A null receiver only reads the last battery broadcast, which is allowed from any
        // context, including a manifest receiver.
        return c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    /**
     * Folds the kernel's count into the stored total and returns it, or -1 when no count
     * was ever seen. The vm-bms clears its count only at boot (when the PMIC lost its stored
     * data); a count lower than the last one seen means that happened, and the old count is
     * kept as an offset. BootReceiver calls this on every boot so no reset is missed.
     */
    static int update(Context c, Intent battery) {
        final SharedPreferences p = prefs(c);
        final int last = p.getInt(KEY_KERNEL_LAST, -1);
        int offset = p.getInt(KEY_KERNEL_OFFSET, 0);
        final int kernel = battery == null ? -1
                : battery.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1);
        if (kernel < 0) {
            return last < 0 ? -1 : offset + last;
        }
        if (kernel == last && p.contains(KEY_COUNT_START)) {
            return offset + kernel;   // nothing new; battery broadcasts come often
        }

        final SharedPreferences.Editor e = p.edit();
        if (last >= 0 && kernel < last) {
            offset += last;
            e.putInt(KEY_KERNEL_OFFSET, offset);
        }
        final int total = offset + kernel;
        if (!p.contains(KEY_COUNT_START)) {
            // First count seen. Cycles already on it happened before now and belong to
            // this battery (the PMIC kept counting through a reflash).
            e.putLong(KEY_COUNT_START, System.currentTimeMillis());
            e.putInt(KEY_COUNT_START_TOTAL, total);
            e.putInt(KEY_PRE_COUNTED, total);
        }
        e.putInt(KEY_KERNEL_LAST, kernel);
        e.apply();
        return total;
    }

    /** Called from the app process on every battery update: keeps the cycle count. */
    static void onBattery(Context c, Intent battery) {
        update(c, battery);
    }

    static Estimate estimate(Context c, Intent battery) {
        final int total = update(c, battery);
        final SharedPreferences p = prefs(c);
        final long now = System.currentTimeMillis();

        final Estimate e = new Estimate();
        e.newSince = p.getLong(KEY_NEW_SINCE, 0);
        e.usage = p.getInt(KEY_USAGE, USAGE_UNSET);
        e.countStart = p.getLong(KEY_COUNT_START, 0);
        if (total >= 0 && e.countStart > 0) {
            e.countedCycles = Math.max(0, total - p.getInt(KEY_COUNT_START_TOTAL, total));
        }
        e.setUp = e.newSince > 0 && e.usage >= USAGE_DAILY && e.usage <= USAGE_RARELY;
        if (!e.setUp) return e;

        // Before the tablet counted (or all of the time, if it never could), cycles come
        // from the user's answer. Cycles the kernel had already counted before JdnParts
        // first looked are real, so they set a floor.
        final long countFrom = e.countStart > 0 ? Math.max(e.countStart, e.newSince) : now;
        final double daysBefore = Math.max(0, countFrom - e.newSince) / DAY_MS;
        final int guessed = (int) Math.round(daysBefore * CYCLES_PER_DAY[e.usage]);
        final int preCounted = e.countStart > 0 ? p.getInt(KEY_PRE_COUNTED, 0) : 0;
        e.earlierCycles = Math.max(guessed, preCounted);
        e.totalCycles = e.earlierCycles + Math.max(0, e.countedCycles);
        e.ageYears = Math.max(0, now - e.newSince) / YEAR_MS;

        final double loss = CALENDAR_PCT_PER_SQRT_YEAR * Math.sqrt(e.ageYears)
                + CYCLE_PCT * e.totalCycles;
        e.capacityPct = (int) Math.round(Math.max(LOWEST_PCT, Math.min(100, 100 - loss)));
        // To the nearest 10 mAh: the estimate is not more precise than that.
        e.capacityMah = Math.round(DESIGN_MAH * e.capacityPct / 1000f) * 10;
        return e;
    }

    /**
     * Saves the battery history from the set-up dialog. If the battery is newer than the
     * counting (it was replaced), counting starts again from now so the old battery's cycles
     * are not charged to the new one.
     */
    static void saveHistory(Context c, long newSince, int usage) {
        final SharedPreferences p = prefs(c);
        final SharedPreferences.Editor e = p.edit()
                .putLong(KEY_NEW_SINCE, newSince)
                .putInt(KEY_USAGE, usage);
        final long start = p.getLong(KEY_COUNT_START, 0);
        if (start > 0 && newSince > start) {
            final int last = p.getInt(KEY_KERNEL_LAST, -1);
            e.putLong(KEY_COUNT_START, System.currentTimeMillis());
            e.putInt(KEY_COUNT_START_TOTAL,
                    p.getInt(KEY_KERNEL_OFFSET, 0) + Math.max(0, last));
            e.putInt(KEY_PRE_COUNTED, 0);
        }
        e.apply();
    }

    // ---- words and colours ---------------------------------------------------------

    /** 0 = normal (80% and up), 1 = reduced (70-79%), 2 = replace (below 70%), -1 unknown. */
    static int band(int health) {
        if (health < 0) return -1;
        if (health >= 80) return 0;
        if (health >= 70) return 1;
        return 2;
    }

    private static final int[] GOOD = {0xFF2F6B3E, 0xFFC2EFC9, 0xFF9BD5A6, 0xFF264D31};
    private static final int[] AMBER = {0xFF8A6100, 0xFFFFDF99, 0xFFF1C46B, 0xFF5A4300};
    private static final int[] RED = {0xFFBA1A1A, 0xFFFFDAD6, 0xFFFFB4AB, 0xFF93000A};

    /**
     * {colour, container} for a health %: green from 85%, blending to amber at 75% and to red
     * at 65% and below.
     */
    static int[] colors(float health, boolean night) {
        final int o = night ? 2 : 0;
        if (health < 0) return new int[] {GOOD[o], GOOD[o + 1]};
        if (health >= 85) return new int[] {GOOD[o], GOOD[o + 1]};
        if (health >= 75) {
            final float k = (85 - health) / 10f;
            return new int[] {PerfWidgets.mix(GOOD[o], AMBER[o], k), PerfWidgets.mix(GOOD[o + 1], AMBER[o + 1], k)};
        }
        if (health >= 65) {
            final float k = (75 - health) / 10f;
            return new int[] {PerfWidgets.mix(AMBER[o], RED[o], k), PerfWidgets.mix(AMBER[o + 1], RED[o + 1], k)};
        }
        return new int[] {RED[o], RED[o + 1]};
    }

    /** The one-line summary in Settings > Battery. */
    static String summary(Context c) {
        final Estimate e = estimate(c, stickyBattery(c));
        if (!e.setUp) return c.getString(R.string.health_summary_unknown);
        final int[] words = {R.string.health_normal, R.string.health_reduced, R.string.health_replace};
        return c.getString(R.string.health_summary, c.getString(words[band(e.capacityPct)]),
                e.capacityPct);
    }
}
