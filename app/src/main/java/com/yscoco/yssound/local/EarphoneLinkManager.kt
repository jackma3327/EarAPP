package com.yscoco.yssound.local

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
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
 * - 不主动发起运行时权限申请，不弹出自定义权限申请框；
 *   Android 12+ 的蓝牙运行时授权由系统自行提示，拒绝时仅记录状态。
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

    /** 判断耳机是否声明了经典蓝牙 SPP 服务，帮助选择通信方式。 */
    @SuppressLint("MissingPermission")
    fun describeDevice(device: BluetoothDevice): String {
        val uuids = try {
            device.uuids?.joinToString(", ") { it.toString() } ?: "未声明"
        } catch (_: SecurityException) {
            "无权限读取"
        }
        val spp = uuids.contains(SPP_UUID.toString(), ignoreCase = true)
        return buildString {
            append("设备：${device.name ?: "未知"} [${device.address}]\n")
            append("已声明 UUID：$uuids\n")
            append("经典蓝牙 SPP：${if (spp) "支持" else "未声明（建议改用 BLE GATT）"}")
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
     * 经典蓝牙 SPP 写入。
     * 注意：不能在读取 ACK 之前关闭 outputStream，否则会得到 “Socket closed”。
     */
    @SuppressLint("MissingPermission")
    fun writeKeyViaSpp(
        device: BluetoothDevice,
        serviceUuid: UUID,
        packet: ByteArray,
        onStatus: (String) -> Unit
    ) {
        if (!isLinkEnabled) {
            post(onStatus, "当前为严格零权限版本，无法向耳机写入按键配置")
            return
        }
        executor.execute {
            var socket: BluetoothSocket? = null
            try {
                socket = device.createRfcommSocketToServiceRecord(serviceUuid)
                try {
                    adapter?.cancelDiscovery()
                } catch (_: SecurityException) {
                    // 忽略
                }
                socket.connect()
            } catch (_: SecurityException) {
                post(onStatus, "系统蓝牙权限未授予，无法连接耳机")
                closeQuietly(socket)
                return@execute
            } catch (e: IOException) {
                post(
                    onStatus,
                    "SPP 连接失败：${e.message}\n" +
                        "该耳机可能不支持经典蓝牙 SPP，或已被其他应用占用；请改用 BLE GATT 并填入正确的 Service / Characteristic UUID。"
                )
                closeQuietly(socket)
                return@execute
            } catch (e: Exception) {
                post(onStatus, "SPP 连接异常：${e.message}")
                closeQuietly(socket)
                return@execute
            }

            try {
                val out = socket.outputStream
                out.write(packet)
                out.flush()
                post(onStatus, "SPP 已发送 ${packet.size} 字节，等待耳机 ACK（1.5 秒）…")
                val ack = readAckWithTimeout(socket, 1500)
                if (ack >= 0) {
                    post(onStatus, "SPP 写入成功，耳机 ACK=0x%02X".format(ack))
                } else {
                    post(onStatus, "SPP 数据已发送，但未收到 ACK（按键配置帧可能与该耳机协议不匹配）")
                }
            } catch (_: SecurityException) {
                post(onStatus, "系统蓝牙权限未授予，无法写入")
            } catch (e: IOException) {
                post(onStatus, "SPP 写入失败：${e.message}")
            } catch (e: Exception) {
                post(onStatus, "SPP 写入异常：${e.message}")
            } finally {
                closeQuietly(socket)
            }
        }
    }

    private fun readAckWithTimeout(socket: BluetoothSocket, timeoutMs: Long): Int {
        val future = ackExecutor.submit<Int> { socket.inputStream.read() }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            future.cancel(true)
            -1
        }
    }

    /** BLE GATT 写入：优先带应答写入，失败时退回无应答写入。 */
    @SuppressLint("MissingPermission")
    fun writeKeyViaBle(
        device: BluetoothDevice,
        serviceUuid: UUID,
        characteristicUuid: UUID,
        packet: ByteArray,
        onStatus: (String) -> Unit
    ) {
        if (!isLinkEnabled) {
            post(onStatus, "当前为严格零权限版本，无法向耳机写入按键配置")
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
                        val characteristic = gatt.getService(serviceUuid)
                            ?.getCharacteristic(characteristicUuid)
                        if (characteristic == null) {
                            post(
                                onStatus,
                                "未找到 Service=$serviceUuid / Characteristic=$characteristicUuid，请先点击「读取 BLE 服务」确认 UUID"
                            )
                            gatt.close()
                            return
                        }
                        characteristic.value = packet
                        characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        var ok = gatt.writeCharacteristic(characteristic)
                        if (!ok) {
                            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                            ok = gatt.writeCharacteristic(characteristic)
                            post(onStatus, if (ok) "已改用无应答写入并提交" else "BLE 写入提交失败")
                        } else {
                            post(onStatus, "BLE 按键配置帧已提交，等待写入结果…")
                        }
                    }

                    override fun onCharacteristicWrite(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        status: Int
                    ) {
                        post(
                            onStatus,
                            if (status == BluetoothGatt.GATT_SUCCESS) {
                                "BLE 写入成功（特征 ${characteristic.uuid}）"
                            } else {
                                "BLE 写入返回错误 status=$status"
                            }
                        )
                        gatt.close()
                    }
                })
            } catch (_: SecurityException) {
                post(onStatus, "系统蓝牙权限未授予，无法连接耳机")
            } catch (e: Exception) {
                post(onStatus, "BLE 连接异常：${e.message}")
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
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
