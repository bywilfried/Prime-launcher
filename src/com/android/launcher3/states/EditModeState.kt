/*
 * Copyright (C) 2023 The Android Open Source Project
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
package com.android.launcher3.states

import android.content.Context
import com.android.launcher3.Flags.enableScalingRevealHomeAnimation
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.R
import com.android.launcher3.logging.StatsLogManager
import com.android.launcher3.views.ActivityContext

/** Edit state for managing the workspace pages. */
class EditModeState(id: Int) : LauncherState(id, StatsLogManager.LAUNCHER_STATE_HOME, STATE_FLAGS) {

    companion object {
        const val DEPTH_15_PERCENT = 0.15f

        private val STATE_FLAGS =
            (FLAG_MULTI_PAGE or
                FLAG_WORKSPACE_INACCESSIBLE or
                FLAG_DISABLE_RESTORE or
                FLAG_WORKSPACE_HAS_BACKGROUNDS)

        private fun getEditModeWorkspaceVerticalBounds(launcher: Launcher): Pair<Float, Float> {
            val grid = launcher.deviceProfile
            val controlsHeight = launcher.resources.getDimensionPixelSize(R.dimen.edit_mode_page_control_size)
            val gap = launcher.resources.getDimensionPixelSize(R.dimen.edit_mode_workspace_bottom_gap)
            val top = (grid.getInsets().top + controlsHeight + gap).toFloat()
            val hotseat = launcher.hotseat
            val dockTop =
                if (!grid.isVerticalBarLayout && hotseat.top > 0) {
                    hotseat.top.toFloat()
                } else {
                    grid.getCellLayoutSpringLoadShrunkBottom(launcher)
                }
            val indicator = launcher.workspace.pageIndicator
            val controlsBottom =
                if (indicator != null && indicator.isShown && indicator.top > top) {
                    minOf(dockTop, indicator.top.toFloat())
                } else {
                    dockTop
                }
            return top to (controlsBottom - controlsHeight - gap)
        }

        private fun getEditModeWorkspaceScale(
            launcher: Launcher,
            top: Float,
            bottom: Float,
        ): Float {
            val grid = launcher.deviceProfile
            var scale = (bottom - top) / launcher.workspace.getChildAt(0).height.toFloat()
            scale = scale.coerceIn(0.1f, 1f)

            val workspaceWidth = grid.deviceProperties.availableWidthPx
            val scaledWorkspaceWidth = workspaceWidth * scale
            val maxAvailableWidth =
                workspaceWidth - (2 * grid.workspaceSpringLoadedMinNextPageVisiblePx)
            if (scaledWorkspaceWidth > maxAvailableWidth) {
                scale *= maxAvailableWidth / scaledWorkspaceWidth
            }
            return scale
        }

        private fun getEditModeWorkspaceScaleAndTranslation(
            launcher: Launcher,
        ): ScaleAndTranslation {
            val ws = launcher.workspace
            val page = ws.getChildAt(0)
            if (page == null || page.height == 0) {
                return ScaleAndTranslation(1f, 0f, 0f)
            }

            val (top, bottom) = getEditModeWorkspaceVerticalBounds(launcher)
            val scale = getEditModeWorkspaceScale(launcher, top, bottom)

            val untransformedCenter = page.top + page.height / 2f
            val scaledCenter = ws.top + ws.pivotY + (untransformedCenter - ws.pivotY) * scale
            return ScaleAndTranslation(scale, 0f, (top + bottom) / 2f - scaledCenter)
        }
    }

    override fun getTransitionDuration(context: ActivityContext, isToState: Boolean) = 150

    override fun <T> getDepthUnchecked(context: T): Float where T : Context?, T : ActivityContext? {
        if (enableScalingRevealHomeAnimation()) {
            return DEPTH_15_PERCENT
        } else {
            return 0.5f
        }
    }

    override fun getWorkspaceScaleAndTranslation(launcher: Launcher): ScaleAndTranslation =
        getEditModeWorkspaceScaleAndTranslation(launcher)

    override fun getHotseatScaleAndTranslation(launcher: Launcher): ScaleAndTranslation =
        ScaleAndTranslation(1f, 0f, 0f)

    override fun getWorkspaceBackgroundAlpha(launcher: Launcher): Float {
        return 0.2f
    }

    override fun onLeavingState(launcher: Launcher?, toState: LauncherState?) {
        // cleanup any changes to workspace
    }
}
