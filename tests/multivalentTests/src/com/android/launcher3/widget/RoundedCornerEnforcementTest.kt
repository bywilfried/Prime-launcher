/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.launcher3.widget

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.whenever

@SmallTest
@RunWith(AndroidJUnit4::class)
class RoundedCornerEnforcementTest {

    @Test
    fun `Widget view has one background`() {
        val mockWidgetView = mock(LauncherAppWidgetHostView::class.java)

        doReturn(android.R.id.background).whenever(mockWidgetView).id

        assertSame(RoundedCornerEnforcement.findBackground(mockWidgetView), mockWidgetView)
    }

    @Test
    fun `Widget opted out of rounded corner enforcement`() {
        val mockView = mock(View::class.java)

        doReturn(android.R.id.background).whenever(mockView).id
        doReturn(true).whenever(mockView).clipToOutline

        assertTrue(RoundedCornerEnforcement.hasAppWidgetOptedOut(mockView))
    }

    @Test
    fun `Compute rect based on widget view with background`() {
        val mockBackgroundView = mock(View::class.java)
        val mockWidgetView = mock(ViewGroup::class.java)
        val testRect = Rect(0, 0, 0, 0)

        doReturn(WIDTH).whenever(mockBackgroundView).width
        doReturn(HEIGHT).whenever(mockBackgroundView).height
        doReturn(LEFT).whenever(mockBackgroundView).left
        doReturn(TOP).whenever(mockBackgroundView).top
        doReturn(mockWidgetView).whenever(mockBackgroundView).parent

        RoundedCornerEnforcement.computeRoundedRectangle(
            mockWidgetView,
            mockBackgroundView,
            testRect,
        )

        assertEquals(Rect(50, 75, 250, 275), testRect)
    }

    @Test
    fun `Configured radius scales with density`() {
        assertEquals(0f, RoundedCornerEnforcement.radiusDpToPx(0, 3f))
        assertEquals(24f, RoundedCornerEnforcement.radiusDpToPx(8, 3f))
        assertEquals(96f, RoundedCornerEnforcement.radiusDpToPx(32, 3f))
    }

    @Test
    fun `Imported radius is clamped to supported range`() {
        assertEquals(0f, RoundedCornerEnforcement.radiusDpToPx(-4, 2f))
        assertEquals(64f, RoundedCornerEnforcement.radiusDpToPx(100, 2f))
    }

    @Test
    fun `Small widget bounds limit actual corner radius`() {
        assertEquals(10f, RoundedCornerEnforcement.clampRadiusToBounds(64f, Rect(0, 0, 20, 100)))
        assertEquals(8f, RoundedCornerEnforcement.clampRadiusToBounds(8f, Rect(0, 0, 20, 100)))
        assertEquals(0f, RoundedCornerEnforcement.clampRadiusToBounds(8f, Rect()))
    }

    companion object {
        const val WIDTH = 200
        const val HEIGHT = 200
        const val LEFT = 50
        const val TOP = 75

    }
}
