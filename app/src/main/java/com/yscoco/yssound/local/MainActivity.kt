package com.yscoco.yssound.local

import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import java.util.UUID

class MainActivity : Activity() {

    private lateinit var prefs: LocalPrefs
    private lateinit var link: EarphoneLinkManager
    private lateinit var statusView: TextView
    private lateinit var deviceView: TextView
    private lateinit var responseView: TextView
    private lateinit var sideSpinner: Spinner
    private lateinit var gestureSpinner: Spinner
    private lateinit var actionSpinner: Spinner
    private lateinit var knownActionSpinner: Spinner
    private lateinit var transportSpinner: Spinner
    private lateinit var protocolSpinner: Spinner
    private lateinit var sppUuidEdit: EditText
    private lateinit var bleServiceUuidEdit: EditText
    private lateinit var bleCharUuidEdit: EditText
    private lateinit var bleNotifyUuidEdit: EditText
    private lateinit var moduleIdEdit: EditText
    private lateinit var msgIdEdit: EditText
    private lateinit var qcyCmdEdit: EditText
    private lateinit var funcIdEdit: EditText
    private lateinit var payloadHexEdit: EditText
    private lateinit var probeRangeEdit: EditText
    private lateinit var localListenerCheck: CheckBox

    private var rxBuffer = ByteArray(0)
    private var seq = 0
    private var intentFuncId: Int? = null

    private val statusCallback: (String) -> Unit = { message -> statusView.text = "状态：$message" }

    private val knownFuncIds = YscocoSppProtocol.KNOWN_FUNC_LABELS.keys.toList()

    private val responseCallback: (ByteArray) -> Unit = { data -> appendResponse(data) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = LocalPrefs(this)
        link = EarphoneLinkManager(this)

        statusView = findViewById(R.id.statusView)
        deviceView = findViewById(R.id.deviceView)
        responseView = findViewById(R.id.responseView)
        sideSpinner = findViewById(R.id.sideSpinner)
        gestureSpinner = findViewById(R.id.gestureSpinner)
        actionSpinner = findViewById(R.id.actionSpinner)
        knownActionSpinner = findViewById(R.id.knownActionSpinner)
        transportSpinner = findViewById(R.id.transportSpinner)
        protocolSpinner = findViewById(R.id.protocolSpinner)
        sppUuidEdit = findViewById(R.id.sppUuidEdit)
        bleServiceUuidEdit = findViewById(R.id.bleServiceUuidEdit)
        bleCharUuidEdit = findViewById(R.id.bleCharUuidEdit)
        bleNotifyUuidEdit = findViewById(R.id.bleNotifyUuidEdit)
        moduleIdEdit = findViewById(R.id.moduleIdEdit)
        msgIdEdit = findViewById(R.id.msgIdEdit)
        qcyCmdEdit = findViewById(R.id.qcyCmdEdit)
        funcIdEdit = findViewById(R.id.funcIdEdit)
        payloadHexEdit = findViewById(R.id.payloadHexEdit)
        probeRangeEdit = findViewById(R.id.probeRangeEdit)
        localListenerCheck = findViewById(R.id.localListenerCheck)

        setupSpinner(sideSpinner, EarSide.entries.map { it.label })
        setupSpinner(gestureSpinner, Gesture.entries.map { it.label })
        setupSpinner(actionSpinner, KeyAction.entries.map { it.label })
        setupSpinner(knownActionSpinner, knownFuncIds.map { YscocoSppProtocol.funcLabel(it) })
        setupSpinner(transportSpinner, Transport.entries.map { it.label })
        setupSpinner(protocolSpinner, ProtocolMode.entries.map { it.label })

        sppUuidEdit.setText(prefs.sppUuid)
        bleServiceUuidEdit.setText(prefs.bleServiceUuid)
        bleCharUuidEdit.setText(prefs.bleCharacteristicUuid)
        bleNotifyUuidEdit.setText(prefs.bleNotifyUuid)
        moduleIdEdit.setText(prefs.moduleId.toString())
        msgIdEdit.setText(prefs.msgId.toString())
        qcyCmdEdit.setText(prefs.qcyCmdId.toString())
        funcIdEdit.setText("0")
        payloadHexEdit.setText(prefs.customPayloadHex)
        probeRangeEdit.setText("0-63")
        transportSpinner.setSelection(Transport.entries.indexOf(prefs.transport))
        protocolSpinner.setSelection(ProtocolMode.entries.indexOf(prefs.protocolMode))
        localListenerCheck.isChecked = prefs.localListenerEnabled

        knownActionSpinner.onItemSelectedListener = SimpleItemSelected { index ->
            funcIdEdit.setText(knownFuncIds[index].toString())
        }

        updateDeviceView()
        statusCallback(
            if (link.isLinkEnabled) {
                "本地蓝牙模式已就绪（原声 SPP 帧协议；无服务器、无远控、无权限申请弹窗）"
            } else {
                "严格零权限模式：仅本地媒体按键监听，不连接耳机、不写配置"
            }
        )

        findViewById<Button>(R.id.selectDeviceButton).setOnClickListener { showBondedDevices() }
        findViewById<Button>(R.id.scanBleButton).setOnClickListener { link.scanBle(8000, statusCallback) }
        findViewById<Button>(R.id.writeKeyButton).setOnClickListener { writeKeyConfig() }
        findViewById<Button>(R.id.readKeyButton).setOnClickListener {
            statusView.text = "本机按键配置：\n${prefs.describeMappings()}"
        }
        findViewById<Button>(R.id.readDeviceKeysButton).setOnClickListener { readDeviceKeyTable() }
        findViewById<Button>(R.id.discoverBleButton).setOnClickListener { discoverBleServices() }
        findViewById<Button>(R.id.probeButton).setOnClickListener { probeMsgIds() }
        findViewById<Button>(R.id.clearResponseButton).setOnClickListener {
            responseView.text = ""
            rxBuffer = ByteArray(0)
        }
        localListenerCheck.setOnCheckedChangeListener { _, checked ->
            prefs.localListenerEnabled = checked
            if (checked) HeadsetButtonReceiver.register(this) else HeadsetButtonReceiver.unregister(this)
            statusCallback("本地媒体按键监听：${if (checked) "已开启" else "已关闭"}")
        }

        applyIntentAutomation()
    }

