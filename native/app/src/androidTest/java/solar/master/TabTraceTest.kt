package solar.master

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import androidx.compose.ui.geometry.Offset
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock.uptimeMillis
import android.os.SystemClock.elapsedRealtimeNanos
import android.view.Choreographer
import android.util.Log
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.*
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in. Launch with the synthetic test application in a fresh instrumentation process. */
class TabTraceTest {
    private val labels = listOf("Resumen", "Energía", "Celdas", "Sistema")
    private val main = Handler(Looper.getMainLooper())
    private val args = InstrumentationRegistry.getArguments()
    private val activation = args.getString("activation")
    private val presentation = args.getString("presentation") == "true"
    private var vsyncId = -1L
    private var stopTracking: (() -> Unit)? = null

    // Only the dedicated trace uses this callback. It observes vsync without
    // invalidating the app or awaiting a display fence on the UI thread.
    @androidx.annotation.RequiresApi(33)
    private fun trackTokens() {
        val choreographer = Choreographer.getInstance()
        val callback = object : Choreographer.VsyncCallback {
            override fun onVsync(data: Choreographer.FrameData) {
                vsyncId = data.preferredFrameTimeline.vsyncId
                choreographer.postVsyncCallback(this)
            }
        }
        choreographer.postVsyncCallback(callback)
        stopTracking = { choreographer.removeVsyncCallback(callback) }
    }

    private fun marker(label: String, dueNs: Long) {
        if (presentation) Log.i(log, "PRESENT $label $vsyncId $dueNs")
    }

    private val tracing = AtomicBoolean(false)
    private val log = "SolarTabs"
    private lateinit var activity: MainActivity
    private lateinit var centers: Map<Int, Offset>
    private var reference: Reference? = null
    private val decor get() = activity.window.decorView

