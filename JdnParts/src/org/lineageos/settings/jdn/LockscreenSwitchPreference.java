/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings.jdn;

import android.content.Context;
import android.util.AttributeSet;

import androidx.preference.PreferenceViewHolder;
import androidx.preference.SwitchPreference;

/** The Lock screen styles switch, the top row of its card. */
public class LockscreenSwitchPreference extends SwitchPreference {

    private int mGroupPosition = JdnStyle.GROUP_SINGLE;

    public LockscreenSwitchPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void setGroupPosition(int position) {
        if (position != mGroupPosition) {
            mGroupPosition = position;
            notifyChanged();
        }
    }

    @Override
    public void onBindViewHolder(PreferenceViewHolder holder) {
        super.onBindViewHolder(holder);
        JdnRows.styleRow(getContext(), holder, mGroupPosition, true);
    }
}
