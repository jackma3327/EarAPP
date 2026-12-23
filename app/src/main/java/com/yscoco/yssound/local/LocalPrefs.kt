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

    var protocolMode: ProtocolMode
        get() = ProtocolMode.fromLabel(prefs.getString("protocol_mode", ProtocolMode.YSCOCO_SPP.label) ?: "")
        set(value) = prefs.edit().putString("protocol_mode", value.label).apply()

    var sppUuid: String
        get() = prefs.getString("spp_uuid", DEFAULT_SPP_UUID) ?: DEFAULT_SPP_UUID
        set(value) = prefs.edit().putString("spp_uuid", value).apply()

    var bleServiceUuid: String
        get() = prefs.getString("ble_service_uuid", DEFAULT_BLE_SERVICE_UUID) ?: DEFAULT_BLE_SERVICE_UUID
        set(value) = prefs.edit().putString("ble_service_uuid", value).apply()

    var bleCharacteristicUuid: String
        get() = prefs.getString("ble_char_uuid", DEFAULT_BLE_CHAR_UUID) ?: DEFAULT_BLE_CHAR_UUID
        set(value) = prefs.edit().putString("ble_char_uuid", value).apply()

    var bleNotifyUuid: String
        get() = prefs.getString("ble_notify_uuid", DEFAULT_BLE_NOTIFY_UUID) ?: DEFAULT_BLE_NOTIFY_UUID
        set(value) = prefs.edit().putString("ble_notify_uuid", value).apply()

    var moduleId: Int
        get() = prefs.getInt("module_id", 0)
        set(value) = prefs.edit().putInt("module_id", value).apply()

    var msgId: Int
        get() = prefs.getInt("msg_id", 0)
        set(value) = prefs.edit().putInt("msg_id", value).apply()

    var qcyCmdId: Int
        get() = prefs.getInt("qcy_cmd_id", 0x2B)
        set(value) = prefs.edit().putInt("qcy_cmd_id", value).apply()

    var customPayloadHex: String
        get() = prefs.getString("custom_payload_hex", "") ?: ""
        set(value) = prefs.edit().putString("custom_payload_hex", value).apply()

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
        prefs.edit().putInt(mapping.key(), mapping.funcId()).apply()
    }

    fun getAction(side: EarSide, gesture: Gesture): KeyAction =
        KeyAction.fromFuncId(prefs.getInt(KeyMapping(side, gesture, KeyAction.DISABLED).key(), 0))

    // ---- 「原声」SPP 协议实际写入耳机的 funcId（与上面的本地媒体按键动作互不干扰） ----

    private fun yscocoKey(side: EarSide, gesture: Gesture): String = "yscoco_${side.name}_${gesture.name}"

    fun saveYscocoFuncId(side: EarSide, gesture: Gesture, funcId: Int) {
        prefs.edit().putInt(yscocoKey(side, gesture), funcId).apply()
    }

    fun getYscocoFuncId(side: EarSide, gesture: Gesture): Int =
        prefs.getInt(yscocoKey(side, gesture), 0)

    fun describeMappings(): String = buildString {
        for (side in EarSide.entries) {
            for (gesture in Gesture.entries) {
                val funcId = getYscocoFuncId(side, gesture)
                append(
                    "${side.label}·${gesture.label} → ${YscocoSppProtocol.funcLabel(funcId)} " +
                        "(keyId=${gesture.yscocoKeyId(side)}, funcId=$funcId)\n"
                )
            }
        }
    }

    companion object {
        // 伍奇（Wuqi）芯片 CLI 通道 UUID，取自 air.apk 内 org.wuqi.android.core.base.UUIDValue
        // 设备实测仅声明标准 SPP(00001101)；伍奇 7033 通道用于 WQ70xx 芯片
        const val DEFAULT_SPP_UUID = "00001101-0000-1000-8000-00805F9B34FB"
        const val DEFAULT_BLE_SERVICE_UUID = "00007033-0000-1000-8000-00805F9B34FB"
        const val DEFAULT_BLE_CHAR_UUID = "00001001-0000-1000-8000-00805F9B34FB"
        const val DEFAULT_BLE_NOTIFY_UUID = "00001002-0000-1000-8000-00805F9B34FB"
    }
}
