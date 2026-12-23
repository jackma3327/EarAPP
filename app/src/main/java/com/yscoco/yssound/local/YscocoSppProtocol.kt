package com.yscoco.yssound.local

/**
 * 「原声」App 与 Double Tune 系列耳机之间的 SPP 私有协议。
 *
 * 帧结构（已在真机 logcat 中逐帧验证，25/25 帧长度自洽）：
 *   [seq(1)] [cmd(1)] [dir(1)] [flags=0x00(1)] [len(1)] [payload(len)]
 *   dir: 0x01 = App→耳机, 0x02 = 耳机→App, 0x03 = 耳机主动通知
 *
 * 已观测命令：
 *   - 0x27 查询/数据：payload = [subId, 0x00]；subId=0x05 读取按键表，0xFF 请求全量数据
 *   - 0x22 设置按键：payload = [keyId, 0x01, funcId]，耳机原样回显
 *   - 0x28 通知（dir=0x03）：payload = [0x01, 0x02, L, R]（电量百分比）
 *
 * 按键表响应：payload = [0x05, 0x18, (keyId, 0x01, funcId) × 8]
 * keyId：左耳 单击=1 双击=2 三击=3 长按=4；右耳 单击=5 双击=6 三击=7 长按=8
 */
object YscocoSppProtocol {

    const val CMD_DATA: Int = 0x27
    const val CMD_SET_KEY: Int = 0x22
    const val CMD_NOTIFY: Int = 0x28

    const val DIR_TX: Int = 0x01
    const val DIR_RX: Int = 0x02
    const val DIR_NOTIFY: Int = 0x03

    const val SUB_KEY_TABLE: Int = 0x05
    const val SUB_ALL_DATA: Int = 0xFF

    fun buildFrame(seq: Int, cmd: Int, dir: Int, payload: ByteArray): ByteArray {
        val header = byteArrayOf(
            (seq and 0xFF).toByte(),
            (cmd and 0xFF).toByte(),
            (dir and 0xFF).toByte(),
            0x00,
            (payload.size and 0xFF).toByte()
        )
        return header + payload
    }

    fun readKeyTable(seq: Int): ByteArray =
        buildFrame(seq, CMD_DATA, DIR_TX, byteArrayOf(SUB_KEY_TABLE.toByte(), 0x00))

    fun requestAllData(seq: Int): ByteArray =
        buildFrame(seq, CMD_DATA, DIR_TX, byteArrayOf(SUB_ALL_DATA.toByte(), 0x00))

    fun query(seq: Int, subId: Int): ByteArray =
        buildFrame(seq, CMD_DATA, DIR_TX, byteArrayOf((subId and 0xFF).toByte(), 0x00))

    fun setKey(seq: Int, keyId: Int, funcId: Int): ByteArray = buildFrame(
        seq,
        CMD_SET_KEY,
        DIR_TX,
        byteArrayOf((keyId and 0xFF).toByte(), 0x01, (funcId and 0xFF).toByte())
    )

    data class Frame(
        val seq: Int,
        val cmd: Int,
        val dir: Int,
        val flags: Int,
        val payload: ByteArray,
        val raw: ByteArray
    ) {
        fun describe(): String = buildString {
            append("[seq=%02X cmd=%02X dir=%02X len=%d] ".format(seq, cmd, dir, payload.size))
            append(payload.joinToString(" ") { "%02X".format(it) })
        }
    }

    /** 从字节流中提取完整帧，返回剩余未解析字节。 */
    fun extractFrames(buffer: ByteArray): Pair<List<Frame>, ByteArray> {
        val frames = mutableListOf<Frame>()
        var index = 0
        while (buffer.size - index >= 5) {
            val len = buffer[index + 4].toInt() and 0xFF
            val total = 5 + len
            if (buffer.size - index < total) break
            val raw = buffer.copyOfRange(index, index + total)
            frames.add(
                Frame(
                    seq = raw[0].toInt() and 0xFF,
                    cmd = raw[1].toInt() and 0xFF,
                    dir = raw[2].toInt() and 0xFF,
                    flags = raw[3].toInt() and 0xFF,
                    payload = raw.copyOfRange(5, total),
                    raw = raw
                )
            )
            index += total
        }
        return frames to buffer.copyOfRange(index, buffer.size)
    }

