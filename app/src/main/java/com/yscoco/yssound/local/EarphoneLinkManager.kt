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
import java.util.UUID
import java.util.concurrent.Executors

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
                socket.outputStream.use { out ->
                    out.write(packet)
                    out.flush()
                }
                val ack = socket.inputStream.read()
                post(onStatus, "SPP 按键配置已写入 ${device.name ?: device.address}，ACK=0x${ack.toString(16)}")
            } catch (_: SecurityException) {
                post(onStatus, "系统蓝牙权限未授予，无法连接耳机")
            } catch (e: Exception) {
                post(onStatus, "SPP 连接/写入失败：${e.message}")
            } finally {
                runCatching { socket?.close() }
            }
        }
    }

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
                            post(onStatus, "未找到服务/特征 UUID，请核对耳机协议参数")
                            gatt.close()
                            return
                        }
                        characteristic.value = packet
                        characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        val ok = gatt.writeCharacteristic(characteristic)
                        post(onStatus, if (ok) "BLE 按键配置帧已发送" else "BLE 写入失败")
                        executor.execute {
                            Thread.sleep(300)
                            gatt.close()
                        }
                    }
                })
            } catch (_: SecurityException) {
                post(onStatus, "系统蓝牙权限未授予，无法连接耳机")
            } catch (e: Exception) {
                post(onStatus, "BLE 连接异常：${e.message}")
            }
        }
    }

    private fun post(onStatus: (String) -> Unit, message: String) {
        mainHandler.post { onStatus(message) }
    }
}
