package app.lawnchair

import android.app.ActivityManager
import android.content.Context
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import java.io.File
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Opt-in local diagnostic journal. No app names, titles or user content. */
object HomeScreenDiagnostics {
    private const val PREFS = "prime_home_screen_diagnostics"
    private const val MAX_CHARS = 160_000
    private val processStart = SystemClock.elapsedRealtime()
    private val main = Handler(Looper.getMainLooper())
    private val sessions = WeakHashMap<LawnchairLauncher, Long>()
    private val pauses = WeakHashMap<LawnchairLauncher, Long>()
    private var exitRecorded = false
    private val memoryWorker = Executors.newSingleThreadExecutor { Thread(it, "PrimeHomeMemory") }
    private val watchdogWorker = Executors.newSingleThreadScheduledExecutor { Thread(it, "PrimeHomeWatchdog") }
    private val journalWorker = Executors.newSingleThreadScheduledExecutor { Thread(it, "PrimeHomeJournal") }
    private var cachedTrace: String? = null
    private var flushScheduled = false
    private var callbacksRegistered = false
    private var lastRoutineMemory = -10_000L
    // Accessed only by memoryWorker.
    private var lastDetailedMemory = -60_000L
    private val watches = WeakHashMap<LawnchairLauncher, ScheduledFuture<*>>()