    private fun nextSeq(): Int {
        val current = seq
        seq = (seq + 1) and 0xFF
        return current
    }

    private fun appendResponse(data: ByteArray) {
        rxBuffer += data
        val (frames, rest) = YscocoSppProtocol.extractFrames(rxBuffer)
        rxBuffer = rest
        android.util.Log.i(LOG_TAG, "RX raw ${WuqiCliProtocol.hex(data)}")
        if (frames.isEmpty()) {
            appendLine("← (部分数据) ${WuqiCliProtocol.hex(data)}")
            return
        }
        for (frame in frames) {
            appendLine("← ${frame.describe()}")
            android.util.Log.i(LOG_TAG, "RX frame ${frame.describe()}")
            if (frame.cmd == YscocoSppProtocol.CMD_DATA) {
                val table = YscocoSppProtocol.parseKeyTable(frame.payload)
                if (table.isNotEmpty()) {
                    appendLine("   按键表：\n${YscocoSppProtocol.describeKeyTable(table).trimEnd()}")
                    statusCallback("已读取耳机按键表（${table.size} 项）")
                    for ((keyId, funcId) in table) {
                        android.util.Log.i(LOG_TAG, "KEYTABLE ${YscocoSppProtocol.keyLabel(keyId)} funcId=$funcId")
                    }
                }
            } else if (frame.cmd == YscocoSppProtocol.CMD_NOTIFY) {
                val battery = YscocoSppProtocol.parseBattery(frame.payload)
                if (battery != null) {
                    appendLine("   电量：左 ${battery.first}% / 右 ${battery.second}%")
                    android.util.Log.i(LOG_TAG, "BATTERY L=${battery.first} R=${battery.second}")
                }
            }
        }
    }

