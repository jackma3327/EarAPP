package com.yscoco.yssound.local

/**
 * 耳机按键可映射的本地动作。
 * funcId 取值来自公开逆向的伍奇/QCY 芯片按键功能表（0=无动作 … 11=ANC 切换）。
 */
enum class KeyAction(val funcId: Int, val label: String) {
    DISABLED(0, "关闭（无动作）"),
    PLAY_PAUSE(1, "播放 / 暂停"),
    PREV_TRACK(2, "上一曲"),
    NEXT_TRACK(3, "下一曲"),
    VOICE_ASSISTANT(4, "语音助手"),
    VOLUME_UP(5, "音量 +"),
    VOLUME_DOWN(6, "音量 -"),
    GAME_MODE(7, "游戏模式"),
    ANSWER_CALL(8, "接听电话"),
    REJECT_CALL(9, "拒接电话"),
    ANC_TOGGLE(11, "降噪 / 通透切换");

    companion object {
        fun fromFuncId(funcId: Int): KeyAction =
            entries.firstOrNull { it.funcId == funcId } ?: DISABLED
    }
}

enum class EarSide(val label: String) {
    LEFT("左耳"),
    RIGHT("右耳")
}

/**
 * 手势与 keyId 映射（伍奇/QCY 芯片）：
 * 左耳 单击=1 双击=3 三击=5 长按=7；右耳 单击=2 双击=4 三击=6 长按=8。
 */
enum class Gesture(val label: String, val leftKeyId: Int, val rightKeyId: Int) {
    SINGLE("单击", 1, 2),
    DOUBLE("双击", 3, 4),
    TRIPLE("三击", 5, 6),
    LONG_PRESS("长按", 7, 8);

    fun keyId(side: EarSide): Int = if (side == EarSide.LEFT) leftKeyId else rightKeyId

    /**
     * 「原声」SPP 协议 keyId —— **左右耳交错排列**：
     *
     * | 手势 | 左耳 | 右耳 |
     * |---|---|---|
     * | 单击 | 1 | 2 |
     * | 双击 | 3 | 4 |
     * | 三击 | 5 | 6 |
     * | 长按 | 7 | 8 |
     *
     * 依据（3 组独立证据）：
     * 1. 原版 App 左耳页显示 + 按键表原始值，8/8 全部吻合；
     * 2. 原版 App 右耳页显示 + 按键表原始值，8/8 全部吻合；
     * 3. 标定时 7 个手势的写入帧顺序为 1,3,5,7,2,4,6，
     *    按本映射解读正好是「左单击→左双击→左三击→左长按→右单击→右双击→右三击」。
     */
    fun yscocoKeyId(side: EarSide): Int {
        val base = if (side == EarSide.LEFT) 1 else 2
        return base + when (this) {
            SINGLE -> 0
            DOUBLE -> 2
            TRIPLE -> 4
            LONG_PRESS -> 6
        }
    }

    companion object {
        fun fromKeyId(keyId: Int): Gesture? =
            entries.firstOrNull { it.leftKeyId == keyId || it.rightKeyId == keyId }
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

enum class ProtocolMode(val label: String) {
    YSCOCO_SPP("原声 SPP 帧（seq cmd dir len payload）"),
    WUQI_CLI("伍奇 CLI 帧（23 23 … 40 40）"),
    WUQI_PACK("伍奇 Pack 帧（D0 D2 C5 C2 …）"),
    QCY_FRAME("QCY 帧（FF len cmd plen …）"),
    DIRECT_CHAR("直写特征（keyId funcId）");

    companion object {
        fun fromLabel(label: String): ProtocolMode =
            entries.firstOrNull { it.label == label } ?: YSCOCO_SPP
    }
}

/** 本地按键映射：写入耳机前先在本机保存，断线重连后仍可恢复。 */
data class KeyMapping(
    val side: EarSide,
    val gesture: Gesture,
    val action: KeyAction
) {
    fun keyId(): Int = gesture.keyId(side)

    fun funcId(): Int = action.funcId

    fun key(): String = "key_${side.name}_${gesture.name}"

    /** 按键配置负载：[keyId, funcId] */
    fun payload(): ByteArray = byteArrayOf(keyId().toByte(), funcId().toByte())
}
