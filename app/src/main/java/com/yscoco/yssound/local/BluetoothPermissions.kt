package com.yscoco.yssound.local

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * 蓝牙 / 附近设备运行时权限。
 *
 * - Android 12+（API 31+）：需要 [Manifest.permission.BLUETOOTH_SCAN]（附近的设备·扫描）
 *   与 [Manifest.permission.BLUETOOTH_CONNECT]（附近的设备·连接已配对耳机）。
 *   两者同属系统「附近的设备」权限组，系统只弹一次授权框。
 * - Android 6~11（API 23~30）：BLE 扫描必须申请定位权限；
 *   BLUETOOTH / BLUETOOTH_ADMIN 为安装期权限，无需运行时申请。
 *
 * 重要约束：**只申请当前 APK 实际声明过的权限**。
 * zeroPermission 风味没有声明任何 uses-permission，因此 [requestable] 恒为空，
 * 该版本永远不会弹出任何授权框，也不会连接耳机。
 *
 * 本工程不申请、也不声明任何网络、定位追踪、相机、麦克风、通讯录、电话、通知等权限。
 */
object BluetoothPermissions {

    private val ANDROID_12_PLUS = listOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT
    )

    private val LEGACY = listOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    )

    /** 当前系统版本下，本应用运行所需的运行时权限。 */
    fun required(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ANDROID_12_PLUS else LEGACY

    /** 合并后 Manifest 中实际声明的权限集合。 */
    fun declared(context: Context): Set<String> = runCatching {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        info.requestedPermissions?.toSet() ?: emptySet()
    }.getOrDefault(emptySet())

    /** 需要申请且确实声明过的权限。 */
    fun requestable(context: Context): List<String> {
        val declared = declared(context)
        return required().filter { declared.contains(it) }
    }

    /** 尚未授予的权限。 */
    fun missing(context: Context): List<String> = requestable(context).filter {
        context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
    }

    fun label(permission: String): String = when (permission) {
        Manifest.permission.BLUETOOTH_SCAN -> "附近的设备 · 扫描蓝牙耳机"
        Manifest.permission.BLUETOOTH_CONNECT -> "附近的设备 · 连接已配对耳机"
        Manifest.permission.ACCESS_FINE_LOCATION -> "位置信息（Android 11 及以下扫描蓝牙必需）"
        Manifest.permission.ACCESS_COARSE_LOCATION -> "位置信息（大致位置）"
        else -> permission
    }
}
