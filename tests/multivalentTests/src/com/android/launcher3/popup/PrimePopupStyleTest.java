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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.LinearLayout;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import com.android.launcher3.shortcuts.DeepShortcutView;
import com.android.launcher3.util.Themes;

import org.junit.Test;
import org.junit.runner.RunWith;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PrimePopupStyleTest {

    private final Context mContext = ApplicationProvider.getApplicationContext();

    @Test
    public void groupHasOneTintedSurfaceAndNoRowGaps() {
        LinearLayout group = new LinearLayout(mContext);
        DeepShortcutView first = addRow(group);
        DeepShortcutView middle = addRow(group);
        DeepShortcutView last = addRow(group);
        int color = 0x80334455;
        float radius = Themes.getDialogCornerRadius(mContext);

        assertTrue(PrimePopupStyle.isActionRowGroup(group));
        PrimePopupStyle.applyActionGroup(group, color);

        GradientDrawable background = (GradientDrawable) group.getBackground();
        assertEquals(color, background.getColor().getDefaultColor());
        assertEquals(radius, background.getCornerRadius(), 0f);
        assertTrue(group.getClipToOutline());
        assertRow(first, radius, 0f);
        assertRow(middle, 0f, 0f);
        assertRow(last, 0f, radius);
    }

    @Test
    public void oneVisibleRowHasAllCornersRounded() {
        LinearLayout group = new LinearLayout(mContext);
        addRow(group).setVisibility(View.GONE);
        DeepShortcutView only = addRow(group);
        addRow(group).setVisibility(View.GONE);
        float radius = Themes.getDialogCornerRadius(mContext);

        PrimePopupStyle.applyActionGroup(group, Color.BLUE);

        assertRow(only, radius, radius);
    }

    @Test
    public void distinctSectionsAreNotFlattened() {
        LinearLayout popup = new LinearLayout(mContext);
        assertFalse(PrimePopupStyle.isActionRowGroup(popup));
        popup.addView(new LinearLayout(mContext));
        popup.addView(new LinearLayout(mContext));
        assertFalse(PrimePopupStyle.isActionRowGroup(popup));
    }

    private DeepShortcutView addRow(LinearLayout group) {
        DeepShortcutView row = new DeepShortcutView(mContext);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(100, 50);
        params.bottomMargin = 7;
        group.addView(row, params);
        row.setElevation(4f);
        return row;
    }

    private void assertRow(DeepShortcutView row, float top, float bottom) {
        GradientDrawable background = (GradientDrawable) row.getBackground();
        assertEquals(Color.TRANSPARENT, background.getColor().getDefaultColor());
        assertArrayEquals(new float[]{top, top, top, top, bottom, bottom, bottom, bottom},
                background.getCornerRadii(), 0f);
        assertEquals(0, ((LinearLayout.LayoutParams) row.getLayoutParams()).bottomMargin);
        assertEquals(0f, row.getElevation(), 0f);
    }
}