    private fun View.root(): RootForTest? {
        if (this is RootForTest) return this
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).root()?.let { return it }
        return null
    }

    private fun SemanticsNode.tabs(): List<SemanticsNode> {
        if (config.getOrNull(SemanticsProperties.Role) == Role.Tab &&
            config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text in labels) return listOf(this)
        return children.flatMap { it.tabs() }
    }

    // Match the same window, display, touch locations, dispatch and draw listener
    // without Compose, Room or a chart. Repaint the entire native surface on input.
    private inner class Reference : View(activity) {
        var chosen = 0
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 28f }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                chosen = centers.minBy { (_, pt) ->
                    val dx = pt.x - event.rawX
                    val dy = pt.y - event.rawY
                    dx * dx + dy * dy
                }.key
                invalidate()
                performClick()
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(if (chosen % 2 == 0) Color.WHITE else Color.LTGRAY)
            canvas.drawText(labels[chosen], 24f, 100f, ink)
        }
    }

    // Generate deterministic full-day minute buckets and three months of hourly summaries.
    private suspend fun seed(store: Store) {
        val at = System.currentTimeMillis() - 120_000
        store.begin("LAB", at = at)
        store.save(Reading("LAB", at, 78.0, 99.0, 26.57, -22.66, -602.0, 234.0, 300.0, 300.0, 127,
            listOf(3.320,3.319,3.323,3.316,3.325,3.319,3.321,3.322), listOf(26.0,25.0,24.0,26.0,31.5,25.0),
            at, 1, 24.0, 26.0))
        store.end("Fixture", at)
        store.db.withTransaction {
            val db = store.db.openHelper.writableDatabase
            for ((width, count) in listOf(60000L to 1440, 900000L to 96, HOUR to 2184)) {
                val values = listOf("-600+n%90", "78", "26.57", "31.5", "234", "9") +
                    List(8) { "3.32+$it*0.001+(n%4)*0.001" }
                val fields = values.joinToString(",") { "($it)*60,60,$it,$it" }
                db.execSQL("""WITH RECURSIVE r(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM r WHERE n<$count)
                    INSERT INTO archive SELECT 'LAB',$width,t,t,t+$width-1000,0,
                    (600-n%90)*($width-1000)/3600000.0,$width-1000,$fields
                    FROM (SELECT n, ${at/width*width}-n*$width AS t FROM r)""")
            }
        }
    }

    private fun event(x: Float, y: Float) {
        val time = uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(time, uptimeMillis(), action, x, y, 0)
            try { activity.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    // Measure input enqueue to first draw with the target selected. A burst may
    // coalesce intermediate frames, so only its last touch should be awaited.
    private fun switch(phase: String, order: List<Int>) {
        val done = CountDownLatch(1)
        val start = uptimeMillis()
        if (activation != null) Log.i(log,"TAP $phase ${order.last()} $start")
        val last = start + (order.size - 1) * 90
        val dueNs = elapsedRealtimeNanos() + (last - start) * 1_000_000L
        main.post {
            val owner = if (reference == null) requireNotNull(decor.root()).semanticsOwner else null
            var acknowledged = 0L
            var delivered = 0
            var lag = 0L
            val listener = object : ViewTreeObserver.OnDrawListener {
                override fun onDraw() {
                    if (delivered != order.size || done.count == 0L) return
                    val timestamp = uptimeMillis()
                    val selected = reference?.chosen ?: owner!!.rootSemanticsNode.tabs()
                        .singleOrNull { it.config.getOrNull(SemanticsProperties.Selected) == true }
                        ?.let { labels.indexOf(it.config[SemanticsProperties.Text].first().text) }
                    if (selected != order.last()) return
                    if (presentation) marker("$phase-$selected", dueNs)
                    Log.i(log,"SWITCH $phase $selected ${timestamp-last} $lag $acknowledged")
                    decor.post { decor.viewTreeObserver.removeOnDrawListener(this) }
                    done.countDown()
                }
            }
            decor.viewTreeObserver.addOnDrawListener(listener)
            order.forEachIndexed { i, target ->
                val due = start + i*90
                main.postAtTime({
                    lag = maxOf(lag, uptimeMillis() - due)
                    val point = centers.getValue(target)
                    if (activation != null) Log.i(log, "DOWN $target ${uptimeMillis()}")
                    event(point.x, point.y)
                    acknowledged = uptimeMillis() - due
                    delivered++
                    decor.postInvalidateOnAnimation()
                }, due)
            }
        }
        check(done.await(60, TimeUnit.SECONDS)) { "No frame for $phase $order" }
    }

    // Measure a populated plot, not just a change in tab selection. A scroll action
    // is needed for charts below the fold. Report it separately from data layout.
    @androidx.annotation.RequiresApi(29)
    private fun firstPlot(tab: Int) {
        val start = uptimeMillis()
        val dueNs = elapsedRealtimeNanos()
        val complete = CountDownLatch(1)
        val name = if (tab == 1) "energy" else "cells"
        Log.i(log, "PHASE $name $start")
        main.post {
            val owner = requireNotNull(decor.root()).semanticsOwner
            var populated = -1L
            var scroll = false
            val listener = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    val root = owner.rootSemanticsNode
                    if (root.tabs().none {
                        it.config.getOrNull(SemanticsProperties.Selected) == true &&
                            it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == labels[tab]
                    }) return true
                    fun SemanticsNode.plot(): SemanticsNode? {
                        if (config.getOrNull(SemanticsProperties.ContentDescription)
                                ?.any { it.startsWith("Historial en hora local") } == true) return this
                        return children.firstNotNullOfOrNull { it.plot() }
                    }
                    val plot = root.plot() ?: return true
                    if (plot.size.height <= 0) return true
                    if (populated < 0) {
                        populated = uptimeMillis() - start
                        if (presentation) marker("$name-layout", dueNs)
                        // The initial submitted frame may still be clipped by the viewport.
                        decor.viewTreeObserver.registerFrameCommitCallback {
                            Log.i(log, "SUBMITTED $name ${uptimeMillis() - start} query=${(activity.application as LabApplication).model.store.queryTime.value}")
                        }
                    }
                    if (plot.boundsInWindow.height < plot.size.height - 1f) {
                        if (!scroll) {
                            val viewport = generateSequence(plot.parent) { it.parent }.first {
                                it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
                            }
                            val action = requireNotNull(viewport.config[SemanticsActions.ScrollBy].action)
                            val distance = plot.positionInWindow.y - viewport.positionInWindow.y
                            scroll = true
                            decor.post { check(action(0f, distance)) }
                        }
                        return true
                    }
                    if (presentation) marker("$name-visible", dueNs)
                    decor.viewTreeObserver.removeOnPreDrawListener(this)
                    decor.viewTreeObserver.registerFrameCommitCallback {
                        Log.i(log, "PLOT $name $populated ${uptimeMillis() - start} scroll=$scroll")
                        complete.countDown()
                    }
                    return true
                }
            }
            decor.viewTreeObserver.addOnPreDrawListener(listener)
            val point = centers.getValue(tab)
            event(point.x, point.y)
            decor.postInvalidateOnAnimation()
        }
        check(complete.await(30, TimeUnit.SECONDS)) { "No committed $name plot" }
    }

    @Test fun measure() {
        assumeTrue(args.getString("tabTrace") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val model = (context.applicationContext as LabApplication).model
        val worker = HandlerThread("frame-events").apply { start() }
        val handler = Handler(worker.looper)
        val pending = AtomicReference<Pair<Long, CountDownLatch>?>(null)
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
            if (args.getString("sample") != "true" || tracing.get()) {
                fun ms(id: Int) = frame.getMetric(id) / 1_000_000
                val gpu = if (Build.VERSION.SDK_INT >= 31) ms(FrameMetrics.GPU_DURATION) else -1
                if (activation != null) Log.i(log, "PHASES ${ms(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)} " +
                    "${ms(FrameMetrics.UNKNOWN_DELAY_DURATION)} ${ms(FrameMetrics.INPUT_HANDLING_DURATION)} " +
                    "${ms(FrameMetrics.ANIMATION_DURATION)} ${ms(FrameMetrics.VSYNC_TIMESTAMP)}")
                Log.i(log, "FRAME ${ms(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)} ${ms(FrameMetrics.TOTAL_DURATION)} " +
                    "${ms(FrameMetrics.LAYOUT_MEASURE_DURATION)} ${ms(FrameMetrics.DRAW_DURATION)} " +
                    "${ms(FrameMetrics.SYNC_DURATION)} ${ms(FrameMetrics.COMMAND_ISSUE_DURATION)} " +
                    "${ms(FrameMetrics.SWAP_BUFFERS_DURATION)} $gpu $dropped")
            }
            pending.get()?.let { (cutoff, done) ->
                if (frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP) / 1_000_000 >= cutoff) {
                    done.countDown()
                }
            }
        }
        // OnDraw can precede the last metrics callback by multiple frames. Record a
        // later unmeasured frame before detaching so the last burst is counted too.
        fun drainFrames() {
            // A single invalidation can merge with the preceding measured frame.
            // Request unmeasured draws only until this drain's own fence is observed.
            val request = uptimeMillis() to CountDownLatch(1)
            pending.set(request)
            val pulse = object : Runnable {
                override fun run() {
                    if (pending.get() !== request || request.second.count == 0L) return
                    decor.invalidate()
                    decor.postOnAnimation(this)
                }
            }
            main.post(pulse)
            try {
                check(request.second.await(10, TimeUnit.SECONDS)) { "No trailing window metrics" }
            } finally {
                pending.compareAndSet(request, null)
            }
        }
        val sampler = object : Runnable {
            override fun run() {
                if (tracing.get()) {
                    val stack = main.looper.thread.stackTrace
                    if (stack.none { it.methodName == "nativePollOnce" })
                        Log.i(log, "STACK " + stack.filter { it.className.startsWith("solar.master") ||
                            it.className.startsWith("androidx.compose") }.take(10).joinToString("|"))
                }
                handler.postDelayed(this, 120)
            }
        }
        try {
            runBlocking(Dispatchers.IO) { seed(model.store) }
            val intent = requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                scenario.onActivity {
                    activity = it
                    if (presentation && Build.VERSION.SDK_INT >= 33) trackTokens()
                    it.window.addOnFrameMetricsAvailableListener(listener, handler)
                }
                // Resolve targets once, outside the response clock. Wait for actual
                // saved data so first visits cannot race the empty onboarding page.
                val ready = CountDownLatch(1)
                scenario.onActivity {
                    val owner = requireNotNull(decor.root()).semanticsOwner
                    fun SemanticsNode.hasSaved(): Boolean =
                        config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains("Lectura guardada") } == true ||
                            children.any { it.hasSaved() }
                    val checkReady = object : ViewTreeObserver.OnDrawListener {
                        override fun onDraw() {
                            if (ready.count == 0L) return
                            val root = owner.rootSemanticsNode
                            if (!root.hasSaved()) return
                            centers = root.tabs().associate {
                                labels.indexOf(it.config[SemanticsProperties.Text].first().text) to it.boundsInWindow.center
                            }
                            if (centers.size == 4) {
                                decor.post { decor.viewTreeObserver.removeOnDrawListener(this) }
                                ready.countDown()
                            }
                        }
                    }
                    decor.viewTreeObserver.addOnDrawListener(checkReady)
                    decor.invalidate()
                }
                check(ready.await(60, TimeUnit.SECONDS)) { "No saved dashboard" }
                if (activation != null) {
                    val order = if (activation == "direct") listOf(2,1,3,0) else listOf(1,2,3,0)
                    for (phase in listOf("first", "repeat")) {
                        Log.i(log, "PHASE $phase ${uptimeMillis()}")
                        for (i in order) {
                            val due = uptimeMillis() + 750L
                            switch(phase,listOf(i))
                            if (phase == "first" && activation == "ordinary") {
                                // This control spaces user inputs by 750 ms, with no changes to application timing.
                                val next = CountDownLatch(1)
                                handler.postAtTime({ next.countDown() }, due)
                                check(next.await(10, TimeUnit.SECONDS))
                            }
                        }
                        Log.i(log, "PHASE setup ${uptimeMillis()}")
                        drainFrames()
                    }
                    scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
                    return@use
                }
                if (args.getString("sample") == "true") handler.post(sampler)
                if (args.getString("coldCharts") == "true" && Build.VERSION.SDK_INT >= 29) {
                    firstPlot(1)
                    firstPlot(2)
                    Log.i(log,"PHASE setup ${uptimeMillis()}")
                    drainFrames()
                    scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
                    return@use
                }
                Log.i(log,"PHASE warm ${uptimeMillis()}")
                for (i in listOf(1,2,3,0)) switch("warm",listOf(i))
                val modes = if (args.getString("reference") == "true") listOf("saved", "live", "native")
                    else listOf("saved", "live")
                for (mode in modes) {
                    Log.i(log,"PHASE setup ${uptimeMillis()}")
                    if (mode == "native") {
                        model.session.disconnect()
                        scenario.onActivity {
                            reference = Reference().also { view -> it.setContentView(view) }
                        }
                        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                    }
                    if (mode == "live") {
                        model.session.connect(BleDevice("PC-5C0A","LAB",-51))
                        runBlocking { withTimeout(60000) { model.session.state.first { it.reading?.cells?.size == 8 } } }
                    }
                    val first = model.session.state.value.reading?.time
                    Log.i(log,"START $mode $first")
                    Log.i(log,"PHASE $mode ${uptimeMillis()}")
                    tracing.set(true)
                    repeat(if (args.getString("extended") == "true") 3 else 1) {
                        for (i in listOf(1,2,3,0,2,1,0,3,2,0,1,3)) switch(mode,listOf(i))
                        for (end in listOf(0,1,2,3,0)) switch("$mode-burst", List(8) { (it + end + 1) % 4 })
                    }
                    tracing.set(false)
                    val latest = model.session.state.value.reading?.time
                    Log.i(log,"PHASE setup ${uptimeMillis()}")
                    Log.i(log,"STOP $mode $latest")
                    if (mode == "live") check(first != null && latest != null && latest > first)
                }
                drainFrames()
                scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
            }
        } finally {
            if (presentation) main.post { stopTracking?.invoke() }
            model.session.disconnect()
            worker.quitSafely()
        }
    }
}
