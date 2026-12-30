package solar.master

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** An explicit, per-connection opt-in. The service observes the existing session and never opens GATT. */
class MonitorService : Service() {
    companion object {
        private const val CHANNEL = "solar"
        private const val ID = 30
        private val running = MutableStateFlow(false)
        val active = running.asStateFlow()
        private var owner: BleSession? = null
        private var prediction: (() -> String?)? = null

        private fun allowed(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                return false
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun start(context: Context, session: BleSession, forecast: () -> String? = { null }): Boolean {
            if (session.state.value.phase != BlePhase.CONNECTED || !allowed(context)) return false
            if (running.value) return true
            owner = session
            prediction = forecast
            return try {
                checkNotNull(context.startForegroundService(Intent(context, MonitorService::class.java)))
                running.value = true
                true
            } catch (_: RuntimeException) {
                detach()
                false
            }
        }

        fun stop(context: Context) {
            detach()
            context.stopService(Intent(context, MonitorService::class.java))
        }

        private fun detach() {
            running.value = false
            prediction = null
            owner?.serviceStopped()
            owner = null
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var updates: Job? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = owner
        val manager = getSystemService(NotificationManager::class.java)
        try {
            checkNotNull(manager)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Monitor de batería", NotificationManager.IMPORTANCE_LOW)
            )
            startForeground(ID, notification(session?.state?.value?.reading))
            if (session == null || session.state.value.phase != BlePhase.CONNECTED || !allowed(this)) {
                finish()
                return START_NOT_STICKY
            }
            if (updates == null) {
                updates = scope.launch {
                    while (isActive) {
                        delay(5000)
                        try {
                            if (!allowed(this@MonitorService)) {
                                finish()
                                break
                            }
                            manager.notify(ID, notification(session.state.value.reading))
                        } catch (_: RuntimeException) {
                            finish()
                            break
                        }
                    }
                }
                scope.launch {
                    session.state.collect { if (it.phase != BlePhase.CONNECTED) finish() }
                }
            }
        } catch (_: RuntimeException) {
            // Android can revoke a permission between the UI request and service startup.
            finish()
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        detach()
        stopSelf()
    }

    private fun notification(reading: Reading?): Notification {
        val recent = reading?.takeIf { System.currentTimeMillis() - it.time in 0L until 6000L }
        val status = if (recent?.soc == null || recent.watts == null) "Esperando datos recientes" else {
            val values = "%.0f %% · %+.0f W".format(recent.soc, recent.watts)
            prediction?.invoke()?.let { "$values · $it" } ?: values
        }
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(applicationInfo.icon)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(status)
            .setContentIntent(launch?.let {
                PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
            })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        detach()
        super.onDestroy()
    }
}
