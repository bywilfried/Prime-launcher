package app.lawnchair.views

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnPreDraw
import app.lawnchair.theme.ThemeColorRole
import app.lawnchair.theme.ThemeColors
import app.lawnchair.theme.ThemeProfile
import app.lawnchair.theme.effectiveThemeVariant
import com.android.app.animation.Interpolators
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.Workspace
import com.android.launcher3.logging.StatsLogManager.LauncherEvent
import com.android.launcher3.views.OptionsPopupView
import kotlin.math.abs

/** Places edit controls over the live Workspace previews in DragLayer coordinates. */
class EditModePageControls(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {

    private val launcher = Launcher.fromContext<Launcher>(context)
    private val homeButtons = mutableMapOf<View, ImageButton>()
    private val animatedPages = mutableSetOf<View>()
    private val buttonSize = resources.getDimensionPixelSize(R.dimen.edit_mode_page_control_size)
    private val pageBounds = Rect()
    private val lastPanelBounds = Rect()
    private val updateControls = ViewTreeObserver.OnPreDrawListener {
        refresh()
        true
    }

    private var workspace: Workspace<*>? = null
    private var movingPage: View? = null
    private var menu: OptionsPopupView<Launcher>? = null
    private var confirmation: AlertDialog? = null
    private var animationGeneration = 0

    private val addButton = iconButton(R.drawable.ic_plus, R.string.edit_mode_add_page, size = 72, padding = 12) {
        workspace?.addPageFromEditMode()
    }
    private val leftButton = iconButton(R.drawable.ic_chevron_start, R.string.edit_mode_move_page_left) {
        movePage(if (layoutDirection == LAYOUT_DIRECTION_RTL) 1 else -1)
    }.apply { layoutDirection = LAYOUT_DIRECTION_LTR }
    private val rightButton = iconButton(R.drawable.ic_chevron_end, R.string.edit_mode_move_page_right) {
        movePage(if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1)
    }.apply { layoutDirection = LAYOUT_DIRECTION_LTR }
    private val doneButton = TextView(context).apply {
        text = context.getString(R.string.edit_mode_move_page_done)
        gravity = Gravity.CENTER
        minHeight = buttonSize
        setPadding(dp(16), 0, dp(16), 0)
        isFocusable = true
        setOnClickListener {
            movingPage = null
            refresh()
        }
        addView(this, LayoutParams(LayoutParams.WRAP_CONTENT, buttonSize))
    }

    fun showForEditMode(workspace: Workspace<*>) {
        if (this.workspace != null) return
        this.workspace = workspace
        applyColors(doneButton)
        visibility = VISIBLE
        viewTreeObserver.addOnPreDrawListener(updateControls)
        refresh()
    }

    fun hideForEditMode() {
        val ws = workspace ?: return
        workspace = null
        viewTreeObserver.removeOnPreDrawListener(updateControls)
        menu?.close(false)
        menu = null
        confirmation?.dismiss()
        confirmation = null
        movingPage = null
        animationGeneration++
        animatedPages.toList().forEach { page ->
            page.animate().cancel()
            page.translationX = 0f
        }
        animatedPages.clear()
        homeButtons.values.forEach(::removeView)
        homeButtons.clear()
        visibility = GONE
        ws.hideEditModeAddPage()
    }

    fun showPageMenu(x: Float, y: Float): Boolean {
        val ws = workspace ?: return false
        if (!ws.canEditHomePages()) return false
        val point = floatArrayOf(x, y)
        launcher.dragLayer.getDescendantCoordRelativeToSelf(ws, point)
        val starts = ws.reorderablePageGroupStarts
        for (index in 0 until starts.size()) {
            val page = ws.getChildAt(starts[index])
            getGroupBounds(ws, starts[index])
            if (pageBounds.contains(point[0].toInt(), point[1].toInt())) {
                return showPageMenu(page, RectF(point[0], point[1], point[0], point[1]))
            }
        }
        return false
    }

    private fun showPageMenu(page: View, bounds: RectF): Boolean {
        val ws = workspace ?: return false
        if (!ws.canEditHomePages() || groupIndex(ws, page) < 0) return false
        menu?.close(false)
        val options = buildList {
            if (ws.reorderablePageGroupStarts.size() > 1) {
                add(
                    OptionsPopupView.OptionItem(context, R.string.edit_mode_move_page, R.drawable.ic_edit, LauncherEvent.IGNORE) {
                        if (ws.canEditHomePages() && groupIndex(ws, page) >= 0) {
                            movingPage = page
                            ws.snapToPage(ws.indexOfChild(page))
                            refresh()
                        }
                        true
                    },
                )
            }
            add(
                OptionsPopupView.OptionItem(context, R.string.edit_mode_delete_page, R.drawable.ic_remove_no_shadow, LauncherEvent.IGNORE) {
                    confirmDeletion(ws, page)
                    true
                },
            )
        }
        menu = OptionsPopupView.show<Launcher>(launcher, bounds, options, true)
        return true
    }

    private fun confirmDeletion(ws: Workspace<*>, page: View) {
        if (!ws.canEditHomePages()) return
        val index = groupIndex(ws, page)
        if (index < 0) return
        val canDelete = ws.reorderablePageGroupStarts.size() > 1
        val message = when {
            !canDelete -> R.string.edit_mode_last_page
            ws.pageGroupHasItems(index) -> R.string.edit_mode_delete_page_with_items
            else -> R.string.edit_mode_delete_page_confirm
        }
        confirmation?.dismiss()
        val builder = AlertDialog.Builder(launcher)
            .setTitle(R.string.edit_mode_delete_page)
            .setMessage(message)
        if (canDelete) {
            builder.setNegativeButton(android.R.string.cancel, null)
            builder.setPositiveButton(R.string.delete) { _, _ ->
                if (ws.deletePageGroup(groupIndex(ws, page))) {
                    if (movingPage === page) movingPage = null
                    refresh()
                }
            }
        } else {
            builder.setPositiveButton(android.R.string.ok, null)
        }
        confirmation = builder.show()
    }

    private fun refresh() {
        val ws = workspace ?: return
        val canEdit = ws.canEditHomePages()
        if (canEdit && (ws.editModeAddPageIndex < 0 || ws.reorderablePageGroupStarts.isEmpty)) {
            ws.showEditModeAddPage()
        }

        val starts = ws.reorderablePageGroupStarts
        val pages = (0 until starts.size()).map { ws.getChildAt(starts[it]) }
        for (page in homeButtons.keys - pages.toSet()) {
            removeView(homeButtons.remove(page))
        }
        val home = ws.defaultPageGroupIndex
        for ((index, page) in pages.withIndex()) {
            val button = homeButtons.getOrPut(page) { createHomeButton(page) }
            val selected = index == home
            if (button.tag != selected) {
                button.tag = selected
                button.isSelected = selected
                button.setImageResource(if (selected) R.drawable.ic_edit_mode_home_filled else R.drawable.ic_home_screen)
                button.contentDescription = context.getString(
                    if (selected) R.string.edit_mode_page_strip_home_selected else R.string.edit_mode_page_strip_set_home,
                )
            }
            button.isEnabled = canEdit
            button.alpha = if (canEdit) 1f else 0.6f
            getGroupBounds(ws, starts[index])
            val centerY = if (pageBounds.top - top >= buttonSize + dp(4)) {
                pageBounds.top - buttonSize / 2f - dp(4)
            } else {
                maxOf(pageBounds.top, top) + buttonSize / 2f + dp(4)
            }
            place(button, pageBounds.exactCenterX(), centerY, !pageBounds.isEmpty)
        }

        val addIndex = ws.editModeAddPageIndex
        if (canEdit && addIndex >= 0) {
            getGroupBounds(ws, addIndex)
            place(addButton, pageBounds.exactCenterX(), pageBounds.exactCenterY(), true)
        } else {
            addButton.visibility = INVISIBLE
        }

        val movingIndex = movingPage?.let(pages::indexOf) ?: -1
        if (!canEdit || movingIndex < 0) {
            if (movingIndex < 0) movingPage = null
            leftButton.visibility = INVISIBLE
            rightButton.visibility = INVISIBLE
            doneButton.visibility = INVISIBLE
            return
        }
        getGroupBounds(ws, starts[movingIndex])
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val half = buttonSize / 2f
        val centerY = pageBounds.exactCenterY()
        val leftX = pageBounds.left.toFloat().coerceAtLeast(left + half)
        val rightX = pageBounds.right.toFloat().coerceAtMost(right - half)
        place(leftButton, leftX, centerY, if (rtl) movingIndex < pages.lastIndex else movingIndex > 0)
        place(rightButton, rightX, centerY, if (rtl) movingIndex > 0 else movingIndex < pages.lastIndex)
        // The confirmation control only needs space inside the preview while moving a page.
        place(doneButton, left + width / 2f, pageBounds.bottom - half - dp(8), true)
    }

    private fun createHomeButton(page: View): ImageButton =
        iconButton(R.drawable.ic_home_screen, R.string.edit_mode_page_strip_set_home) {
            workspace?.let { ws ->
                ws.setDefaultPageForReorderableGroup(groupIndex(ws, page))
                refresh()
            }
        }.apply {
            setOnLongClickListener {
                launcher.dragLayer.getDescendantRectRelativeToSelf(this, pageBounds)
                showPageMenu(page, RectF(pageBounds))
            }
        }

    private fun movePage(direction: Int) {
        val ws = workspace ?: return
        val page = movingPage ?: return
        val index = groupIndex(ws, page)
        if (index < 0 || !ws.canEditHomePages()) return
        val destination = index + direction
        if (destination !in 0 until ws.reorderablePageGroupStarts.size()) return

        val positions = (0 until ws.childCount).associate { childIndex ->
            val child = ws.getChildAt(childIndex)
            launcher.dragLayer.getDescendantRectRelativeToSelf(child, pageBounds)
            child to pageBounds.left
        }
        val generation = ++animationGeneration
        if (!ws.moveReorderablePageGroup(index, destination)) return
        doOnPreDraw {
            if (generation != animationGeneration) return@doOnPreDraw
            for ((child, oldLeft) in positions) {
                if (child.parent !== ws) continue
                child.animate().cancel()
                child.translationX = 0f
                val scale = launcher.dragLayer.getDescendantRectRelativeToSelf(child, pageBounds)
                val delta = oldLeft - pageBounds.left
                if (scale <= 0f || abs(delta) < 1) continue
                animatedPages.add(child)
                child.translationX = delta / scale
                child.animate()
                    .translationX(0f)
                    .setDuration(220)
                    .setInterpolator(Interpolators.DECELERATE_2)
                    .withEndAction { animatedPages.remove(child) }
                    .start()
            }
            refresh()
        }
        refresh()
    }

    private fun groupIndex(ws: Workspace<*>, page: View): Int =
        ws.reorderablePageGroupStarts.indexOf(ws.indexOfChild(page))

    private fun getGroupBounds(ws: Workspace<*>, start: Int) {
        launcher.dragLayer.getDescendantRectRelativeToSelf(ws.getChildAt(start), pageBounds)
        if (ws.panelCount > 1 && start + ws.panelCount <= ws.childCount) {
            launcher.dragLayer.getDescendantRectRelativeToSelf(ws.getChildAt(start + ws.panelCount - 1), lastPanelBounds)
            pageBounds.union(lastPanelBounds)
        }
    }

    private fun place(view: View, centerX: Float, centerY: Float, visible: Boolean) {
        val halfWidth = view.measuredWidth / 2f
        val halfHeight = view.measuredHeight / 2f
        val x = centerX - left
        val y = centerY - top
        val fitsHorizontally = x >= halfWidth && x <= width - halfWidth
        val fitsVertically = y >= halfHeight && y <= height - halfHeight
        view.visibility = if (visible && fitsHorizontally && fitsVertically) VISIBLE else INVISIBLE
        view.translationX = x - halfWidth - view.left
        view.translationY = y - halfHeight - view.top
    }

    private fun iconButton(icon: Int, label: Int, size: Int = 48, padding: Int = 12, action: () -> Unit): ImageButton =
        ImageButton(context).apply {
            setImageResource(icon)
            contentDescription = context.getString(label)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
            setOnClickListener { action() }
            applyColors(this)
            addView(this, LayoutParams(dp(size), dp(size)))
        }

    private fun applyColors(view: View) {
        val profile = ThemeProfile.current(context)
        val variant = context.effectiveThemeVariant()
        val surface = ThemeColors.resolve(context, profile, ThemeColorRole.HOME_POPUP_BACKGROUND, variant)
        val textRole = if (view is ImageButton) ThemeColorRole.HOME_POPUP_ICON else ThemeColorRole.HOME_POPUP_TEXT
        val foreground = ThemeColors.resolve(context, profile, textRole, variant)
        val shape = GradientDrawable().apply {
            cornerRadius = buttonSize / 2f
            setColor(surface)
        }
        view.background = RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(foreground, 38)),
            shape,
            null,
        )
        when (view) {
            is ImageButton -> view.imageTintList = ColorStateList.valueOf(foreground)
            is TextView -> view.setTextColor(foreground)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
