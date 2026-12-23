package com.yscoco.yssound.local

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 耳机本地连接与按键配置写入。
 *
 * 设计约束：
 * - 仅使用蓝牙本地链路（SPP / BLE GATT），无任何远端通信或服务器指令。
 * - 运行时权限由 MainActivity 统一申请（见 BluetoothPermissions.kt）；
 *   本类所有蓝牙调用仍捕获 SecurityException，拒绝授权时只上报状态、不崩溃。
 * - zeroPermission 风味下 [isLinkEnabled] 为 false，所有蓝牙调用直接短路。
 */
class EarphoneLinkManager(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val ackExecutor = Executors.newCachedThreadPool()
    private val bluetoothManager =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    val isLinkEnabled: Boolean get() = BuildConfig.ENABLE_BLUETOOTH_LINK

    @SuppressLint("MissingPermission")
    fun isBluetoothOn(): Boolean = try {
        isLinkEnabled && adapter?.isEnabled == true
    } catch (_: SecurityException) {
        false
    }

    @SuppressLint("MissingPermission")
    fun bondedDevices(): List<BluetoothDevice> {
        if (!isLinkEnabled) return emptyList()
        return try {
            adapter?.bondedDevices?.sortedBy { it.name.orEmpty() } ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    /** 展示设备声明的 UUID，帮助判断是否使用伍奇 CLI 通道。 */
    @SuppressLint("MissingPermission")
    fun describeDevice(device: BluetoothDevice): String {
        val uuids = try {
            device.uuids?.joinToString(", ") { it.toString() } ?: "未声明"
        } catch (_: SecurityException) {
            "无权限读取"
        }
        val wuqi = uuids.contains("00007033", ignoreCase = true)
        return buildString {
            append("设备：${device.name ?: "未知"} [${device.address}]\n")
            append("已声明 UUID：$uuids\n")
            append("伍奇 CLI 通道（00007033）：${if (wuqi) "已声明" else "未声明"}")
        }
    }

    @SuppressLint("MissingPermission")
    fun scanBle(timeoutMs: Long, onStatus: (String) -> Unit) {
        if (!isLinkEnabled) {
            post(onStatus, "当前为严格零权限版本，无法扫描蓝牙耳机")
            return
        }
        val scanner = try {
            adapter?.bluetoothLeScanner
        } catch (_: SecurityException) {
            post(onStatus, "系统蓝牙权限未授予，无法扫描")
            return
        }
        if (scanner == null) {
            post(onStatus, "本机不支持 BLE 扫描")
            return
        }
        val found = LinkedHashMap<String, BluetoothDevice>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                val key = device.address ?: return
                if (found.putIfAbsent(key, device) == null) {
                    post(onStatus, "发现 BLE 设备：${device.name ?: "未知"} [${device.address}]")
                }
            }

            override fun onScanFailed(errorCode: Int) {
                post(onStatus, "BLE 扫描失败，errorCode=$errorCode")
            }
        }
        try {
            scanner.startScan(callback)
            post(onStatus, "开始扫描附近 BLE 耳机（${timeoutMs / 1000} 秒）")
        } catch (_: SecurityException) {
            post(onStatus, "系统蓝牙权限未授予，无法扫描")
            return
        }
        mainHandler.postDelayed({
            try {
                scanner.stopScan(callback)
            } catch (_: SecurityException) {
                // 忽略
            }
            post(onStatus, "扫描结束，共发现 ${found.size} 个 BLE 设备（请在已配对列表中选择后连接）")
        }, timeoutMs)
    }

    /**
     * 发送一帧原始数据并等待耳机响应。
     * SPP：连接 → 写入 → 读取响应；BLE：连接 → 打开 notify → 写入 → 接收 notify。
     */
    @SuppressLint("MissingPermission")
    fun sendRaw(
        device: BluetoothDevice,
        transport: Transport,
        sppUuid: UUID?,
        serviceUuid: UUID?,
        writeUuid: UUID?,
        notifyUuid: UUID?,
        packet: ByteArray,
        onStatus: (String) -> Unit,
        onResponse: (ByteArray) -> Unit,
        retryOnSilence: Boolean = false,
        onDone: () -> Unit = {}
    ) {
        if (!isLinkEnabled) {
            post(onStatus, "当前为严格零权限版本，无法向耳机发送数据")
            mainHandler.post { onDone() }
            return
        }
        if (transport == Transport.SPP) {
            sendRawSpp(device, sppUuid, packet, onStatus, onResponse, retryOnSilence, onDone)
        } else {
            sendRawBle(device, serviceUuid, writeUuid, notifyUuid, packet, onStatus, onResponse, onDone)
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendRawSpp(
        device: BluetoothDevice,
        sppUuid: UUID?,
        packet: ByteArray,
        onStatus: (String) -> Unit,
        onResponse: (ByteArray) -> Unit,
        retryOnSilence: Boolean,
        onDone: () -> Unit
    ) {
        if (sppUuid == null) {
            post(onStatus, "SPP UUID 无效")
            mainHandler.post { onDone() }
            return
        }
        executor.execute {
            // 查询类帧允许补发一次；每次补发都换一条全新的 socket，
            // 避免复用已失效的通道（实测复用到旧 socket 时仍收不到应答）。
            val maxAttempts = if (retryOnSilence) 2 else 1
            var received = false
            try {
                for (attempt in 1..maxAttempts) {
                    if (attempt > 1) {
                        post(onStatus, "未收到应答，换新连接重试…")
                        Thread.sleep(RETRY_DELAY_MS)
                    }
                    val result = runSppAttempt(device, sppUuid, packet, onStatus, onResponse, attempt)
                    if (result == AttemptResult.RECEIVED) {
                        received = true
                        break
                    }
                    if (result == AttemptResult.FATAL) break
                }
                if (!received) {
                    // 实测：部分状态下耳机只收不发，写入其实已生效。
                    // 因此这里不能判定为失败，只说明「无法自动校验」。
                    post(
                        onStatus,
                        "帧已发送，耳机通常已生效，但未收到应答，无法自动校验。\n" +
                            "请实际按一下该手势确认；若持续无应答，" +
                            "把耳机放回充电盒合盖 10 秒后重新取出，再试一次"
                    )
                }
            } finally {
                mainHandler.post { onDone() }
            }
        }
    }

    private enum class AttemptResult { RECEIVED, SILENT, FATAL }

    @SuppressLint("MissingPermission")
    private fun runSppAttempt(
        device: BluetoothDevice,
        sppUuid: UUID,
        packet: ByteArray,
        onStatus: (String) -> Unit,
        onResponse: (ByteArray) -> Unit,
        attempt: Int
    ): AttemptResult {
        var socket: BluetoothSocket? = null
        try {
            socket = device.createRfcommSocketToServiceRecord(sppUuid)
            try {
                adapter?.cancelDiscovery()
            } catch (_: SecurityException) {
                // 忽略
            }
            socket.connect()
        } catch (_: SecurityException) {
            post(onStatus, "系统蓝牙权限未授予，无法连接耳机")
            closeQuietly(socket)
            return AttemptResult.FATAL
        } catch (e: IOException) {
            post(
                onStatus,
                "SPP 连接失败（UUID=$sppUuid）：${e.message}\n" +
                    "请确认耳机已在系统蓝牙中显示「已连接」，且未被其它 App 占用该串口通道"
            )
            closeQuietly(socket)
            return AttemptResult.FATAL
        } catch (e: Exception) {
            post(onStatus, "SPP 连接异常：${e.message}")
            closeQuietly(socket)
            return AttemptResult.FATAL
        }

        return try {
            // 刚建立链路时耳机协议栈可能还没就绪，先静置再发首帧，否则首帧会被吞掉
            Thread.sleep(SETTLE_MS)
            val out = socket.outputStream
            out.write(packet)
            out.flush()
            if (attempt == 1) {
                post(onStatus, "SPP 已发送 ${packet.size} 字节：${WuqiCliProtocol.hex(packet)}")
            }
            val got = readSppResponses(socket, READ_WINDOW_MS, onResponse)
            if (got) AttemptResult.RECEIVED else AttemptResult.SILENT
        } catch (_: SecurityException) {
            post(onStatus, "系统蓝牙权限未授予，无法写入")
            AttemptResult.FATAL
        } catch (e: IOException) {
            post(onStatus, "SPP 写入失败：${e.message}")
            AttemptResult.FATAL
        } catch (e: Exception) {
            post(onStatus, "SPP 写入异常：${e.message}")
            AttemptResult.FATAL
        } finally {
            closeQuietly(socket)
        }
    }

    /** 读取响应，返回是否收到过任何数据。 */
    private fun readSppResponses(socket: BluetoothSocket, timeoutMs: Long, onResponse: (ByteArray) -> Unit): Boolean {
        val got = java.util.concurrent.atomic.AtomicBoolean(false)
        val future = ackExecutor.submit {
            val input = socket.inputStream
            val buffer = ByteArray(512)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val available = input.available()
                if (available > 0) {
                    val read = input.read(buffer, 0, minOf(available, buffer.size))
                    if (read > 0) {
                        got.set(true)
                        val data = buffer.copyOfRange(0, read)
                        mainHandler.post { onResponse(data) }
                    }
                } else {
                    Thread.sleep(50)
                }
            }
        }
        runCatching { future.get(timeoutMs + 500, TimeUnit.MILLISECONDS) }
        return got.get()
    }

    @SuppressLint("MissingPermission")
    private fun sendRawBle(
        device: BluetoothDevice,
        serviceUuid: UUID?,
        writeUuid: UUID?,
        notifyUuid: UUID?,
        packet: ByteArray,
        onStatus: (String) -> Unit,
        onResponse: (ByteArray) -> Unit,
        onDone: () -> Unit
    ) {
        if (serviceUuid == null || writeUuid == null) {
            post(onStatus, "BLE Service / 写入特征 UUID 无效")
            mainHandler.post { onDone() }
            return
        }
        mainHandler.post {
            try {
                device.connectGatt(appContext, false, object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                        if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                            post(onStatus, "BLE 已连接，正在发现服务…")
                            gatt.discoverServices()
                        } else {
                            post(onStatus, "BLE 连接结束：status=$status state=$newState")
                            gatt.close()
                            mainHandler.post { onDone() }
                        }
                    }

                    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            post(onStatus, "BLE 服务发现失败：status=$status")
                            gatt.close()
                            mainHandler.post { onDone() }
                            return
                        }
                        val service = gatt.getService(serviceUuid)
                        val writeChar = service?.getCharacteristic(writeUuid)
                        if (writeChar == null) {
                            post(onStatus, "未找到 Service=$serviceUuid / 写入特征=$writeUuid，请先点击「读取 BLE 服务」")
                            gatt.close()
                            mainHandler.post { onDone() }
                            return
                        }
                        val notifyChar = notifyUuid?.let { service.getCharacteristic(it) }
                        if (notifyChar != null) {
                            gatt.setCharacteristicNotification(notifyChar, true)
                            notifyChar.getDescriptor(CCCD_UUID)?.let { descriptor ->
                                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                                gatt.writeDescriptor(descriptor)
                            }
                        }
                        mainHandler.postDelayed({
                            writeChar.value = packet
                            writeChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                            var ok = gatt.writeCharacteristic(writeChar)
                            if (!ok) {
                                writeChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                                ok = gatt.writeCharacteristic(writeChar)
                            }
                            post(
                                onStatus,
                                if (ok) "BLE 已提交 ${packet.size} 字节：${WuqiCliProtocol.hex(packet)}"
                                else "BLE 写入提交失败"
                            )
                        }, 350)
                    }

                    override fun onCharacteristicWrite(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        status: Int
                    ) {
                        post(
                            onStatus,
                            if (status == BluetoothGatt.GATT_SUCCESS) "BLE 写入成功（${characteristic.uuid}）"
                            else "BLE 写入返回错误 status=$status"
                        )
                        mainHandler.postDelayed({ gatt.close(); onDone() }, 1200)
                    }

                    override fun onCharacteristicChanged(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        value: ByteArray
                    ) {
                        mainHandler.post { onResponse(value) }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onCharacteristicChanged(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic
                    ) {
                        val value = characteristic.value ?: return
                        mainHandler.post { onResponse(value) }
                    }
                })
            } catch (_: SecurityException) {
                post(onStatus, "系统蓝牙权限未授予，无法连接耳机")
                mainHandler.post { onDone() }
            } catch (e: Exception) {
                post(onStatus, "BLE 连接异常：${e.message}")
                mainHandler.post { onDone() }
            }
        }
    }

    /** 逐个 msgID 发送空负载 CLI 帧，用于探测耳机支持的命令号。 */
    @SuppressLint("MissingPermission")
    fun probeMsgIds(
        device: BluetoothDevice,
        transport: Transport,
        sppUuid: UUID?,
        serviceUuid: UUID?,
        writeUuid: UUID?,
        notifyUuid: UUID?,
        moduleId: Int,
        from: Int,
        to: Int,
        onStatus: (String) -> Unit,
        onResponse: (Int, ByteArray) -> Unit
    ) {
        if (!isLinkEnabled) {
            post(onStatus, "当前为严格零权限版本，无法探测")
            return
        }
        if (transport == Transport.SPP) {
            if (sppUuid == null) {
                post(onStatus, "SPP UUID 无效")
                return
            }
            executor.execute {
                var socket: BluetoothSocket? = null
                try {
                    socket = device.createRfcommSocketToServiceRecord(sppUuid)
                    socket.connect()
                } catch (e: Exception) {
                    post(onStatus, "SPP 探测连接失败：${e.message}")
                    closeQuietly(socket)
                    return@execute
                }
                try {
                    val out = socket.outputStream
                    val input = socket.inputStream
                    val buffer = ByteArray(512)
                    for (msgId in from..to) {
                        val frame = WuqiCliProtocol.buildCliMessage(moduleId, msgId, ByteArray(0))
                        out.write(frame)
                        out.flush()
                        val deadline = System.currentTimeMillis() + 180
                        while (System.currentTimeMillis() < deadline) {
                            if (input.available() > 0) {
                                val read = input.read(buffer)
                                if (read > 0) {
                                    val data = buffer.copyOfRange(0, read)
                                    mainHandler.post { onResponse(msgId, data) }
                                }
                            } else {
                                Thread.sleep(20)
                            }
                        }
                    }
                    post(onStatus, "SPP 探测完成：msgID $from..$to")
                } catch (e: Exception) {
                    post(onStatus, "SPP 探测异常：${e.message}")
                } finally {
                    closeQuietly(socket)
                }
            }
            return
        }

        if (serviceUuid == null || writeUuid == null) {
            post(onStatus, "BLE Service / 写入特征 UUID 无效")
            return
        }
        mainHandler.post {
            try {
                device.connectGatt(appContext, false, object : BluetoothGattCallback() {
                    var currentMsgId = from

                    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                        if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                            gatt.discoverServices()
                        } else {
                            post(onStatus, "BLE 探测连接结束：status=$status state=$newState")
                            gatt.close()
                        }
                    }

                    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                        val service = gatt.getService(serviceUuid)
                        val writeChar = service?.getCharacteristic(writeUuid)
                        if (writeChar == null) {
                            post(onStatus, "未找到写入特征 $writeUuid")
                            gatt.close()
                            return
                        }
                        val notifyChar = notifyUuid?.let { service.getCharacteristic(it) }
                        if (notifyChar != null) {
                            gatt.setCharacteristicNotification(notifyChar, true)
                            notifyChar.getDescriptor(CCCD_UUID)?.let { descriptor ->
                                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                                gatt.writeDescriptor(descriptor)
                            }
                        }
                        mainHandler.postDelayed({ sendNext(gatt, writeChar) }, 350)
                    }

                    fun sendNext(gatt: BluetoothGatt, writeChar: BluetoothGattCharacteristic) {
                        if (currentMsgId > to) {
                            post(onStatus, "BLE 探测完成：msgID $from..$to")
                            gatt.close()
                            return
                        }
                        val frame = WuqiCliProtocol.buildCliMessage(moduleId, currentMsgId, ByteArray(0))
                        writeChar.value = frame
                        writeChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        gatt.writeCharacteristic(writeChar)
                    }

                    override fun onCharacteristicWrite(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        status: Int
                    ) {
                        currentMsgId++
                        mainHandler.postDelayed({ sendNext(gatt, characteristic) }, 150)
                    }

                    override fun onCharacteristicChanged(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        value: ByteArray
                    ) {
                        val msgId = (currentMsgId - 1).coerceAtLeast(from)
                        mainHandler.post { onResponse(msgId, value) }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onCharacteristicChanged(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic
                    ) {
                        val value = characteristic.value ?: return
                        val msgId = (currentMsgId - 1).coerceAtLeast(from)
                        mainHandler.post { onResponse(msgId, value) }
                    }
                })
            } catch (_: SecurityException) {
                post(onStatus, "系统蓝牙权限未授予，无法探测")
            } catch (e: Exception) {
                post(onStatus, "BLE 探测异常：${e.message}")
            }
        }
    }

    /** 连接后列出全部 GATT 服务与特征，帮助确定正确的写入 UUID。 */
    @SuppressLint("MissingPermission")
    fun discoverBleServices(device: BluetoothDevice, onStatus: (String) -> Unit) {
        if (!isLinkEnabled) {
            post(onStatus, "当前为严格零权限版本，无法读取 BLE 服务")
            return
        }
        mainHandler.post {
            try {
                device.connectGatt(appContext, false, object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                        if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                            post(onStatus, "BLE 已连接，正在发现服务…")
                            gatt.discoverServices()
                        } else {
                            post(onStatus, "BLE 连接结束：status=$status state=$newState")
                            gatt.close()
                        }
                    }

                    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            post(onStatus, "BLE 服务发现失败：status=$status")
                            gatt.close()
                            return
                        }
                        val report = buildString {
                            append("BLE 服务列表（${device.name ?: device.address}）：\n")
                            for (service in gatt.services) {
                                append("Service ${service.uuid}\n")
                                for (c in service.characteristics) {
                                    val props = buildList {
                                        if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("WRITE")
                                        if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("WRITE_NR")
                                        if (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("NOTIFY")
                                        if (c.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("READ")
                                    }
                                    append("   Char ${c.uuid} [${props.joinToString(",")}]\n")
                                }
                            }
                        }
                        post(onStatus, report.trimEnd())
                        gatt.close()
                    }
                })
            } catch (_: SecurityException) {
                post(onStatus, "系统蓝牙权限未授予，无法读取 BLE 服务")
            } catch (e: Exception) {
                post(onStatus, "BLE 连接异常：${e.message}")
            }
        }
    }

    private fun closeQuietly(socket: BluetoothSocket?) {
        runCatching { socket?.close() }
    }

    private fun post(onStatus: (String) -> Unit, message: String) {
        mainHandler.post { onStatus(message) }
    }

    companion object {
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** 建立 SPP 链路后先静置，避免首帧被耳机吞掉。 */
        private const val SETTLE_MS = 350L

        /** 单次读取应答的时间窗。 */
        private const val READ_WINDOW_MS = 2200L

        /** 无应答时补发前的等待。 */
        private const val RETRY_DELAY_MS = 250L
    }
}
