/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings.jdn;

import android.content.Context;
import android.util.AttributeSet;

import androidx.preference.Preference;
import androidx.preference.PreferenceViewHolder;

/** A plain row of the Lock screen styles card (status, open CaveArt), drawn as part of it. */
public class LockscreenRowPreference extends Preference {

    private int mGroupPosition = JdnStyle.GROUP_SINGLE;

    public LockscreenRowPreference(Context context, AttributeSet attrs) {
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
        JdnRows.styleRow(getContext(), holder, mGroupPosition, isSelectable());
    }
}