    /** 解析按键表响应：payload = [0x05, 0x18, (keyId, 0x01, funcId) × N] */
    fun parseKeyTable(payload: ByteArray): Map<Int, Int> {
        if (payload.size < 2 || (payload[0].toInt() and 0xFF) != SUB_KEY_TABLE) return emptyMap()
        val result = LinkedHashMap<Int, Int>()
        var i = 2
        while (i + 2 < payload.size) {
            val keyId = payload[i].toInt() and 0xFF
            val funcId = payload[i + 2].toInt() and 0xFF
            result[keyId] = funcId
            i += 3
        }
        return result
    }

    fun parseBattery(payload: ByteArray): Pair<Int, Int>? {
        if (payload.size < 4) return null
        return (payload[2].toInt() and 0xFF) to (payload[3].toInt() and 0xFF)
    }

    /**
     * 已真机标定的 funcId → 动作名。
     *
     * 标定方法：在原版「原声」App 中对 8 个手势逐一滚轮走完全部选项并保存，
     * 同时抓 logcat 的 `xx 22 01 00 03 keyId 01 funcId` 写入帧与界面回读，
     * 按时间对齐得到。8 个手势得到的 funcId 序列完全一致 ⇒ **funcId 全局统一**。
     *
     * 顺序即原版 App 滚轮从上到下的顺序。
     */
    val KNOWN_FUNC_LABELS: Map<Int, String> = linkedMapOf(
        0 to "无作用",
        7 to "播放/暂停",
        3 to "上一曲",
        4 to "下一曲",
        5 to "音量加",
        6 to "音量减",
        2 to "语音助手",
        8 to "游戏模式"
    )

    /** 该机型每个手势实际可选的动作（滚轮顺序），funcId 全局一致。 */
    val SUPPORTED_ACTIONS: List<Pair<Int, String>> = KNOWN_FUNC_LABELS.entries.map { it.key to it.value }

    /**
     * 原版「原声」App 的完整按键动作列表。
     * 来源：air.apk 资源表 `string/function_*` 的简体中文取值（14 项）。
     * 本机型（Double Tune-C1 Air）只开放前 8 项，见 [SUPPORTED_ACTIONS]；
     * 接听、挂断、ANC切换、拍照、功能锁定、回拨在滚轮中不出现。
     */
    val ORIGINAL_ACTIONS: List<String> = listOf(
        "无作用",
        "播放/暂停",
        "上一曲",
        "下一曲",
        "音量加",
        "音量减",
        "语音助手",
        "游戏模式",
        "接听",
        "挂断",
        "ANC切换",
        "拍照",
        "功能锁定",
        "回拨"
    )

    fun funcLabel(funcId: Int): String = KNOWN_FUNC_LABELS[funcId] ?: "未标定动作(funcId=$funcId)"

    /**
     * keyId → 手势标签。左右耳**交错**排列：
     * 1=左单击 2=右单击 3=左双击 4=右双击 5=左三击 6=右三击 7=左长按 8=右长按
     */
    fun keyLabel(keyId: Int): String = when (keyId) {
        1 -> "左耳·单击"
        2 -> "右耳·单击"
        3 -> "左耳·双击"
        4 -> "右耳·双击"
        5 -> "左耳·三击"
        6 -> "右耳·三击"
        7 -> "左耳·长按"
        8 -> "右耳·长按"
        else -> "keyId=$keyId"
    }

    /** 按「左耳四手势 → 右耳四手势」的顺序展示，便于阅读。 */
    private val DISPLAY_ORDER = listOf(1, 3, 5, 7, 2, 4, 6, 8)

    fun describeKeyTable(table: Map<Int, Int>): String = buildString {
        for (keyId in DISPLAY_ORDER) {
            val funcId = table[keyId] ?: continue
            append("${keyLabel(keyId)} → ${funcLabel(funcId)}\n")
        }
        for ((keyId, funcId) in table) {
            if (keyId !in DISPLAY_ORDER) append("${keyLabel(keyId)} → ${funcLabel(funcId)}\n")
        }
    }
}
