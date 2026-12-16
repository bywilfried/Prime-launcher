package app.lawnchair

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import java.util.WeakHashMap

/** Opt-in local diagnostic journal. No app names, titles or user content. */
object HomeScreenDiagnostics {
    private const val PREFS = "prime_home_screen_diagnostics"
    private const val MAX_CHARS = 100_000
    private val processStart = SystemClock.elapsedRealtime()
    private val main = Handler(Looper.getMainLooper())
    private val sessions = WeakHashMap<LawnchairLauncher, Long>()
    private val pauses = WeakHashMap<LawnchairLauncher, Long>()
    private var exitRecorded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("enabled", enabled).apply()
        if (enabled) event(context, "audit.enabled")
    }

    @JvmStatic
    @Synchronized
    fun event(context: Context, message: String) {
        if (!enabled(context)) return
        val p = prefs(context)
        val line = "${System.currentTimeMillis()} uptime=${SystemClock.elapsedRealtime()} pid=${Process.myPid()} instance=${System.identityHashCode(context)} $message\n"
        val combined = p.getString("trace", "").orEmpty() + line
        val bounded = if (combined.length > MAX_CHARS) combined.takeLast(MAX_CHARS).substringAfter('\n', "") else combined
        p.edit().putString("trace", bounded).apply()
    }

    @Synchronized
    fun clear(context: Context) {
        prefs(context).edit().remove("trace").apply()
    }

    fun report(context: Context): String {
        val power = context.getSystemService(PowerManager::class.java)
        return "Prime home screen diagnostics\nAndroid ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT} ${Build.MANUFACTURER} ${Build.MODEL}\nPackage ${context.packageName}\nBattery exemption: ${power?.isIgnoringBatteryOptimizations(context.packageName)}\n" +
            prefs(context).getString("trace", "").orEmpty()
    }

    fun pause(launcher: LawnchairLauncher) {
        sessions.remove(launcher)
        if (!enabled(launcher)) return
        pauses[launcher] = SystemClock.elapsedRealtime()
        event(launcher, "activity.pause")
    }

    fun resume(launcher: LawnchairLauncher) {
        if (!enabled(launcher)) return
        val now = SystemClock.elapsedRealtime()
        sessions[launcher] = now
        event(launcher, "activity.resume processAgeMs=${now - processStart} backgroundMs=${pauses.remove(launcher)?.let { now - it }}")
        if (Build.VERSION.SDK_INT >= 30 && !exitRecorded) {
            exitRecorded = true
            val app = launcher.applicationContext
            Thread {
                try {
                    val manager = app.getSystemService(ActivityManager::class.java)
                    manager?.getHistoricalProcessExitReasons(app.packageName, 0, 3)?.forEach {
                        event(app, "previous.exit pid=${it.pid} reason=${it.reason} timestamp=${it.timestamp} pssKb=${it.pss}")
                    }
                } catch (_: Exception) {
                    event(app, "previous.exit unavailable")
                }
            }.start()
        }
    }

    private fun snapshot(launcher: LawnchairLauncher): String {
        val workspace = launcher.workspace
        val dock = launcher.hotseat
        fun viewState(view: View?) = if (view == null) "null" else
            "shown=${view.isShown},visibility=${view.visibility},alpha=${view.alpha},size=${view.width}x${view.height}"
        return "loading=${launcher.isWorkspaceLoading} state=${launcher.stateManager.state} pages=${workspace?.childCount} workspace[${viewState(workspace)}] dock[${viewState(dock)}]"
    }

    fun observe(launcher: LawnchairLauncher) {
        val start = sessions[launcher] ?: return
        event(launcher, "resume.end +${SystemClock.elapsedRealtime() - start}ms ${snapshot(launcher)}")
        val root = launcher.dragLayer
        val observer = root.viewTreeObserver
        val listener = object : ViewTreeObserver.OnDrawListener {
            private var seen = false
            override fun onDraw() {
                if (seen) return
                seen = true
                val elapsed = SystemClock.elapsedRealtime() - start
                root.post {
                    if (observer.isAlive) observer.removeOnDrawListener(this)
                    if (sessions[launcher] == start) event(launcher, "first.draw +${elapsed}ms ${snapshot(launcher)}")
                }
            }
        }
        observer.addOnDrawListener(listener)
        main.postDelayed({
            if (observer.isAlive) observer.removeOnDrawListener(listener)
        }, 3500)
        var previous = ""
        var last = SystemClock.elapsedRealtime()
        val sample = object : Runnable {
            override fun run() {
                if (sessions[launcher] != start || !enabled(launcher)) return
                val now = SystemClock.elapsedRealtime()
                val current = snapshot(launcher)
                val gap = now - last
                if (gap > 250) event(launcher, "main.callback.delay ${gap}ms (expected 100ms)")
                if (current != previous) {
                    event(launcher, "sample +${now - start}ms $current")
                    previous = current
                }
                last = now
                if (now - start < 3000) main.postDelayed(this, 100)
                else event(launcher, "observation.end +${now - start}ms")
            }
        }
        main.post(sample)
    }
}
