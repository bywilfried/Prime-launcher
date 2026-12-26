package app.lawnchair.gestures

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Surface
import app.lawnchair.LawnchairLauncher
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.DropTarget
import com.android.launcher3.LauncherState
import com.android.launcher3.dragndrop.DragController
import com.android.launcher3.dragndrop.DragOptions
import kotlin.math.abs

/**
 * One page per deliberate tilt, relative to the user's natural holding position.
 * Sensors are registered only while the launcher is active and the selected mode applies.
 */
class PrimeTiltController(private val launcher: LawnchairLauncher) :
    SensorEventListener, DragController.DragListener {

    private val prefs = PreferenceManager2.getInstance(launcher)
    private val sensors = launcher.getSystemService(SensorManager::class.java)
    private val gravity = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var resumed = false
    private var registered = false
    private var dragging = false
    private var permittedDrag = false
    private var rotation = -1
    private var baseline: Float? = null
    private var filtered = 0f
    private val detector = TiltPageDetector()

    fun start() {
        if (resumed) return
        resumed = true
        dragging = launcher.dragController.isDragging
        permittedDrag = false
        launcher.dragController.addDragListener(this)
        refresh()
    }

    fun stop() {
        if (!resumed) return
        resumed = false
        launcher.dragController.removeDragListener(this)
        dragging = false
        permittedDrag = false
        unregister()
    }

    override fun onDragStart(dragObject: DropTarget.DragObject, options: DragOptions) {
        dragging = true
        permittedDrag = !options.isAccessibleDrag && !options.isKeyboardDrag
        unregister()
        refresh()
    }

    override fun onDragEnd() {
        dragging = false
        permittedDrag = false
        unregister()
        launcher.workspace.post { refresh() }
    }

    private fun wantsSensor(): Boolean {
        if (!resumed || !launcher.hasWindowFocus() || launcher.isWorkspaceLoading) return false
        return if (dragging || launcher.dragController.isDragging) {
            permittedDrag && prefs.primeTiltWhileDragging.firstCached(prefs) &&
                (launcher.isInState(LauncherState.NORMAL) ||
                    launcher.isInState(LauncherState.SPRING_LOADED) ||
                    launcher.isInState(LauncherState.EDIT_MODE))
        } else {
            prefs.primeTiltNavigation.firstCached(prefs) && launcher.isInState(LauncherState.NORMAL)
        }
    }

    fun refresh() {
        if (!wantsSensor()) {
            unregister()
            return
        }
        if (registered) return
        val manager = sensors ?: return
        reset()
        registered = gravity?.let {
            manager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        } == true || accelerometer?.let {
            manager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        } == true
    }

    private fun unregister() {
        if (registered) sensors?.unregisterListener(this)
        registered = false
        reset()
    }

    private fun reset() {
        baseline = null
        filtered = 0f
        rotation = -1
        detector.reset()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!wantsSensor()) {
            unregister()
            return
        }
        val pager = launcher.workspace ?: return
        if (pager.pageCount < 2 || pager.isSwitchingState ||
            (!dragging && (pager.isHandlingTouch || AbstractFloatingView.getTopOpenView(launcher) != null))
        ) {
            reset()
            return
        }
        if (pager.isPageInTransition) return
        val currentRotation = pager.display?.rotation ?: return
        if (rotation != currentRotation) {
            reset()
            rotation = currentRotation
        }
        val x = event.values[0]
        val y = event.values[1]
        val reading = when (currentRotation) {
            Surface.ROTATION_90 -> y
            Surface.ROTATION_180 -> -x
            Surface.ROTATION_270 -> -y
            else -> x
        } / SensorManager.GRAVITY_EARTH
        if (!reading.isFinite()) return
        val neutral = baseline
        if (neutral == null) {
            // Calibrate against the holding angle when browsing/dragging begins.
            baseline = reading
            return
        }
        filtered = 0.65f * filtered + 0.35f * (reading - neutral)
        val direction = detector.update(
            filtered,
            prefs.primeTiltSensitivity.firstCached(prefs),
            SystemClock.elapsedRealtime(),
        )
        if (direction > 0) pager.scrollLeft()
        else if (direction < 0) pager.scrollRight()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

/** Independent state machine so the cooldown/rearm behavior can be unit tested. */
internal class TiltPageDetector {
    private var armed = true
    private var lastPage = Long.MIN_VALUE
    private var candidate = 0
    private var candidateSince = 0L

    fun reset() {
        armed = true
        lastPage = Long.MIN_VALUE
        candidate = 0
        candidateSince = 0L
    }

    fun update(delta: Float, sensitivity: Float, now: Long): Int {
        if (abs(delta) < 0.10f) {
            armed = true
            candidate = 0
            return 0
        }
        if (!armed || (lastPage != Long.MIN_VALUE && now - lastPage < 700L)) return 0
        val threshold = 0.48f - 0.26f * sensitivity.coerceIn(0f, 1f)
        if (abs(delta) < threshold) {
            candidate = 0
            return 0
        }
        val direction = if (delta > 0f) 1 else -1
        if (candidate != direction) {
            candidate = direction
            candidateSince = now
            return 0
        }
        if (now - candidateSince < 120L) return 0
        armed = false
        lastPage = now
        candidate = 0
        return direction
    }
}
