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
    private lateinit var sideSpinner: Spinner
    private lateinit var gestureSpinner: Spinner
    private lateinit var actionSpinner: Spinner
    private lateinit var transportSpinner: Spinner
    private lateinit var sppUuidEdit: EditText
    private lateinit var bleServiceUuidEdit: EditText
    private lateinit var bleCharUuidEdit: EditText
    private lateinit var localListenerCheck: CheckBox

    private val statusCallback: (String) -> Unit = { message -> statusView.text = "状态：$message" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = LocalPrefs(this)
        link = EarphoneLinkManager(this)

        statusView = findViewById(R.id.statusView)
        deviceView = findViewById(R.id.deviceView)
        sideSpinner = findViewById(R.id.sideSpinner)
        gestureSpinner = findViewById(R.id.gestureSpinner)
        actionSpinner = findViewById(R.id.actionSpinner)
        transportSpinner = findViewById(R.id.transportSpinner)
        sppUuidEdit = findViewById(R.id.sppUuidEdit)
        bleServiceUuidEdit = findViewById(R.id.bleServiceUuidEdit)
        bleCharUuidEdit = findViewById(R.id.bleCharUuidEdit)
        localListenerCheck = findViewById(R.id.localListenerCheck)

        setupSpinner(sideSpinner, EarSide.entries.map { it.label })
        setupSpinner(gestureSpinner, Gesture.entries.map { it.label })
        setupSpinner(actionSpinner, KeyAction.entries.map { it.label })
        setupSpinner(transportSpinner, Transport.entries.map { it.label })

        sppUuidEdit.setText(prefs.sppUuid)
        bleServiceUuidEdit.setText(prefs.bleServiceUuid)
        bleCharUuidEdit.setText(prefs.bleCharacteristicUuid)
        transportSpinner.setSelection(Transport.entries.indexOf(prefs.transport))
        localListenerCheck.isChecked = prefs.localListenerEnabled
        localListenerCheck.isEnabled = true

        updateDeviceView()
        statusCallback(
            if (link.isLinkEnabled) {
                "本地蓝牙模式已就绪（无服务器、无远控、无权限申请弹窗）"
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
        findViewById<Button>(R.id.discoverBleButton).setOnClickListener { discoverBleServices() }
        localListenerCheck.setOnCheckedChangeListener { _, checked ->
            prefs.localListenerEnabled = checked
            if (checked) HeadsetButtonReceiver.register(this) else HeadsetButtonReceiver.unregister(this)
            statusCallback("本地媒体按键监听：${if (checked) "已开启" else "已关闭"}")
        }
    }

    override fun onResume() {
        super.onResume()
        if (prefs.localListenerEnabled) HeadsetButtonReceiver.register(this)
        if (prefs.lastEvent.isNotBlank()) {
            statusCallback(prefs.lastEvent)
        }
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
                statusCallback("已选择 ${prefs.deviceName}；现在可写入按键配置\n${link.describeDevice(device)}")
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

    private fun writeKeyConfig() {
        val side = EarSide.entries[sideSpinner.selectedItemPosition]
        val gesture = Gesture.entries[gestureSpinner.selectedItemPosition]
        val action = KeyAction.entries[actionSpinner.selectedItemPosition]
        val transport = Transport.entries[transportSpinner.selectedItemPosition]
        val mapping = KeyMapping(side, gesture, action)

        prefs.saveMapping(mapping)
        prefs.transport = transport
        prefs.sppUuid = sppUuidEdit.text.toString().trim()
        prefs.bleServiceUuid = bleServiceUuidEdit.text.toString().trim()
        prefs.bleCharacteristicUuid = bleCharUuidEdit.text.toString().trim()

        val packet = KeyMapping.buildPacket(side, gesture, action)
        statusCallback("已保存本地映射：${side.label}·${gesture.label} → ${action.label}；帧=${packet.joinToString(" ") { "%02X".format(it) }}")

        val device = selectedDevice()
        if (device == null) {
            statusCallback("未找到已连接的耳机，请先在系统蓝牙设置中配对并选择设备")
            return
        }

        when (transport) {
            Transport.SPP -> {
                val uuid = runCatching { UUID.fromString(prefs.sppUuid) }.getOrNull()
                if (uuid == null) {
                    statusCallback("SPP UUID 格式不正确")
                    return
                }
                link.writeKeyViaSpp(device, uuid, packet, statusCallback)
            }

            Transport.BLE -> {
                val serviceUuid = runCatching { UUID.fromString(prefs.bleServiceUuid) }.getOrNull()
                val charUuid = runCatching { UUID.fromString(prefs.bleCharacteristicUuid) }.getOrNull()
                if (serviceUuid == null || charUuid == null) {
                    statusCallback("BLE Service / Characteristic UUID 格式不正确")
                    return
                }
                link.writeKeyViaBle(device, serviceUuid, charUuid, packet, statusCallback)
            }
        }
    }
}