    private fun appendLine(line: String) {
        responseView.text = buildString {
            append(responseView.text)
            if (isNotEmpty()) append('\n')
            append(line)
        }
    }

    /**
     * 远程自动化入口（无需触屏，便于 adb 驱动）：
     *   adb shell am start -n com.yscoco.yssound.local/.MainActivity \
     *     --es auto_action read_keys --es spp_uuid 00001101-0000-1000-8000-00805F9B34FB
     * 支持的 auto_action：read_keys / discover / probe / write
     */
    private fun applyIntentAutomation() {
        val intent = intent ?: return
        intent.getStringExtra("spp_uuid")?.let { sppUuidEdit.setText(it) }
        intent.getStringExtra("service_uuid")?.let { bleServiceUuidEdit.setText(it) }
        intent.getStringExtra("write_uuid")?.let { bleCharUuidEdit.setText(it) }
        intent.getStringExtra("notify_uuid")?.let { bleNotifyUuidEdit.setText(it) }
        intent.getStringExtra("module_id")?.let { moduleIdEdit.setText(it) }
        intent.getStringExtra("msg_id")?.let { msgIdEdit.setText(it) }
        intent.getStringExtra("qcy_cmd")?.let { qcyCmdEdit.setText(it) }
        intent.getStringExtra("func_id")?.toIntOrNull()?.let {
            intentFuncId = it
            funcIdEdit.setText(it.toString())
        }
        intent.getStringExtra("payload_hex")?.let { payloadHexEdit.setText(it) }
        intent.getStringExtra("probe_range")?.let { probeRangeEdit.setText(it) }

        when (intent.getStringExtra("transport")?.lowercase()) {
            "ble" -> transportSpinner.setSelection(Transport.entries.indexOf(Transport.BLE))
            "spp" -> transportSpinner.setSelection(Transport.entries.indexOf(Transport.SPP))
        }
        when (intent.getStringExtra("protocol")?.lowercase()) {
            "yscoco" -> protocolSpinner.setSelection(ProtocolMode.entries.indexOf(ProtocolMode.YSCOCO_SPP))
            "wuqi_cli" -> protocolSpinner.setSelection(ProtocolMode.entries.indexOf(ProtocolMode.WUQI_CLI))
            "wuqi_pack" -> protocolSpinner.setSelection(ProtocolMode.entries.indexOf(ProtocolMode.WUQI_PACK))
            "qcy" -> protocolSpinner.setSelection(ProtocolMode.entries.indexOf(ProtocolMode.QCY_FRAME))
            "direct" -> protocolSpinner.setSelection(ProtocolMode.entries.indexOf(ProtocolMode.DIRECT_CHAR))
        }
        intent.getStringExtra("side")?.lowercase()?.let { value ->
            val index = EarSide.entries.indexOfFirst { it.name.lowercase() == value }
            if (index >= 0) sideSpinner.setSelection(index)
        }
        intent.getStringExtra("gesture")?.lowercase()?.let { value ->
            val index = Gesture.entries.indexOfFirst { it.name.lowercase() == value }
            if (index >= 0) gestureSpinner.setSelection(index)
        }

        when (intent.getStringExtra("auto_action")?.lowercase()) {
            "read_keys" -> window.decorView.postDelayed({ readDeviceKeyTable() }, 1200)
            "discover" -> window.decorView.postDelayed({ discoverBleServices() }, 1200)
            "probe" -> window.decorView.postDelayed({ probeMsgIds() }, 1200)
            "write" -> window.decorView.postDelayed({ writeKeyConfig() }, 1200)
        }
    }

    override fun onResume() {
        super.onResume()
        if (prefs.localListenerEnabled) HeadsetButtonReceiver.register(this)
        if (prefs.lastEvent.isNotBlank()) statusCallback(prefs.lastEvent)
    }

    override fun onDestroy() {
        if (prefs.localListenerEnabled) HeadsetButtonReceiver.unregister(this)
        super.onDestroy()
    }