    @Synchronized
    fun initialize(context: Context) {
        if (!enabled(context) || callbacksRegistered) return
        val app = context.applicationContext
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() {
                if (!enabled(app)) return
                event(app, "memory.low")
                memory(app, "low", true)
            }
            override fun onTrimMemory(level: Int) {
                if (!enabled(app)) return
                val name = when (level) {
                    ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> "RUNNING_MODERATE"
                    ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> "RUNNING_LOW"
                    ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> "RUNNING_CRITICAL"
                    ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> "UI_HIDDEN"
                    ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> "BACKGROUND"
                    ComponentCallbacks2.TRIM_MEMORY_MODERATE -> "MODERATE"
                    ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> "COMPLETE"
                    else -> "UNKNOWN"
                }
                event(app, "memory.trim level=$level name=$name")
                memory(app, "trim.$name", true)
            }
        })
        callbacksRegistered = true
    }

    /** Event-triggered sampling only. No polling/wakeups while the launcher is in background. */
    @Synchronized
    fun memory(context: Context, trigger: String, important: Boolean = false) {
        if (!enabled(context)) return
        val requested = SystemClock.elapsedRealtime()
        if (!important && requested - lastRoutineMemory < 2000) return
        lastRoutineMemory = requested
        val app = context.applicationContext
        val instance = System.identityHashCode(context)
        memoryWorker.execute {
            if (!enabled(app)) return@execute
            val sampled = SystemClock.elapsedRealtime()
            try {
                val manager = app.getSystemService(ActivityManager::class.java)
                val system = ActivityManager.MemoryInfo()
                manager?.getMemoryInfo(system)
                val process = ActivityManager.RunningAppProcessInfo()
                ActivityManager.getMyMemoryState(process)
                val runtime = Runtime.getRuntime()
                val rss = runCatching {
                    File("/proc/self/status").useLines { lines ->
                        lines.firstOrNull { it.startsWith("VmRSS:") }
                            ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()
                    }
                }.getOrNull()
                // Detailed PSS sampling can be costly; throttle independently of lifecycle events.
                val detailed = if (sampled - lastDetailedMemory >= 10_000) {
                    lastDetailedMemory = sampled
                    runCatching {
                        val info = Debug.MemoryInfo()
                        Debug.getMemoryInfo(info)
                        " pssKb=${info.totalPss} privateDirtyKb=${info.totalPrivateDirty}"
                    }.getOrDefault(" pss=unavailable")
                } else " pss=throttled"
                val gc = runCatching { Debug.getRuntimeStat("art.gc.gc-count") }.getOrNull()
                event(app, "memory.sample trigger=$trigger activityInstance=$instance requestedElapsedMs=$requested sampleDelayMs=${sampled - requested} systemAvailKb=${system.availMem / 1024} systemTotalKb=${system.totalMem / 1024} thresholdKb=${system.threshold / 1024} lowMemory=${system.lowMemory} processImportance=${process.importance} lastTrimLevel=${process.lastTrimLevel} javaUsedKb=${(runtime.totalMemory() - runtime.freeMemory()) / 1024} javaCommittedKb=${runtime.totalMemory() / 1024} javaMaxKb=${runtime.maxMemory() / 1024} nativeAllocatedKb=${Debug.getNativeHeapAllocatedSize() / 1024} rssKb=$rss gcCount=$gc$detailed")
            } catch (_: Exception) {
                event(app, "memory.sample unavailable trigger=$trigger activityInstance=$instance")
            }
        }
    }

    private fun stopWatch(launcher: LawnchairLauncher) {
        watches.remove(launcher)?.cancel(false)
    }

    private fun watchMain(launcher: LawnchairLauncher) {
        stopWatch(launcher)
        val app = launcher.applicationContext
        val instance = System.identityHashCode(launcher)
        val started = SystemClock.uptimeMillis()
        val pending = AtomicLong(-1L)
        var lastTrace = -1000L
        var traces = 0
        val task = watchdogWorker.scheduleWithFixedDelay({
            if (!enabled(app)) return@scheduleWithFixedDelay
            val now = SystemClock.uptimeMillis()
            if (now - started > 3500) return@scheduleWithFixedDelay
            val sent = pending.get()
            if (sent == -1L) {
                if (pending.compareAndSet(-1L, now)) {
                    main.post { pending.set(-1L) }
                }
            } else if (now - sent >= 250 && now - lastTrace >= 400 && traces < 4) {
                lastTrace = now
                traces++
                val thread = Looper.getMainLooper().thread
                val stack = thread.stackTrace.take(18).joinToString(" <- ") {
                    "${it.className}.${it.methodName}:${it.lineNumber}"
                }
                event(app, "main.watchdog activityInstance=$instance pendingMs=${now - sent} threadState=${thread.state} stack=$stack")
            }
        }, 0, 100, TimeUnit.MILLISECONDS)
        watches[launcher] = task
        // Cancel on the worker as well, even if main remains blocked.
        watchdogWorker.schedule({ task.cancel(false) }, 3600, TimeUnit.MILLISECONDS)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("enabled", enabled).apply()
        if (enabled) {
            initialize(context)
            event(context, "audit.enabled")
            memory(context, "enabled", true)
        }
    }

    @JvmStatic
    @Synchronized
    fun event(context: Context, message: String) {
        if (!enabled(context)) return
        val p = prefs(context)
        val line = "${System.currentTimeMillis()} uptime=${SystemClock.elapsedRealtime()} pid=${Process.myPid()} instance=${System.identityHashCode(context)} $message\n"
        val combined = (cachedTrace ?: p.getString("trace", "").orEmpty()) + line
        cachedTrace = if (combined.length > MAX_CHARS) combined.takeLast(MAX_CHARS).substringAfter('\n', "") else combined
        if (!flushScheduled) {
            flushScheduled = true
            val app = context.applicationContext
            journalWorker.schedule({ flush(app) }, 500, TimeUnit.MILLISECONDS)
        }
    }

    @Synchronized
    private fun flush(context: Context) {
        flushScheduled = false
        cachedTrace?.let { prefs(context).edit().putString("trace", it).apply() }
    }

    @Synchronized
    fun clear(context: Context) {
        cachedTrace = ""
        prefs(context).edit().remove("trace").apply()
    }

    @Synchronized
    fun report(context: Context): String {
        val power = context.getSystemService(PowerManager::class.java)
        return "Prime home screen diagnostics v2\nAndroid ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT} ${Build.MANUFACTURER} ${Build.MODEL}\nPackage ${context.packageName}\nBattery exemption: ${power?.isIgnoringBatteryOptimizations(context.packageName)}\n" +
            (cachedTrace ?: prefs(context).getString("trace", "").orEmpty())
    }

    fun pause(launcher: LawnchairLauncher) {
        sessions.remove(launcher)
        stopWatch(launcher)
        if (!enabled(launcher)) return
        pauses[launcher] = SystemClock.elapsedRealtime()
        event(launcher, "activity.pause")
        memory(launcher, "pause")
    }

    fun resume(launcher: LawnchairLauncher) {
        if (!enabled(launcher)) return
        initialize(launcher)
        val now = SystemClock.elapsedRealtime()
        sessions[launcher] = now
        event(launcher, "activity.resume processAgeMs=${now - processStart} backgroundMs=${pauses.remove(launcher)?.let { now - it }}")
        memory(launcher, "resume")
        watchMain(launcher)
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
                    if (sessions[launcher] == start) event(launcher, "first.draw +${elapsed}ms callbackLagMs=${SystemClock.elapsedRealtime() - start - elapsed} ${snapshot(launcher)}")
                }
            }
        }
        observer.addOnDrawListener(listener)
        main.postDelayed({
            if (observer.isAlive) observer.removeOnDrawListener(listener)
        }, 3500)
        var previous = ""
        var last = SystemClock.uptimeMillis()
        var firstSample = true
        val sample = object : Runnable {
            override fun run() {
                if (sessions[launcher] != start || !enabled(launcher)) return
                val now = SystemClock.elapsedRealtime()
                val current = snapshot(launcher)
                val callbackNow = SystemClock.uptimeMillis()
                val gap = callbackNow - last
                if (!firstSample && gap > 250) event(launcher, "main.callback.delay ${gap}ms (expected 100ms; lateByMs=${gap - 100})")
                if (current != previous) {
                    event(launcher, "sample +${now - start}ms $current")
                    previous = current
                }
                firstSample = false
                last = callbackNow
                if (now - start < 3000) main.postDelayed(this, 100)
                else event(launcher, "observation.end +${now - start}ms")
            }
        }
        main.post(sample)
    }
}
