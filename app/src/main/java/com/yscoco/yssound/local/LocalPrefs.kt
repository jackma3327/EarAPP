package com.yscoco.yssound.local

import android.content.Context

/** 所有配置仅保存在本机 SharedPreferences，不涉及网络与云端同步。 */
class LocalPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("earphone_local_only", Context.MODE_PRIVATE)

    var deviceAddress: String?
        get() = prefs.getString("device_address", null)
        set(value) = prefs.edit().putString("device_address", value).apply()

    var deviceName: String?
        get() = prefs.getString("device_name", null)
        set(value) = prefs.edit().putString("device_name", value).apply()

    var transport: Transport
        get() = Transport.fromLabel(prefs.getString("transport", Transport.SPP.label) ?: "")
        set(value) = prefs.edit().putString("transport", value.label).apply()

    var sppUuid: String
        get() = prefs.getString("spp_uuid", DEFAULT_SPP_UUID) ?: DEFAULT_SPP_UUID
        set(value) = prefs.edit().putString("spp_uuid", value).apply()

    var bleServiceUuid: String
        get() = prefs.getString("ble_service_uuid", DEFAULT_BLE_SERVICE_UUID) ?: DEFAULT_BLE_SERVICE_UUID
        set(value) = prefs.edit().putString("ble_service_uuid", value).apply()

    var bleCharacteristicUuid: String
        get() = prefs.getString("ble_char_uuid", DEFAULT_BLE_CHAR_UUID) ?: DEFAULT_BLE_CHAR_UUID
        set(value) = prefs.edit().putString("ble_char_uuid", value).apply()

    var localListenerEnabled: Boolean
        get() = prefs.getBoolean("local_listener", false)
        set(value) = prefs.edit().putBoolean("local_listener", value).apply()

    var lastEvent: String
        get() = prefs.getString("last_key_event", "") ?: ""
        set(value) = prefs.edit().putString("last_key_event", value).apply()

    fun saveLastEvent(message: String) {
        lastEvent = message
    }

    fun saveMapping(mapping: KeyMapping) {
        prefs.edit().putInt(mapping.key(), mapping.action.code).apply()
    }

    fun getAction(side: EarSide, gesture: Gesture): KeyAction =
        KeyAction.fromCode(prefs.getInt(KeyMapping(side, gesture, KeyAction.DISABLED).key(), 0))

    fun describeMappings(): String = buildString {
        for (side in EarSide.entries) {
            for (gesture in Gesture.entries) {
                append("${side.label}·${gesture.label} → ${getAction(side, gesture).label}\n")
            }
        }
    }

    companion object {
        const val DEFAULT_SPP_UUID = "00001101-0000-1000-8000-00805F9B34FB"
        const val DEFAULT_BLE_SERVICE_UUID = "0000ffe0-0000-1000-8000-00805f9b34fb"
        const val DEFAULT_BLE_CHAR_UUID = "0000ffe1-0000-1000-8000-00805f9b34fb"
    }
}
