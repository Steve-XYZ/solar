package solar.preview

import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock.uptimeMillis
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
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in. Launch with the synthetic test application in a fresh instrumentation process. */
class TabTraceTest {
    private val labels = listOf("Resumen", "Energía", "Celdas", "Sistema")
    private val main = Handler(Looper.getMainLooper())
    private val args = InstrumentationRegistry.getArguments()
    private val tracing = AtomicBoolean(false)
    private val log = "SolarTabs"
    private lateinit var activity: MainActivity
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
        val last = start + (order.size - 1) * 90
        main.post {
            val owner = requireNotNull(decor.root()).semanticsOwner
            val tabs = owner.rootSemanticsNode.tabs().associateBy {
                labels.indexOf(it.config[SemanticsProperties.Text].first().text)
            }
            check(tabs.size == 4)
            val coords = tabs.mapValues { it.value.boundsInWindow.center }
            var delivered = 0
            var lag = 0L
            val listener = object : ViewTreeObserver.OnDrawListener {
                override fun onDraw() {
                    if (delivered != order.size || done.count == 0L) return
                    val timestamp = uptimeMillis()
                    val selected = owner.rootSemanticsNode.tabs().singleOrNull {
                        it.config.getOrNull(SemanticsProperties.Selected) == true
                    } ?: return
                    if (selected.config[SemanticsProperties.Text].first().text != labels[order.last()]) return
                    Log.i(log,"SWITCH $phase ${order.last()} ${timestamp-last} $lag ${timestamp-start}")
                    decor.post { decor.viewTreeObserver.removeOnDrawListener(this) }
                    done.countDown()
                }
            }
            decor.viewTreeObserver.addOnDrawListener(listener)
            order.forEachIndexed { i, target ->
                val due = start + i*90
                main.postAtTime({
                    lag = maxOf(lag, uptimeMillis() - due)
                    val point = coords.getValue(target)
                    event(point.x, point.y)
                    delivered++
                    decor.postInvalidateOnAnimation()
                }, due)
            }
        }
        check(done.await(60, TimeUnit.SECONDS)) { "No frame for $phase $order" }
    }

    @Test fun measure() {
        assumeTrue(args.getString("tabTrace") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val model = (context.applicationContext as LabApplication).model
        val worker = HandlerThread("frame-events").apply { start() }
        val handler = Handler(worker.looper)
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
            if (tracing.get()) {
                fun ms(id: Int) = frame.getMetric(id) / 1_000_000
                Log.i(log, "FRAME ${ms(FrameMetrics.TOTAL_DURATION)} ${ms(FrameMetrics.LAYOUT_MEASURE_DURATION)} ${ms(FrameMetrics.DRAW_DURATION)} $dropped")
            }
        }
        val sampler = object : Runnable {
            override fun run() {
                if (tracing.get()) {
                    val stack = main.looper.thread.stackTrace
                    if (stack.none { it.methodName == "nativePollOnce" })
                        Log.i(log, "STACK " + stack.filter { it.className.startsWith("solar.preview") ||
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
                    it.window.addOnFrameMetricsAvailableListener(listener, handler)
                }
                if (args.getString("sample") == "true") handler.post(sampler)
                for (i in listOf(1,2,3,0)) switch("warm",listOf(i))
                for (mode in listOf("saved","live")) {
                    if (mode == "live") {
                        model.session.connect(BleDevice("PC-5C0A","LAB",-51))
                        runBlocking { withTimeout(60000) { model.session.state.first { it.reading?.cells?.size == 8 } } }
                    }
                    val first = model.session.state.value.reading?.time
                    Log.i(log,"START $mode $first")
                    tracing.set(true)
                    for (i in listOf(1,2,3,0,2,1,0,3,2,0,1,3)) switch(mode,listOf(i))
                    for (end in listOf(0,1,2,3,0)) switch("$mode-burst", List(8) { (it + end + 1) % 4 })
                    tracing.set(false)
                    val latest = model.session.state.value.reading?.time
                    Log.i(log,"STOP $mode $latest")
                    if (first != null) check(latest != null && latest > first)
                }
                scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
            }
        } finally {
            model.session.disconnect()
            worker.quitSafely()
        }
    }
}
