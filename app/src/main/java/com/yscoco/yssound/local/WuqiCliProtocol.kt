package com.yscoco.yssound.local

/**
 * 伍奇（Wuqi）芯片 CLI 协议实现。
 *
 * 全部常量与算法均来自 air.apk 内未加密的 `org.wuqi.android.sdk.cli.*` / `org.wuqi.android.core.base.CommonFuns`
 * （通过 REA + androguard 反编译 classes8.dex 得到），本文件为等价重写，不含任何远端通信逻辑。
 *
 * CLI 帧（CLIProcessor.createSendMsg）：
 *   23 23 | moduleID(2,LE) | crc16(2,LE) | msgID(2,LE) | control(1) | reserved(1) | len(2,LE) | sn(2,LE) | payload | 40 40
 *   其中 crc16 = CRC32(payload) 的高 16 位；len = payload 字节数。
 *
 * Pack 帧（CLIProcessor.createPackSendMsg）：
 *   D0 D2 C5 C2 | version(1) | packLen(2,LE) | type(1) | frameControl(1) | sn(2,LE) | hec(1) | payload | FCS(4,LE)
 *   其中 hec = Crc8([version, packLen(2), type, frameControl, sn(2)])，FCS = CRC32(packHeader + payload)。
 */
object WuqiCliProtocol {

    val SYNC_WORDS = byteArrayOf(0xD0.toByte(), 0xD2.toByte(), 0xC5.toByte(), 0xC2.toByte())
    private const val START_BYTE: Byte = 0x23
    private const val END_BYTE: Byte = 0x40

    private val CRC32_TABLE = IntArray(256) { index ->
        var c = index
        repeat(8) {
            c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1
        }
        c
    }

    // CRC-8，多项式 0x5E（表由 SDK 静态初始化还原）
    private val CRC8_TABLE = ByteArray(256) { index ->
        var c = index
        repeat(8) {
            c = if (c and 0x80 != 0) ((c shl 1) xor 0x5E) and 0xFF else (c shl 1) and 0xFF
        }
        c.toByte()
    }

    fun crc32(data: ByteArray, length: Int = data.size): Long {
        var crc = -1
        for (i in 0 until length) {
            crc = CRC32_TABLE[(crc xor (data[i].toInt() and 0xFF)) and 0xFF] xor ((crc ushr 8) and 0xFFFFFF)
        }
        return crc.inv().toLong() and 0xFFFFFFFFL
    }

    fun crc16(data: ByteArray): Int = ((crc32(data) ushr 16).toInt()) and 0xFFFF

    fun crc8(data: ByteArray): Byte {
        var crc = 0xFF
        for (b in data) {
            crc = CRC8_TABLE[(crc xor (b.toInt() and 0xFF)) and 0xFF].toInt() and 0xFF
        }
        return (crc xor 0xFF).toByte()
    }

    fun le2(value: Int): ByteArray =
        byteArrayOf((value and 0xFF).toByte(), ((value ushr 8) and 0xFF).toByte())

    fun le4(value: Long): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte()
    )

    fun buildCliMessage(
        moduleId: Int,
        msgId: Int,
        payload: ByteArray,
        control: Int = 1,
        reserved: Int = 0,
        sn: Int = 0,
        withStartEnd: Boolean = true
    ): ByteArray {
        val header = le2(moduleId) +
            le2(crc16(payload)) +
            le2(msgId) +
            byteArrayOf(control.toByte(), reserved.toByte()) +
            le2(payload.size) +
            le2(sn)
        val out = ArrayList<Byte>(header.size + payload.size + 4)
        if (withStartEnd) {
            out.add(START_BYTE)
            out.add(START_BYTE)
        }
        header.forEach { out.add(it) }
        payload.forEach { out.add(it) }
        if (withStartEnd) {
            out.add(END_BYTE)
            out.add(END_BYTE)
        }
        return out.toByteArray()
    }

    fun buildPackMessage(
        payload: ByteArray,
        version: Int = 0,
        packLen: Int = 8 + payload.size + 4,
        type: Int = 0,
        frameControl: Int = 0,
        sn: Int = 0
    ): ByteArray {
        val hecSource = byteArrayOf(version.toByte()) +
            le2(packLen) +
            byteArrayOf(type.toByte(), frameControl.toByte()) +
            le2(0)
        val hec = crc8(hecSource)
        val packHeader = byteArrayOf(version.toByte()) +
            le2(packLen) +
            byteArrayOf(type.toByte(), frameControl.toByte()) +
            le2(sn) +
            byteArrayOf(hec)
        val fcs = le4(crc32(packHeader + payload))
        return SYNC_WORDS + packHeader + payload + fcs
    }

    /** QCY 系（同样基于伍奇芯片）帧格式：[0xFF, bodyLen, cmdId, paramLen, ...params] */
    fun buildQcyFrame(cmdId: Int, params: ByteArray): ByteArray {
        val bodyLen = 2 + params.size
        return byteArrayOf(0xFF.toByte(), bodyLen.toByte(), cmdId.toByte(), params.size.toByte()) + params
    }

    fun hex(data: ByteArray): String = data.joinToString(" ") { "%02X".format(it) }

    fun parseHex(text: String): ByteArray? {
        val cleaned = text.replace(" ", "").replace(":", "").replace("-", "")
        if (cleaned.isEmpty() || cleaned.length % 2 != 0) return null
        return runCatching {
            ByteArray(cleaned.length / 2) { cleaned.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }

    data class ParsedFrame(
        val kind: String,
        val moduleId: Int = -1,
        val msgId: Int = -1,
        val cmdId: Int = -1,
        val payload: ByteArray = ByteArray(0),
        val raw: ByteArray
    ) {
        fun describe(): String = buildString {
            append("[$kind]")
            if (moduleId >= 0) append(" module=$moduleId")
            if (msgId >= 0) append(" msg=$msgId")
            if (cmdId >= 0) append(" cmd=0x%02X".format(cmdId))
            append(" payload=${hex(payload)}")
        }
    }

    fun parse(data: ByteArray): ParsedFrame? {
        if (data.size < 4) return null
        return when {
            data[0] == START_BYTE && data[1] == START_BYTE && data.size >= 16 -> {
                val moduleId = u16le(data, 2)
                val msgId = u16le(data, 6)
                val len = u16le(data, 11)
                val end = minOf(data.size - 2, 14 + len)
                ParsedFrame("CLI", moduleId, msgId, -1, data.copyOfRange(14, maxOf(14, end)), data)
            }

            data[0] == SYNC_WORDS[0] && data[1] == SYNC_WORDS[1] && data.size >= 16 -> {
                val payloadEnd = data.size - 4
                ParsedFrame("PACK", -1, -1, -1, data.copyOfRange(12, maxOf(12, payloadEnd)), data)
            }

            data[0] == 0xFF.toByte() && data.size >= 4 -> {
                val cmdId = data[2].toInt() and 0xFF
                val paramLen = data[3].toInt() and 0xFF
                val end = minOf(data.size, 4 + paramLen)
                ParsedFrame("QCY", -1, -1, cmdId, data.copyOfRange(4, maxOf(4, end)), data)
            }

            else -> ParsedFrame("RAW", raw = data)
        }
    }

    private fun u16le(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)
}
