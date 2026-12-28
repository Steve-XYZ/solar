package solar.preview

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One cancellable operation owns discovery, GATT setup, polling and any retries.
 * The mutex also fences a replacement until the old GATT and history session have closed.
 */
class BleSession(
    private val scope: CoroutineScope,
    private val transport: BleTransport,
    private val onOpen: suspend (BleDevice) -> Unit = {},
    private val onReading: suspend (Reading) -> Unit = {},
    private val onClose: suspend (BleDevice, String) -> Unit = { _, _ -> },
    onEntry: (suspend (BleEntry) -> Unit)? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val current = MutableStateFlow(BleState())
    val state = current.asStateFlow()
    private val journal = onEntry?.let { save ->
        Channel<BleEntry>(512).also { queue ->
            scope.launch {
                for (entry in queue) {
                    try { save(entry) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Keep the in-memory report available if storage is full. */ }
                }
            }
        }
    }
    private val diagnostics = BleDiagnostics(now) { journal?.trySend(it) }
    val entries = diagnostics.entries
    var capture: Boolean
        get() = diagnostics.capture
        set(value) { diagnostics.capture = value }

    private val mutex = Mutex()
    private val refreshes = Channel<Unit>(Channel.CONFLATED)
    private var operation: Job? = null
    private var generation = 0L
    private var manual = false
    @Volatile private var suspended = false
    private var cooldown = Long.MIN_VALUE

    @Volatile var auto = false
        set(value) = synchronized(this) {
            field = value
            if (!value && current.value.phase == BlePhase.RETRYING) idle("Reconexión cancelada")
        }

    fun reportJson(version: String): String {
        val (state, profile) = synchronized(this) { current.value to diagnostics.profile }
        return diagnostics.report(version, state, profile)
    }

    fun refresh() {
        if (current.value.phase == BlePhase.CONNECTED) refreshes.trySend(Unit)
    }

    @Synchronized fun scan() {
        if (suspended || current.value.connected || current.value.phase in
            listOf(BlePhase.CONNECTING, BlePhase.SCANNING)) return
        replace(BleState(BlePhase.SCANNING, "Buscando baterías…")) { search() }
    }

    @Synchronized fun cancelScan() {
        if (current.value.phase == BlePhase.SCANNING || current.value.devices.isNotEmpty()) {
            idle("Búsqueda cancelada")
        }
    }

    @Synchronized fun connect(device: BleDevice) {
        if (suspended || current.value.connected || current.value.phase == BlePhase.CONNECTING) return
        manual = false
        replace(BleState(BlePhase.CONNECTING, "Conectando con ${device.name}…", device = device)) {
            connectAndMonitor(device)
        }
    }

    // A failed connection still identifies the attempted device until the user
    // explicitly selects an offline history. Never cancel an active link here.
    @Synchronized internal fun selectOfflineHistory(): Boolean {
        if (!current.value.canSelectHistory) return false
        if (current.value.phase != BlePhase.IDLE) idle("Sin conexión")
        return true
    }

    @Synchronized fun disconnect() {
        manual = true
        idle("Desconectado")
    }

    @Synchronized fun stop(serviceActive: Boolean = false) {
        suspended = true
        if (!serviceActive || !current.value.connected) idle("Sin conexión")
    }

    @Synchronized internal fun serviceStopped() {
        if (suspended) idle("Sin conexión")
    }

    @Synchronized fun resume(saved: BleDevice?) {
        suspended = false
        if (auto && !manual && saved != null && current.value.phase == BlePhase.IDLE &&
            current.value.devices.isEmpty() && transport.unavailable() == null) connect(saved)
    }

    private fun idle(message: String) {
        generation++
        operation?.cancel()
        diagnostics.profile = null
        current.value = BleState(message = message, device = current.value.device)
    }

    private fun replace(initial: BleState, action: suspend Operation.() -> Unit) {
        operation?.cancel()
        val task = Operation(++generation)
        diagnostics.profile = null
        current.value = initial
        operation = scope.launch(start = CoroutineStart.LAZY) {
            mutex.withLock {
                try { task.action() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (!task.unavailable(e)) task.fail(e.message ?: "Error de conexión Bluetooth")
                }
            }
        }
        operation?.start()
    }

    private inner class Operation(val id: Long) {
        fun publish(update: (BleState) -> BleState) = synchronized(this@BleSession) {
            if (generation == id) current.value = update(current.value)
        }

        fun fail(reason: String, phase: BlePhase = BlePhase.ERROR) {
            diagnostics.error(reason)
            publish { it.copy(phase = phase, message = reason, reading = null, devices = emptyList()) }
        }

        fun unavailable(error: Exception? = null): Boolean {
            val phase = if (error is SecurityException) BlePhase.DENIED else transport.unavailable()
            when (phase) {
                BlePhase.DENIED -> fail("Permite el acceso para buscar y conectar tu batería.", phase)
                BlePhase.DISABLED -> fail("Activa Bluetooth y vuelve a buscar.", phase)
                BlePhase.UNSUPPORTED -> fail("Este teléfono no admite Bluetooth de bajo consumo.", phase)
                else -> return false
            }
            return true
        }

        suspend fun search() {
            for (attempt in 1..3) {
                if (unavailable()) return
                val found = linkedMapOf<String, BleDevice>()
                val message = "Buscando baterías · intento $attempt de 3"
                publish { BleState(BlePhase.SCANNING, message) }
                diagnostics.event(message)
                try {
                    withTimeoutOrNull(12_000) {
                        transport.scan().collect { device ->
                            if (device.name.startsWith("PC-", true) && device.id.isNotBlank()) {
                                found[device.id] = device
                                publish { it.copy(devices = found.values.toList()) }
                            }
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (unavailable(e)) return
                    diagnostics.error(e.message ?: "Error de búsqueda")
                    if (attempt == 3) return fail("No se pudo completar la búsqueda. Vuelve a intentarlo.")
                }
                if (unavailable()) return
                if (found.isNotEmpty()) {
                    publish { it.copy(phase = BlePhase.IDLE, message = "Elige tu batería") }
                    return
                }
                if (attempt < 3) delay(1000L shl attempt)
            }
            fail("No se encontraron baterías tras 3 intentos. Acércate y vuelve a buscar.")
        }

        suspend fun connectAndMonitor(device: BleDevice) {
            if (elapsed() < cooldown) return fail("Espera 15 segundos antes de volver a conectar.")
            val budget = SessionBudget()
            var attempt = 1
            while (true) {
                currentCoroutineContext().ensureActive()
                if (unavailable()) return
                diagnostics.attempts++
                diagnostics.profile = null
                publish { BleState(BlePhase.CONNECTING, "Conectando con ${device.name} · $attempt de 3", device = device) }
                var established = false
                try {
                    try {
                        transport.open(device).use { link ->
                            coroutineScope {
                                // Fail setup, polling or an idle diagnostic connection on a link loss.
                                launch { throw IOException(link.lost.await()) }
                                val profile = setup(link)
                                val description = profile.describe()
                                publish {
                                    diagnostics.profile = profile
                                    it.copy(profile = description)
                                }
                                currentCoroutineContext().ensureActive()
                                established = true
                                val warning = try {
                                    onOpen(device)
                                    ""
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) {
                                    diagnostics.error("Histórico: ${e.message}")
                                    " · No se pudo iniciar el histórico"
                                }
                                currentCoroutineContext().ensureActive()
                                if (link.lost.isCompleted) throw IOException(link.lost.await())
                                if (!profile.enabled) {
                                    val message = "Solo diagnóstico · perfil GATT sin canal PaceEX verificado"
                                    diagnostics.event(message)
                                    publish { it.copy(phase = BlePhase.DIAGNOSTIC, message = message + warning) }
                                    awaitCancellation()
                                }
                                poll(device, link, profile, budget, warning)
                            }
                        }
                    } finally {
                        if (established) {
                            // GATT is closed before waiting for Room. Do not keep showing live data.
                            val reason = if (currentCoroutineContext().isActive) "Canal interrumpido" else "Desconexión"
                            publish {
                                diagnostics.profile = diagnostics.profile?.copy(enabled = false)
                                it.copy(phase = if (auto && !suspended) BlePhase.RETRYING else BlePhase.ERROR,
                                    reading = null, message = reason)
                            }
                            withContext(NonCancellable) {
                                try { onClose(device, reason) }
                                catch (e: Exception) { diagnostics.error("Cierre del histórico: ${e.message}") }
                            }
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (unavailable(e)) return
                    val why = e.message ?: "Error Bluetooth"
                    if (established) {
                        if (suspended) return fail("Canal interrumpido · $why", BlePhase.IDLE)
                        if (!auto) return fail("Canal interrumpido · $why")
                        diagnostics.error(why)
                        val wait = budget.afterLoss() ?: return fail("Límite de reconexiones alcanzado")
                        publish { it.copy(phase = BlePhase.RETRYING, reading = null,
                            message = "Conexión perdida · nuevo intento en ${wait / 1000} s") }
                        delay(wait)
                        if (!auto) return fail("Reconexión cancelada")
                        attempt = 1
                    } else {
                        diagnostics.error(why)
                        if (attempt == 3) {
                            cooldown = elapsed() + 15_000
                            return fail("No se pudo conectar. Cierra BMS-TOOL y espera 15 segundos.")
                        }
                        delay(1000L * attempt++)
                    }
                    diagnostics.retries++
                }
            }
        }

        private suspend fun setup(link: BleLink): BleProfile {
            timed(12_000, "conectar") { link.connect() }
            val services = timed(8000, "descubrir servicios") { link.discover() }
            val mtu = withTimeoutOrNull(3000) { link.mtu() } ?: run {
                diagnostics.timeouts++
                diagnostics.event("Sin respuesta de MTU · se conserva MTU 23")
                23
            }
            val profile = BleProfile(services, mtu, now())
            diagnostics.event("${services.size} servicios GATT · MTU $mtu")
            if (!profile.verified) return profile
            timed(8000, "activar notificaciones") { link.subscribe() }
            diagnostics.event("Notificaciones FFF1 activadas mediante CCCD 2902")
            return profile.copy(enabled = true)
        }

        private suspend fun poll(
            device: BleDevice, link: BleLink, profile: BleProfile, budget: SessionBudget, warning: String
        ): Nothing {
            val cadence = SessionCadence()
            val metrics = BleMetrics(elapsed(), profile.mtu)
            var system: Reading? = null
            var cells: PaceCells? = null
            refreshes.tryReceive()
            publish { it.copy(phase = BlePhase.CONNECTED, message = "Esperando la primera lectura$warning") }
            while (true) {
                val wait = cadence.waitMs(elapsed())
                if (wait > 0 && withTimeoutOrNull(wait) { refreshes.receive() } != null) delay(minOf(250, wait))
                currentCoroutineContext().ensureActive()
                if (transport.unavailable() != null) throw IOException("Bluetooth no disponible")
                val start = elapsed()
                val query = cadence.due(start)
                val frame = try { query(link, query, metrics) }
                catch (e: IOException) {
                    metrics.failed++
                    publish { it.copy(metrics = metrics.describe(elapsed(), diagnostics)) }
                    throw e
                }
                val at = now()
                val ok = when (query) {
                    PaceQuery.SYSTEM -> frame.system(device.id, at)?.also { system = it } != null
                    PaceQuery.CELLS -> frame.cells(at)?.also { cells = it } != null
                }
                val end = elapsed()
                cadence.record(query, start, end, ok)
                if (!ok) {
                    metrics.parse++
                    metrics.failed++
                    diagnostics.error("Valores fuera de rango o respuesta incompleta")
                    publish { it.copy(message = "Lectura inválida · reintentando$warning",
                        metrics = metrics.describe(end, diagnostics)) }
                    continue
                }
                metrics.record(query, end - start, end)
                val base = system ?: continue
                budget.observe(end)
                val reading = cells?.attach(base) ?: base
                currentCoroutineContext().ensureActive()
                publish { it.copy(message = "Conectado · lecturas automáticas$warning", reading = reading,
                    metrics = metrics.describe(end, diagnostics)) }
                try { onReading(reading) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    diagnostics.error("Histórico: ${e.message}")
                    publish { it.copy(message = "Conectado · no se pudo guardar la lectura") }
                }
            }
        }

        private suspend fun query(link: BleLink, query: PaceQuery, metrics: BleMetrics): PaceFrame {
            val assembler = PaceAssembler { reason ->
                if (reason.startsWith("CRC")) metrics.crc++
                diagnostics.error(reason)
            }
            val label = if (query == PaceQuery.SYSTEM) "sistema" else "celdas"
            diagnostics.add("Tx", "Consulta de solo lectura · $label", query.bytes())
            timed(8000, "enviar la consulta") { link.send(query) }
            return timed(5000, "recibir la respuesta") {
                var answer: PaceFrame? = null
                while (answer == null) {
                    currentCoroutineContext().ensureActive()
                    val fragment = link.fragment()
                    diagnostics.add("RxFragment", "Fragmento recibido", fragment)
                    for (frame in assembler.append(fragment, elapsed())) {
                        diagnostics.add("RxFrame", "Trama PaceEX válida", frame.bytes)
                        if (answer == null && frame.matches(query)) answer = frame
                    }
                }
                answer
            }
        }

        private suspend fun <T : Any> timed(ms: Long, action: String, block: suspend () -> T): T =
            withTimeoutOrNull(ms) { block() } ?: run {
                diagnostics.timeouts++
                throw IOException("Tiempo agotado al $action")
            }
    }
}
