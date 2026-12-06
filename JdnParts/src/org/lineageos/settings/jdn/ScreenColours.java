/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings.jdn;

/**
 * Screen colour modes. The display driver can't change saturation yet, only the RGB
 * balance, so there are no modes to switch between and Game Mode leaves out colour plus
 * (the Vivid mode while playing). Kept so Game Mode's code stays the same as kiwi's and
 * the Galaxy phones'; once the display side can do it, available() turns true.
 */
final class ScreenColours {

    static final int VIVID = 0, STANDARD = 1, NATURAL = 2, CINEMA = 3, ADAPTIVE = 4;
    static final int DEFAULT = NATURAL;

    private ScreenColours() {}

    static boolean available() {
        return false;
    }

    static int mode() {
        return DEFAULT;
    }

    static void set(int mode) {
        // nothing to switch on this tablet yet
    }
}
