/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings.jdn;

import android.app.AlertDialog;
import android.app.WallpaperManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemProperties;
import android.util.Log;

import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import java.io.IOException;
import java.io.InputStream;

/**
 * Settings > Display > Lock screen styles: CaveArt, built into the ROM, on Vector and
 * NeoZygisk (KernelSU-Next modules). The switch only sets properties: init runs setup.sh for
 * it (init.caveart.rc), which installs the modules and reports how far it got in
 * persist.vendor.kiwi.caveart.state. It asks for the KernelSU-Next manager first when that is
 * missing, and for a restart once the modules are in. CaveArt's icon is only in the launcher
 * while the switch is on.
 */
public class LockscreenSettingsFragment extends PreferenceFragmentCompat
        implements Preference.OnPreferenceChangeListener {

    private static final String TAG = "JdnLockscreen";

    static final String PROP_ENABLED = "persist.vendor.kiwi.caveart";
    static final String PROP_STATE = "persist.vendor.kiwi.caveart.state";
    // set to the time of the request, so init sees a new value every time
    private static final String PROP_ON = "vendor.kiwi.caveart.on";
    private static final String PROP_OFF = "vendor.kiwi.caveart.off";
    private static final String CAVEART = "com.android.CaveArt";
    // the one in the launcher, off by default (caveart/caveart-hidden-icon.xml)
    private static final ComponentName CAVEART_ICON =
            new ComponentName(CAVEART, CAVEART + ".MainActivity");
    private static final String MANAGER = "com.rifsxd.ksunext";
    private static final String MANAGER_URL =
            "https://github.com/KernelSU-Next/KernelSU-Next/releases/latest";

    // setup.sh answers right away; nothing by then means init couldn't run it, because the
    // kernel has no KernelSU-Next.
    private static final long NO_KSUD_MS = 20000;
    // Installing the two modules takes about half a minute on kiwi, which has the same chip.
    private static final long SETUP_MS = 180000;
    private static final long POLL_MS = 1000;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private LockscreenSwitchPreference mSwitch;
    private LockscreenRowPreference mStatus;
    private LockscreenRowPreference mOpen;
    private AlertDialog mProgress;
    private boolean mAskedRestart;
    // the switch was turned on just now, on this page
    private boolean mFollowing;

    static boolean isEnabled() {
        return SystemProperties.getInt(PROP_ENABLED, 0) == 1;
    }

    /** A removal goes through while the tablet restarts (the module's uninstall.sh). */
    static void onBootCompleted(Context context) {
        // after an update from a build that always had the icon, and if CaveArt was updated
        syncIcon(context);
        if (isEnabled()) {
            provideWallpaper(context);
        } else if ("removing".equals(SystemProperties.get(PROP_STATE))) {
            SystemProperties.set(PROP_STATE, "off");
        }
    }

    /**
     * Shows CaveArt's icon while the switch is on and hides it while it is off. This is only
     * about that one activity: System UI still uses the rest of the app until the restart that
     * follows turning it off.
     */
    private static void syncIcon(Context context) {
        if (context == null) return;
        try {
            context.getPackageManager().setComponentEnabledSetting(CAVEART_ICON,
                    isEnabled() ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (IllegalArgumentException e) {
            // a CaveArt without this activity, or no CaveArt at all
            Log.w(TAG, "cannot change CaveArt's icon", e);
        }
    }

    /**
     * CaveArt has no wallpapers of its own: it copies the file of the one that is set, and
     * without any every page in it stays empty. The ROM's default wallpaper is a resource and
     * has no such file, so set that same picture as a normal wallpaper. Nothing looks
     * different, and a wallpaper somebody chose is left alone.
     */
    private static void provideWallpaper(Context context) {
        final Context c = context.getApplicationContext();
        // setStream() waits until the picture has been cropped: not on the UI thread.
        new Thread(() -> {
            try {
                final WallpaperManager wm = c.getSystemService(WallpaperManager.class);
                if (wm == null || wm.getWallpaperInfo() != null  // a live wallpaper
                        || hasFile(wm, WallpaperManager.FLAG_SYSTEM)
                        || hasFile(wm, WallpaperManager.FLAG_LOCK)) {
                    return;
                }
                try (InputStream in = WallpaperManager.openDefaultWallpaper(
                        c, WallpaperManager.FLAG_SYSTEM)) {
                    if (in != null) wm.setStream(in);
                }
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "no wallpaper for CaveArt", e);
            }
        }, "lockscreen-wallpaper").start();
    }

    private static boolean hasFile(WallpaperManager wm, int which) throws IOException {
        try (ParcelFileDescriptor file = wm.getWallpaperFile(which)) {
            return file != null;
        }
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.lockscreen_settings, rootKey);
        mSwitch = findPreference("caveart_enabled");
        mStatus = findPreference("caveart_status");
        mOpen = findPreference("caveart_open");
        if (mSwitch != null) {
            mSwitch.setChecked(isEnabled());
            mSwitch.setOnPreferenceChangeListener(this);
            mSwitch.setGroupPosition(JdnStyle.GROUP_TOP);
        }
        if (mStatus != null) {
            mStatus.setGroupPosition(JdnStyle.GROUP_MIDDLE);
        }
        if (mOpen != null) {
            mOpen.setGroupPosition(JdnStyle.GROUP_BOTTOM);
            mOpen.setOnPreferenceClickListener(p -> {
                openCaveArt();
                return true;
            });
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        mAskedRestart = false;
        tick();
    }

    @Override
    public void onPause() {
        super.onPause();
        mHandler.removeCallbacksAndMessages(null);
        showProgress(false);
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        final boolean on = Boolean.TRUE.equals(newValue);
        if (on && !isManagerInstalled()) {
            askForManager();
            return false;
        }
        request(on);
        return true;
    }

    private void request(boolean on) {
        SystemProperties.set(PROP_ENABLED, on ? "1" : "0");
        SystemProperties.set(PROP_STATE, on ? "requested" : "removing");
        SystemProperties.set(on ? PROP_ON : PROP_OFF, Long.toString(System.currentTimeMillis()));
        syncIcon(getContext());
        mAskedRestart = false;
        mFollowing = on;
        mHandler.removeCallbacksAndMessages(null);
        if (on) {
            final Context c = getContext();
            if (c != null) provideWallpaper(c);
            showProgress(true);
            mHandler.postDelayed(this::tick, POLL_MS);
        } else {
            askRestart(R.string.lockscreen_restart_off);
        }
        updateViews(state());
    }

    private static String state() {
        return SystemProperties.get(PROP_STATE, "off");
    }

    /** Follows the setup while it runs, and offers the restart it ends with. */
    private void tick() {
        if (!isAdded()) return;
        String s = state();
        if ("requested".equals(s) && sinceRequest() > NO_KSUD_MS) {
            SystemProperties.set(PROP_STATE, "no_ksu");
            s = "no_ksu";
        }
        // Nothing was installed: the switch goes back to off.
        final boolean gaveUp = "no_ksu".equals(s) || "install_failed".equals(s);
        if (gaveUp && isEnabled()) {
            SystemProperties.set(PROP_ENABLED, "0");
            if (mSwitch != null) mSwitch.setChecked(false);
            syncIcon(getContext());
        }
        updateViews(s);
        final boolean busy = ("requested".equals(s) || "installing".equals(s))
                && sinceRequest() < SETUP_MS;
        if (busy) {
            mHandler.postDelayed(this::tick, POLL_MS);
            return;
        }
        showProgress(false);
        if ("restart".equals(s) && isEnabled() && !mAskedRestart) {
            mAskedRestart = true;
            askRestart(R.string.lockscreen_restart_on);
        } else if (gaveUp && mFollowing) {
            explain(s);
        }
        mFollowing = false;
    }

    private boolean isManagerInstalled() {
        final Context c = getContext();
        return c != null && c.getPackageManager().getLaunchIntentForPackage(MANAGER) != null;
    }

    /** The switch stays off until the manager is there; it is what gives CaveArt root. */
    private void askForManager() {
        final Context c = getContext();
        if (c == null) return;
        new AlertDialog.Builder(c)
                .setTitle(R.string.lockscreen_manager_title)
                .setMessage(R.string.lockscreen_manager_message)
                .setPositiveButton(R.string.lockscreen_manager_get, (d, w) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(MANAGER_URL)));
                    } catch (ActivityNotFoundException e) {
                        // no browser: the message says what to look for
                    }
                })
                // A manager built under another name can't be found by its package.
                .setNeutralButton(R.string.lockscreen_manager_have, (d, w) -> {
                    if (mSwitch != null) mSwitch.setChecked(true);
                    request(true);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Why the switch went back to off. */
    private void explain(String s) {
        final Context c = getContext();
        if (c == null) return;
        final AlertDialog.Builder b = new AlertDialog.Builder(c);
        if ("no_ksu".equals(s)) {
            final Intent manager = c.getPackageManager().getLaunchIntentForPackage(MANAGER);
            b.setTitle(R.string.lockscreen_open_manager_title)
                    .setMessage(R.string.lockscreen_open_manager_message)
                    .setNegativeButton(android.R.string.cancel, null);
            if (manager != null) {
                b.setPositiveButton(R.string.lockscreen_open_manager,
                        (d, w) -> startActivity(manager));
            }
        } else {
            b.setTitle(R.string.lockscreen_failed_title)
                    .setMessage(R.string.lockscreen_failed_message)
                    .setPositiveButton(android.R.string.ok, null);
        }
        b.show();
    }

    private void showProgress(boolean show) {
        final Context c = getContext();
        if (show && c != null && mProgress == null) {
            mProgress = new AlertDialog.Builder(c)
                    .setTitle(R.string.lockscreen_installing_title)
                    .setMessage(R.string.lockscreen_installing_message)
                    .setCancelable(false)
                    .show();
        } else if (!show && mProgress != null) {
            mProgress.dismiss();
            mProgress = null;
        }
    }

    private static long sinceRequest() {
        try {
            return System.currentTimeMillis() - Long.parseLong(SystemProperties.get(PROP_ON, "0"));
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }

    private void updateViews(String s) {
        if (mStatus != null) mStatus.setSummary(stateText(s));
        if (mOpen != null) mOpen.setEnabled(launchIntent() != null);
    }

    private static int stateText(String s) {
        switch (s) {
            case "requested": return R.string.lockscreen_state_requested;
            case "installing": return R.string.lockscreen_state_installing;
            case "restart": return R.string.lockscreen_state_restart;
            case "active": return R.string.lockscreen_state_active;
            case "failed": return R.string.lockscreen_state_failed;
            case "install_failed": return R.string.lockscreen_state_install_failed;
            case "no_vector": return R.string.lockscreen_state_no_vector;
            case "no_ksu": return R.string.lockscreen_state_no_ksu;
            case "removing": return R.string.lockscreen_state_removing;
            default: return R.string.lockscreen_state_off;
        }
    }

    private Intent launchIntent() {
        final Context c = getContext();
        return c == null ? null : c.getPackageManager().getLaunchIntentForPackage(CAVEART);
    }

    private void openCaveArt() {
        final Intent i = launchIntent();
        if (i != null) startActivity(i);
    }

    private void askRestart(int message) {
        final Context c = getContext();
        if (c == null) return;
        new AlertDialog.Builder(c)
                .setTitle(R.string.lockscreen_restart_title)
                .setMessage(message)
                .setPositiveButton(R.string.lockscreen_restart_now, (d, w) -> {
                    final PowerManager pm = c.getSystemService(PowerManager.class);
                    // reboot() blocks until the tablet goes down: not on the UI thread.
                    if (pm != null) {
                        new Thread(() -> pm.reboot(null), "lockscreen-reboot").start();
                    }
                })
                .setNegativeButton(R.string.lockscreen_restart_later, null)
                .show();
    }
}
