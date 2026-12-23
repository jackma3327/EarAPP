package com.yscoco.yssound.local

/** 耳机按键可映射的本地动作，与远端服务器完全无关。 */
enum class KeyAction(val code: Int, val label: String) {
    DISABLED(0x00, "关闭（无动作）"),
    PLAY_PAUSE(0x01, "播放 / 暂停"),
    NEXT_TRACK(0x02, "下一曲"),
    PREV_TRACK(0x03, "上一曲"),
    VOLUME_UP(0x04, "音量 +"),
    VOLUME_DOWN(0x05, "音量 -"),
    ANC_TOGGLE(0x06, "降噪 / 通透切换"),
    VOICE_ASSISTANT(0x07, "语音助手（本地唤起）");

    companion object {
        fun fromCode(code: Int): KeyAction =
            entries.firstOrNull { it.code == code } ?: DISABLED
    }
}

enum class EarSide(val code: Int, val label: String) {
    LEFT(0x01, "左耳"),
    RIGHT(0x02, "右耳");

    companion object {
        fun fromCode(code: Int): EarSide = if (code == 0x02) RIGHT else LEFT
    }
}

enum class Gesture(val code: Int, val label: String) {
    SINGLE(0x01, "单击"),
    DOUBLE(0x02, "双击"),
    TRIPLE(0x03, "三击"),
    LONG_PRESS(0x04, "长按");

    companion object {
        fun fromCode(code: Int): Gesture =
            entries.firstOrNull { it.code == code } ?: SINGLE
    }
}

enum class Transport(val label: String) {
    SPP("蓝牙串口 SPP"),
    BLE("低功耗蓝牙 BLE GATT");

    companion object {
        fun fromLabel(label: String): Transport =
            entries.firstOrNull { it.label == label } ?: SPP
    }
}

/**
 * 本地按键映射：写入耳机前先在本机保存，断线重连后仍可恢复。
 * 协议为通用占位格式，实际产品的私有命令字节需按耳机固件协议替换 buildPacket()。
 */
data class KeyMapping(
    val side: EarSide,
    val gesture: Gesture,
    val action: KeyAction
) {
    fun key(): String = "key_${side.code}_${gesture.code}"

    companion object {
        /**
         * 通用 9 字节按键配置帧：
         * AA 55 | CMD(0x0B) | SIDE | GESTURE | ACTION | XOR_CHECKSUM | 0D 0A
         * 如目标耳机使用杰理 RCSP / 伍奇 CLI 协议，请在此替换为对应厂商帧格式。
         */
        fun buildPacket(side: EarSide, gesture: Gesture, action: KeyAction): ByteArray {
            val payload = byteArrayOf(
                0xAA.toByte(),
                0x55.toByte(),
                0x0B,
                side.code.toByte(),
                gesture.code.toByte(),
                action.code.toByte()
            )
            var checksum = 0
            for (b in payload) checksum = checksum xor (b.toInt() and 0xFF)
            return payload + byteArrayOf(checksum.toByte(), 0x0D, 0x0A)
        }
    }
}
