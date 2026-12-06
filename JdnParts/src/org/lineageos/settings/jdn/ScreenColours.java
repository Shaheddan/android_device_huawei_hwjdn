/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings.jdn;

import android.os.SystemProperties;

/**
 * Settings > Display > Screen colours: the picture adjustment of the display engine (MDSS
 * PA: hue, saturation, value, contrast), plus the white point for Cinema.
 *
 * The page only sets persist.vendor.kiwi.screen_mode; vendor init writes the mode's numbers
 * to /sys/class/graphics/fb0/pa (and rgb) right away and again at every boot, so a choice
 * applies at once and stays after a restart. Natural leaves the panel's own colours alone
 * and is the default. There is no Adaptive here: the LCD has no engine that follows the
 * light around it.
 */
final class ScreenColours {

    static final String PROP = "persist.vendor.kiwi.screen_mode";

    static final int VIVID = 0, STANDARD = 1, NATURAL = 2, CINEMA = 3;
    static final int DEFAULT = NATURAL;
    /** The order of the page: the default first, then from mildest to strongest. */
    static final int[] ORDER = {NATURAL, STANDARD, CINEMA, VIVID};

    private ScreenColours() {}

    static int mode() {
        final int m = SystemProperties.getInt(PROP, DEFAULT);
        return m >= VIVID && m <= CINEMA ? m : DEFAULT;
    }

    static void set(int mode) {
        SystemProperties.set(PROP, String.valueOf(mode));
    }

    static int title(int mode) {
        switch (mode) {
            case VIVID: return R.string.screen_vivid;
            case STANDARD: return R.string.screen_standard;
            case CINEMA: return R.string.screen_cinema;
            default: return R.string.screen_natural;
        }
    }

    /** The name under an Android 17 swatch. */
    static int shortTitle(int mode) {
        return title(mode);
    }

    static int desc(int mode) {
        switch (mode) {
            case VIVID: return R.string.screen_vivid_desc;
            case STANDARD: return R.string.screen_standard_desc;
            case CINEMA: return R.string.screen_cinema_desc;
            default: return R.string.screen_natural_desc;
        }
    }

    /**
     * Roughly how saturated and contrasty each mode looks next to Natural. Only for the
     * page's pictures: the swatches hint at the other modes, and a newly picked mode spreads
     * over the old one. The panel itself shows the real colours.
     */
    static float saturation(int mode) {
        switch (mode) {
            case VIVID: return 1.35f;
            case STANDARD: return 1.1f;
            case CINEMA: return 1.18f;
            default: return 1f;
        }
    }

    static float contrast(int mode) {
        switch (mode) {
            case VIVID: return 1.08f;
            case STANDARD: return 1.02f;
            case CINEMA: return 1.06f;
            default: return 1f;
        }
    }

    /** Android 17's detail card: saturation, contrast and warmth, 0..1. */
    static float[] bars(int mode) {
        switch (mode) {
            case VIVID: return new float[] {1f, 0.85f, 0.45f};
            case STANDARD: return new float[] {0.55f, 0.55f, 0.5f};
            case CINEMA: return new float[] {0.7f, 0.75f, 0.75f};
            default: return new float[] {0.3f, 0.45f, 0.5f};
        }
    }
}
