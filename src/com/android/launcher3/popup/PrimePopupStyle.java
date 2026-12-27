/*
 * Copyright (C) 2026 Prime Launcher
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.popup;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;

import com.android.launcher3.R;
import com.android.launcher3.shortcuts.DeepShortcutView;
import com.android.launcher3.util.Themes;

/** Shared surface and row styling for Prime's contextual action menus. */
public final class PrimePopupStyle {

    private PrimePopupStyle() { }

    public static GradientDrawable createSurface(Context context, int color) {
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(color);
        surface.setCornerRadius(Themes.getDialogCornerRadius(context));
        return surface;
    }

    /** Do not flatten containers with headers, spacers, or other kinds of content. */
    public static boolean isActionRowGroup(ViewGroup group) {
        if (group.getChildCount() == 0) return false;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (!(group.getChildAt(i) instanceof DeepShortcutView)) return false;
        }
        return true;
    }

    /**
     * Draw a single color surface behind adjacent action rows. The transparent backgrounds
     * on individual rows still provide the correct outline for their press ripples.
     */
    public static void applyActionGroup(ViewGroup group, int color) {
        group.setBackground(createSurface(group.getContext(), color));
        group.setClipToOutline(true);
        group.setElevation(group.getResources().getDimension(R.dimen.deep_shortcuts_elevation));

        int first = -1;
        int last = -1;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (group.getChildAt(i).getVisibility() == View.VISIBLE) {
                if (first < 0) first = i;
                last = i;
            }
        }

        final float radius = Themes.getDialogCornerRadius(group.getContext());
        for (int i = 0; i < group.getChildCount(); i++) {
            View row = group.getChildAt(i);
            if (row.getLayoutParams() instanceof ViewGroup.MarginLayoutParams margins) {
                margins.bottomMargin = 0;
            }
            row.setElevation(0f);
            float top = i == first ? radius : 0f;
            float bottom = i == last ? radius : 0f;
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(Color.TRANSPARENT);
            mask.setCornerRadii(new float[]{top, top, top, top,
                    bottom, bottom, bottom, bottom});
            row.setBackground(mask);
        }
    }
}
