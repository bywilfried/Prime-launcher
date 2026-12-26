package app.lawnchair.gestures

import android.graphics.PointF
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.lifecycle.lifecycleScope
import app.lawnchair.LawnchairLauncher
import app.lawnchair.gestures.config.GestureHandlerConfig
import app.lawnchair.preferences2.PreferenceManager2
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.LauncherState
import com.android.launcher3.Utilities
import com.android.launcher3.touch.BothAxesSwipeDetector
import com.android.launcher3.util.TouchController
import kotlin.math.absoluteValue
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

class VerticalSwipeTouchController(
    private val launcher: LawnchairLauncher,
    private val gestureController: GestureController,
) : TouchController,
    BothAxesSwipeDetector.Listener {

    private val prefs = PreferenceManager2.getInstance(launcher)
    private val detector = BothAxesSwipeDetector(launcher, this)

    private var overrideSwipeUp = false
    private var overrideSwipeDown = false
    private var overrideTwoFingerSwipeUp = false
    private var overrideTwoFingerSwipeDown = false

    private var noIntercept = false
    private var currentMillis = 0L
    private var currentVelocity = 0f
    private var currentDisplacement = 0f

    private var pointerCount = 0
    private var maxPointerCount = 0
    private var triggered = false
    private val touchSlop = ViewConfiguration.get(launcher).scaledTouchSlop
    private var downOnPagedDock = false
    private var downX = 0f
    private var downY = 0f

    init {
        launcher.lifecycleScope.launch {
            prefs.swipeUpGestureHandler.get()
                .onEach { overrideSwipeUp = it != prefs.swipeUpGestureHandler.defaultValue }
                .launchIn(this)
            prefs.swipeDownGestureHandler.get()
                .onEach { overrideSwipeDown = it != prefs.swipeDownGestureHandler.defaultValue }
                .launchIn(this)
            // Override when a custom gesture handler is configured, as launcher does not handle these by default
            prefs.twoFingerSwipeUpGestureHandler.get()
                .onEach { overrideTwoFingerSwipeUp = it !is GestureHandlerConfig.NoOp }
                .launchIn(this)
            prefs.twoFingerSwipeDownGestureHandler.get()
                .onEach { overrideTwoFingerSwipeDown = it !is GestureHandlerConfig.NoOp }
                .launchIn(this)
        }
    }

    override fun onControllerInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            maxPointerCount = 1
            currentMillis = 0L
            currentVelocity = 0f
            currentDisplacement = 0f
            downOnPagedDock = false
            noIntercept = !canInterceptTouch(ev)
            if (noIntercept) {
                return false
            }
            downOnPagedDock = isOnPagedDock(ev)
            downX = ev.x
            downY = ev.y
            detector.setDetectableScrollConditions(getSwipeDirection(), false)
        } else if (ev.actionMasked == MotionEvent.ACTION_MOVE && ev.pointerCount == 1 &&
            maxPointerCount == 1 && downOnPagedDock && !noIntercept &&
            HorizontalSwipeFilter.isHorizontalSwipe(ev.x - downX, ev.y - downY, touchSlop / 2f)
        ) {
            noIntercept = true
            val cancel = MotionEvent.obtain(ev)
            cancel.action = MotionEvent.ACTION_CANCEL
            detector.onTouchEvent(cancel)
            cancel.recycle()
        }
        if (noIntercept) {
            return false
        }
        onControllerTouchEvent(ev)
        return detector.isDraggingOrSettling
    }

    override fun onControllerTouchEvent(ev: MotionEvent): Boolean {
        // We don't need to check when the pointer count changes during a swipe
        pointerCount = ev.pointerCount
        maxPointerCount = maxOf(maxPointerCount, ev.pointerCount)
        return detector.onTouchEvent(ev)
    }

    private fun isOnPagedDock(ev: MotionEvent): Boolean {
        val hotseat = launcher.hotseat ?: return false
        return hotseat.pagedView.isPagingEnabled && launcher.dragLayer.isEventOverView(hotseat, ev)
    }

    private fun canInterceptTouch(ev: MotionEvent): Boolean {
        if ((ev.edgeFlags and Utilities.EDGE_NAV_BAR) != 0) {
            return false
        }
        // LC: Icon Swipe Gestures (For vertical gestures)
        val isIconSwipe = launcher.workspace?.let {
            val coord = floatArrayOf(ev.x, ev.y)
            launcher.dragLayer.mapCoordInSelfToDescendant(it, coord)
            it.isTouchOnIconWithSwipeGesture(coord[0], coord[1], true)
        } ?: false
        if (isIconSwipe) {
            return false
        }
        // FolderIcon owns long-press -> drag. If this controller arms on the same ACTION_DOWN,
        // it can become DragLayer's active controller before the folder starts dragging, which
        // either triggers the configured vertical gesture or starves DragController of MOVE events.
        val isWorkspaceFolder = launcher.workspace?.let { workspace ->
            val coord = floatArrayOf(ev.x, ev.y)
            launcher.dragLayer.mapCoordInSelfToDescendant(workspace, coord)
            // getPageAt(currentPage) is not reliable while Workspace is between pages / settling.
            // Hit-test every visible CellLayout in Workspace coordinates instead.
            (0 until workspace.childCount).any { pageIndex ->
                val cell = workspace.getChildAt(pageIndex) as? com.android.launcher3.CellLayout
                    ?: return@any false
                val container = cell.shortcutsAndWidgets
                (0 until container.childCount).any { index ->
                    val child = container.getChildAt(index)
                    if (child !is FolderIcon || child.visibility != android.view.View.VISIBLE) {
                        return@any false
                    }
                    val location = IntArray(2)
                    child.getLocationInWindow(location)
                    val dragLayerLocation = IntArray(2)
                    launcher.dragLayer.getLocationInWindow(dragLayerLocation)
                    val x = ev.x + dragLayerLocation[0]
                    val y = ev.y + dragLayerLocation[1]
                    x >= location[0] && x < location[0] + child.width &&
                        y >= location[1] && y < location[1] + child.height
                }
            }
        } ?: false
        if (isWorkspaceFolder) {
            return false
        }
        return AbstractFloatingView.getTopOpenView(launcher) == null &&
            launcher.isInState(LauncherState.NORMAL)
    }

    override fun onDragStart(start: Boolean) {
        triggered = false
        currentMillis = 0L
        currentVelocity = 0f
        currentDisplacement = 0f
    }

    override fun onDrag(displacement: PointF, motionEvent: MotionEvent): Boolean {
        if (triggered) return true
        maxPointerCount = maxOf(maxPointerCount, motionEvent.pointerCount)
        val velocity = computeVelocity(displacement.y - currentDisplacement, motionEvent.eventTime)
        currentDisplacement = displacement.y
        // Fast flicks may deliver very few MOVE samples. Accept distance as well as speed.
        if (velocity.absoluteValue > TRIGGER_VELOCITY ||
            displacement.y.absoluteValue > 28f * launcher.resources.displayMetrics.density
        ) {
            triggered = true
            if (displacement.y < 0) {
                if (maxPointerCount == 1) {
                    gestureController.onSwipeUp()
                } else if (maxPointerCount == 2) {
                    gestureController.onTwoFingerSwipeUp()
                }
            } else {
                if (pointerCount == 1) {
                    gestureController.onSwipeDown()
                } else if (pointerCount == 2) {
                    gestureController.onTwoFingerSwipeDown()
                }
            }
        }
        return true
    }

    override fun onDragEnd(velocity: PointF) {
        detector.finishedScrolling()
    }

    private fun getSwipeDirection(): Int {
        var directions = 0
        if (overrideSwipeUp || overrideTwoFingerSwipeUp) {
            directions = directions or BothAxesSwipeDetector.DIRECTION_UP
        }
        if (overrideSwipeDown || overrideTwoFingerSwipeDown) {
            directions = directions or BothAxesSwipeDetector.DIRECTION_DOWN
        }
        return directions
    }

    private fun computeVelocity(delta: Float, millis: Long): Float {
        val previousMillis = currentMillis
        currentMillis = millis

        val deltaTimeMillis = (currentMillis - previousMillis).toFloat()
        val velocity = if (deltaTimeMillis > 0) delta / deltaTimeMillis else 0f
        currentVelocity = if (currentVelocity.absoluteValue < 0.001f) {
            velocity
        } else {
            val alpha = computeDampeningFactor(deltaTimeMillis)
            Utilities.mapRange(alpha, currentVelocity, velocity)
        }
        return currentVelocity
    }

    /**
     * Returns a time-dependent dampening factor using delta time.
     */
    private fun computeDampeningFactor(deltaTime: Float): Float {
        return deltaTime / (SCROLL_VELOCITY_DAMPENING_RC + deltaTime)
    }

    companion object {
        private const val SCROLL_VELOCITY_DAMPENING_RC = 1000f / (2f * Math.PI.toFloat() * 10f)
        private const val TRIGGER_VELOCITY = 1.35f
    }
}