    private fun setupSpinner(spinner: Spinner, labels: List<String>) {
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinner.adapter = adapter
    }

    private class SimpleItemSelected(private val onSelected: (Int) -> Unit) :
        android.widget.AdapterView.OnItemSelectedListener {
        override fun onItemSelected(
            parent: android.widget.AdapterView<*>?,
            view: android.view.View?,
            position: Int,
            id: Long
        ) = onSelected(position)

        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
    }

    private fun updateDeviceView() {
        val name = prefs.deviceName
        val address = prefs.deviceAddress
        deviceView.text = if (name != null && address != null) {
            "已选择耳机：$name [$address]"
        } else {
            "尚未选择耳机：请先点击「选择已配对耳机」"
        }
    }

    private fun showBondedDevices() {
        if (!link.isLinkEnabled) {
            statusCallback("严格零权限版本不支持蓝牙设备列表")
            return
        }
        val devices = link.bondedDevices()
        if (devices.isEmpty()) {
            statusCallback("未发现已配对设备，或系统蓝牙权限未授予。请先在系统设置中配对耳机。")
            return
        }
        val labels = devices.map { "${it.name ?: "未知设备"} [${it.address}]" as CharSequence }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择已配对耳机")
            .setItems(labels) { _, index ->
                val device = devices[index]
                prefs.deviceAddress = device.address
                prefs.deviceName = device.name ?: "未知设备"
                updateDeviceView()
                statusCallback("已选择 ${prefs.deviceName}\n${link.describeDevice(device)}")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun selectedDevice(): BluetoothDevice? {
        val address = prefs.deviceAddress ?: return null
        return link.bondedDevices().firstOrNull { it.address == address }
    }

    private fun discoverBleServices() {
        if (!link.isLinkEnabled) {
            statusCallback("严格零权限版本不支持读取 BLE 服务")
            return
        }
        val device = selectedDevice()
        if (device == null) {
            statusCallback("请先在系统蓝牙设置中配对耳机，并在本页选择该设备")
            return
        }
        statusCallback("正在连接并读取 BLE 服务，请保持耳机开机…")
        link.discoverBleServices(device, statusCallback)
    }

    private fun persistInputs() {
        prefs.transport = Transport.entries[transportSpinner.selectedItemPosition]
        prefs.protocolMode = ProtocolMode.entries[protocolSpinner.selectedItemPosition]
        prefs.sppUuid = sppUuidEdit.text.toString().trim()
        prefs.bleServiceUuid = bleServiceUuidEdit.text.toString().trim()
        prefs.bleCharacteristicUuid = bleCharUuidEdit.text.toString().trim()
        prefs.bleNotifyUuid = bleNotifyUuidEdit.text.toString().trim()
        prefs.moduleId = moduleIdEdit.text.toString().trim().toIntOrNull() ?: 0
        prefs.msgId = msgIdEdit.text.toString().trim().toIntOrNull() ?: 0
        prefs.qcyCmdId = qcyCmdEdit.text.toString().trim().toIntOrNull() ?: 0x2B
        prefs.customPayloadHex = payloadHexEdit.text.toString().trim()
    }

    private fun parseUuid(value: String): UUID? = runCatching { UUID.fromString(value) }.getOrNull()

    private fun sendFrame(packet: ByteArray, actionLabel: String) {
        val device = selectedDevice()
        if (device == null) {
            statusCallback("未找到已连接的耳机，请先在系统蓝牙设置中配对并选择设备")
            return
        }
        responseView.text = ""
        rxBuffer = ByteArray(0)
        appendLine("→ $actionLabel：${WuqiCliProtocol.hex(packet)}")
        android.util.Log.i(LOG_TAG, "TX $actionLabel ${WuqiCliProtocol.hex(packet)}")
        link.sendRaw(
            device = device,
            transport = prefs.transport,
            sppUuid = parseUuid(prefs.sppUuid),
            serviceUuid = parseUuid(prefs.bleServiceUuid),
            writeUuid = parseUuid(prefs.bleCharacteristicUuid),
            notifyUuid = parseUuid(prefs.bleNotifyUuid),
            packet = packet,
            onStatus = statusCallback,
            onResponse = responseCallback
        )
    }

    private fun readDeviceKeyTable() {
        persistInputs()
        if (!link.isLinkEnabled) {
            statusCallback("严格零权限版本不支持读取耳机按键表")
            return
        }
        val frame = YscocoSppProtocol.readKeyTable(nextSeq())
        statusCallback("读取耳机按键表（cmd=0x27 sub=0x05）…")
        sendFrame(frame, "读取按键表")
    }

    private fun writeKeyConfig() {
        persistInputs()
        val side = EarSide.entries[sideSpinner.selectedItemPosition]
        val gesture = Gesture.entries[gestureSpinner.selectedItemPosition]

        if (prefs.protocolMode == ProtocolMode.YSCOCO_SPP) {
            val keyId = gesture.yscocoKeyId(side)
            val funcId = intentFuncId ?: funcIdEdit.text.toString().trim().toIntOrNull() ?: 0
            val frame = YscocoSppProtocol.setKey(nextSeq(), keyId, funcId)
            statusCallback(
                "写入按键：${YscocoSppProtocol.keyLabel(keyId)} → " +
                    "${YscocoSppProtocol.funcLabel(funcId)}（keyId=$keyId, funcId=$funcId）"
            )
            sendFrame(frame, "设置按键")
            return
        }

        val action = KeyAction.entries[actionSpinner.selectedItemPosition]
        val mapping = KeyMapping(side, gesture, action)
        prefs.saveMapping(mapping)
        val custom = WuqiCliProtocol.parseHex(prefs.customPayloadHex)
        val payload = custom ?: mapping.payload()
        val packet = when (prefs.protocolMode) {
            ProtocolMode.WUQI_CLI -> WuqiCliProtocol.buildCliMessage(prefs.moduleId, prefs.msgId, payload)
            ProtocolMode.WUQI_PACK -> WuqiCliProtocol.buildPackMessage(payload)
            ProtocolMode.QCY_FRAME -> WuqiCliProtocol.buildQcyFrame(prefs.qcyCmdId, payload)
            ProtocolMode.DIRECT_CHAR -> payload
            ProtocolMode.YSCOCO_SPP -> YscocoSppProtocol.setKey(nextSeq(), gesture.yscocoKeyId(side), mapping.funcId())
        }
        statusCallback("已保存：${side.label}·${gesture.label} → ${action.label}（模式=${prefs.protocolMode.label}）")
        sendFrame(packet, "写入按键配置")
    }

    private fun probeMsgIds() {
        persistInputs()
        if (!link.isLinkEnabled) {
            statusCallback("严格零权限版本不支持探测")
            return
        }
        val device = selectedDevice()
        if (device == null) {
            statusCallback("请先选择已配对耳机")
            return
        }
        val range = probeRangeEdit.text.toString().trim()
        val parts = range.split("-")
        val from = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
        val to = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: from
        if (to < from) {
            statusCallback("探测范围格式应为 起始-结束，例如 0-63")
            return
        }
        responseView.text = ""
        statusCallback("开始探测 msgID $from..$to（moduleID=${prefs.moduleId}，${prefs.transport.label}）…")
        link.probeMsgIds(
            device = device,
            transport = prefs.transport,
            sppUuid = parseUuid(prefs.sppUuid),
            serviceUuid = parseUuid(prefs.bleServiceUuid),
            writeUuid = parseUuid(prefs.bleCharacteristicUuid),
            notifyUuid = parseUuid(prefs.bleNotifyUuid),
            moduleId = prefs.moduleId,
            from = from,
            to = to,
            onStatus = statusCallback,
            onResponse = { msgId, data ->
                val parsed = WuqiCliProtocol.parse(data)
                appendLine("msgID=$msgId ← ${parsed?.describe() ?: WuqiCliProtocol.hex(data)}")
            }
        )
    }

    companion object {
        private const val LOG_TAG = "EarAPP"
    }
}
