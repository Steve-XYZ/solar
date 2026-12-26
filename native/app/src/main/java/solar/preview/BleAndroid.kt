package solar.preview

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

fun blePermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31)
    arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

@SuppressLint("MissingPermission") // Guarded before scan, open and each poll. Revocation aborts the operation.
class AndroidBleTransport(context: Context) : BleTransport {
    private val app = context.applicationContext
    // Keep the Android scan object (including its BLE address type) until the next search.
    @Volatile private var scanned: Map<String, BluetoothDevice> = emptyMap()
    private val adapter get() = app.getSystemService(BluetoothManager::class.java)?.adapter

    override fun unavailable(): BlePhase? = try {
        when {
            !app.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) || adapter == null ->
                BlePhase.UNSUPPORTED
            blePermissions().any { app.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED } ->
                BlePhase.DENIED
            adapter?.isEnabled != true -> BlePhase.DISABLED
            else -> null
        }
    } catch (_: SecurityException) { BlePhase.DENIED }

    override fun scan(): Flow<BleDevice> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner ?: throw IOException("Escáner BLE no disponible")
        val seen = ConcurrentHashMap<String, BluetoothDevice>()
        scanned = seen
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                try {
                    val name = result.scanRecord?.deviceName ?: result.device.name ?: return
                    if (name.startsWith("PC-", true)) {
                        val address = result.device.address ?: return
                        seen[address] = result.device
                        trySend(BleDevice(name, address, result.rssi))
                    }
                } catch (e: SecurityException) { close(e) }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                for (r in results) onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, r)
            }

            override fun onScanFailed(errorCode: Int) { close(IOException("Error de búsqueda BLE $errorCode")) }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES).build()
        scanner.startScan(emptyList(), settings, callback)
        awaitClose {
            try { scanner.stopScan(callback) }
            catch (_: SecurityException) { /* Permission revoked. */ }
            catch (_: IllegalStateException) { /* Adapter disabled. */ }
        }
    }

    override fun open(device: BleDevice): BleLink {
        val remote = scanned[device.id] ?: adapter?.getRemoteDevice(device.id)
            ?: throw IOException("Bluetooth no disponible")
        return AndroidBleLink(app, remote)
    }
}

private fun capabilities(properties: Int): Int {
    var result = 0
    if (properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) result = result or 1
    if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) result = result or 2
    if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) result = result or 4
    if (properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) result = result or 8
    if (properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) result = result or 16
    return result
}

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
private class AndroidBleLink(
    private val app: Context, private val device: BluetoothDevice
) : BleLink {
    override val lost = CompletableDeferred<String>()
    private val connected = CompletableDeferred<Unit>()
    private val discovered = CompletableDeferred<Unit>()
    private val negotiated = CompletableDeferred<Int>()
    private val subscribed = CompletableDeferred<Unit>()
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var write: BluetoothGattCharacteristic? = null
    @Volatile private var notify: BluetoothGattCharacteristic? = null
    @Volatile private var descriptor: BluetoothGattDescriptor? = null
    @Volatile private var sent: CompletableDeferred<Unit>? = null
    @Volatile private var incoming: Channel<ByteArray>? = null

    private fun ok(started: Boolean, operation: String) {
        if (!started) throw IOException("Android no pudo $operation")
    }

    private fun complete(signal: CompletableDeferred<Unit>, status: Int) {
        if (status == BluetoothGatt.GATT_SUCCESS) signal.complete(Unit)
        else signal.completeExceptionally(IOException("Error GATT $status"))
    }

    // Each connectGatt receives a new callback. It can never complete a later link's promises.
    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED)
                lost.complete("Conexión GATT cerrada ($status)")
            else if (newState == BluetoothProfile.STATE_CONNECTED) connected.complete(Unit)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = complete(discovered, status)

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            negotiated.complete(if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (d === descriptor) complete(subscribed, status)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            if (ch === write) sent?.let { complete(it, status) }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            if (ch === notify) accept(value)
        }

        @Deprecated("Android 12 and earlier")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33 && ch === notify) ch.value?.let(::accept)
        }

        override fun onServiceChanged(gatt: BluetoothGatt) {
            lost.complete("El perfil GATT cambió")
        }

        private fun accept(value: ByteArray) {
            val result = incoming?.trySend(value.copyOf()) ?: return
            if (result.isFailure && !result.isClosed) lost.complete("Demasiados fragmentos BLE")
        }
    }

    override suspend fun connect() {
        val link = device.connectGatt(app, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IOException("Android no pudo iniciar la conexión GATT")
        gatt = link
        connected.await()
        link.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
    }

    override suspend fun discover(): List<BleService> {
        val link = checkNotNull(gatt)
        ok(link.discoverServices(), "descubrir los servicios GATT")
        discovered.await()
        return link.services.map { service ->
            BleService(service.uuid.toString(), service.characteristics.map { ch ->
                BleCharacteristic(ch.uuid.toString(), capabilities(ch.properties),
                    ch.descriptors.map { it.uuid.toString() })
            })
        }
    }

    override suspend fun mtu(): Int {
        if (!checkNotNull(gatt).requestMtu(247)) return 23
        return negotiated.await()
    }

    override suspend fun subscribe() {
        val link = checkNotNull(gatt)
        val service = checkNotNull(link.getService(UUID.fromString(PACE_SERVICE)))
        val rx = checkNotNull(service.getCharacteristic(UUID.fromString(PACE_NOTIFY)))
        val tx = checkNotNull(service.getCharacteristic(UUID.fromString(PACE_WRITE)))
        val cccd = checkNotNull(rx.getDescriptor(UUID.fromString(CCCD)))
        check(capabilities(rx.properties) and 24 != 0 && capabilities(tx.properties) and 6 != 0)
        notify = rx
        descriptor = cccd
        ok(link.setCharacteristicNotification(rx, true), "activar las notificaciones locales")
        val value = if (rx.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0)
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        val accepted = if (Build.VERSION.SDK_INT >= 33) link.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
            else cccd.setValue(value) && link.writeDescriptor(cccd)
        ok(accepted, "activar las notificaciones GATT")
        subscribed.await()
        link.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
        write = tx
    }

    override suspend fun send(query: PaceQuery) {
        val link = checkNotNull(gatt)
        val tx = checkNotNull(write)
        val mode = if (tx.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val signal = CompletableDeferred<Unit>()
        sent = signal
        // Responses can precede Android's write acknowledgment. Buffer only this query's callbacks.
        incoming?.close()
        incoming = Channel(64)
        val bytes = query.bytes()
        val accepted = if (Build.VERSION.SDK_INT >= 33)
            link.writeCharacteristic(tx, bytes, mode) == BluetoothStatusCodes.SUCCESS
        else {
            tx.writeType = mode
            tx.setValue(bytes) && link.writeCharacteristic(tx)
        }
        ok(accepted, "enviar la consulta PaceEX")
        signal.await()
        sent = null
    }

    override suspend fun fragment(): ByteArray = checkNotNull(incoming).receive()

    override fun close() {
        val link = gatt ?: return
        gatt = null
        incoming?.close()
        incoming = null
        sent = null
        notify = null
        write = null
        descriptor = null
        try { link.disconnect() }
        catch (_: SecurityException) { /* Permission revoked. */ }
        finally {
            try { link.close() } catch (_: SecurityException) { /* Permission revoked. */ }
        }
    }
}
