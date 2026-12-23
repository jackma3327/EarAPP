package com.yscoco.yssound.local

import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.util.UUID

/**
 * 主界面。
 *
 * 信息层次（自上而下）：
 *   标题 + 连接状态 → 状态条 → 耳机卡片 → 按键配置卡片（主要操作）
 *   → 耳机当前配置总览（快捷入口）→ 高级与调试（默认收起）→ 通信日志 → 设置
 *
 * 设计规范：卡片 16dp 圆角 / 1dp 描边；按钮 12dp 圆角、最小高度 44dp（主操作 48dp）；
 * 间距 8/12/16dp；字号 20/16/14/12sp；主色 #1B6EF3。
 */
class MainActivity : Activity() {

    private lateinit var prefs: LocalPrefs
    private lateinit var link: EarphoneLinkManager

    private lateinit var statusView: TextView
    private lateinit var connectionBadge: TextView
    private lateinit var deviceView: TextView
    private lateinit var batteryView: TextView
    private lateinit var responseView: TextView
    private lateinit var sideSelector: SegmentedSelector
    private lateinit var gestureSelector: SegmentedSelector
    private lateinit var knownActionSpinner: Spinner
    private lateinit var keyCurrentView: TextView
    private lateinit var verifyView: TextView
    private lateinit var actionRefView: TextView
    private lateinit var keyOverviewContainer: LinearLayout
    private lateinit var advancedPanel: LinearLayout
    private lateinit var advancedToggleLabel: TextView
    private lateinit var advancedSummary: TextView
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
    private lateinit var querySubIdEdit: EditText
    private lateinit var localListenerCheck: CheckBox
    private lateinit var grantPermissionButton: Button
    private lateinit var writeKeyButton: Button
    private lateinit var readDeviceKeysButton: Button

    private var rxBuffer = ByteArray(0)
    private var seq = 0
    private var permissionDialog: AlertDialog? = null
    private var pendingAction: (() -> Unit)? = null
    private var pendingVerifyKeyId: Int? = null
    private var pendingVerifyFuncId: Int? = null
    private var pendingVerifyAt: Long = 0L
    private var lastKeyTable: Map<Int, Int> = emptyMap()
    private var advancedExpanded = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var operationInFlight = false

    private enum class Level { INFO, SUCCESS, WARNING, ERROR }

    private val knownFuncIds = YscocoSppProtocol.KNOWN_FUNC_LABELS.keys.toList()

    private val responseCallback: (ByteArray) -> Unit = { data -> appendResponse(data) }

    private val statusCallback: (String) -> Unit = { message -> setStatus(message, Level.INFO) }

    // ------------------------------------------------------------------ 生命周期

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = LocalPrefs(this)
        link = EarphoneLinkManager(this)

        statusView = findViewById(R.id.statusView)
        connectionBadge = findViewById(R.id.connectionBadge)
        deviceView = findViewById(R.id.deviceView)
        batteryView = findViewById(R.id.batteryView)
        responseView = findViewById(R.id.responseView)
        sideSelector = findViewById(R.id.sideSelector)
        gestureSelector = findViewById(R.id.gestureSelector)
        knownActionSpinner = findViewById(R.id.knownActionSpinner)
        keyCurrentView = findViewById(R.id.keyCurrentView)
        verifyView = findViewById(R.id.verifyView)
        actionRefView = findViewById(R.id.actionRefView)
        keyOverviewContainer = findViewById(R.id.keyOverviewContainer)
        advancedPanel = findViewById(R.id.advancedPanel)
        advancedToggleLabel = findViewById(R.id.advancedToggleLabel)
        advancedSummary = findViewById(R.id.advancedSummary)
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
        querySubIdEdit = findViewById(R.id.querySubIdEdit)
        localListenerCheck = findViewById(R.id.localListenerCheck)
        grantPermissionButton = findViewById(R.id.grantPermissionButton)
        writeKeyButton = findViewById(R.id.writeKeyButton)
        readDeviceKeysButton = findViewById(R.id.readDeviceKeysButton)

        sideSelector.setOptions(EarSide.entries.map { it.label })
        gestureSelector.setOptions(Gesture.entries.map { it.label })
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
        funcIdEdit.setText(knownFuncIds.first().toString())
        payloadHexEdit.setText(prefs.customPayloadHex)
        probeRangeEdit.setText("0-63")
        querySubIdEdit.setText("5")
        transportSpinner.setSelection(Transport.entries.indexOf(prefs.transport))
        protocolSpinner.setSelection(ProtocolMode.entries.indexOf(prefs.protocolMode))
        localListenerCheck.isChecked = prefs.localListenerEnabled

        knownActionSpinner.onItemSelectedListener = SimpleItemSelected { index ->
            funcIdEdit.setText(knownFuncIds[index].toString())
        }
        sideSelector.onSelected = { updateKeyCurrentView() }
        gestureSelector.onSelected = { updateKeyCurrentView() }

        actionRefView.text = buildString {
            append("可选动作（已真机标定，顺序同原版滚轮）：")
            append(
                YscocoSppProtocol.SUPPORTED_ACTIONS.joinToString("、") { "${it.second}(${it.first})" }
            )
            append("\n原版 App 另有 ")
            append(YscocoSppProtocol.ORIGINAL_ACTIONS.size - YscocoSppProtocol.SUPPORTED_ACTIONS.size)
            append(" 项本机型不支持：")
            append(
                YscocoSppProtocol.ORIGINAL_ACTIONS
                    .drop(YscocoSppProtocol.SUPPORTED_ACTIONS.size)
                    .joinToString("、")
            )
        }

        bindActions()
        updateDeviceView()
        updateConnectionBadge()
        updateKeyCurrentView()
        rebuildOverview()
        updateAdvancedSummary()

        setStatus(
            if (link.isLinkEnabled) {
                "本地蓝牙模式已就绪：先「选择已配对耳机」，再配置按键并「写入耳机」"
            } else {
                "严格零权限模式：仅本地媒体按键监听，不连接耳机、不写配置"
            },
            Level.INFO
        )

        if (link.isLinkEnabled && BluetoothPermissions.missing(this).isNotEmpty()) {
            window.decorView.postDelayed({ requestBluetoothPermissions() }, 400)
        }

        applyIntentAutomation()
    }

    private fun bindActions() {
        findViewById<Button>(R.id.selectDeviceButton).setOnClickListener {
            ensureReadyThen { showBondedDevices() }
        }
        findViewById<Button>(R.id.scanBleButton).setOnClickListener {
            ensureReadyThen { link.scanBle(8000, statusCallback) }
        }
        writeKeyButton.setOnClickListener { confirmAndWrite() }
        readDeviceKeysButton.setOnClickListener { ensureReadyThen { readDeviceKeyTable() } }
        findViewById<Button>(R.id.refreshKeysButton).setOnClickListener {
            ensureReadyThen { readDeviceKeyTable() }
        }
        findViewById<Button>(R.id.discoverBleButton).setOnClickListener {
            ensureReadyThen { discoverBleServices() }
        }
        findViewById<Button>(R.id.probeButton).setOnClickListener {
            ensureReadyThen { probeMsgIds() }
        }
        findViewById<Button>(R.id.queryButton).setOnClickListener {
            val subId = querySubIdEdit.text.toString().trim().toIntOrNull() ?: 0
            ensureReadyThen { querySubId(subId) }
        }
        findViewById<Button>(R.id.editAdvancedButton).setOnClickListener { showAdvancedEditor() }
        findViewById<View>(R.id.advancedToggle).setOnClickListener { toggleAdvanced() }

        findViewById<Button>(R.id.copyLogButton).setOnClickListener { copyLog() }
        findViewById<Button>(R.id.clearResponseButton).setOnClickListener {
            responseView.text = getString(R.string.log_empty)
            rxBuffer = ByteArray(0)
            toast(getString(R.string.toast_cleared))
        }
        findViewById<Button>(R.id.readKeyButton).setOnClickListener { showLocalRecords() }
        grantPermissionButton.setOnClickListener { requestBluetoothPermissions() }

        localListenerCheck.setOnCheckedChangeListener { _, checked ->
            prefs.localListenerEnabled = checked
            if (checked) HeadsetButtonReceiver.register(this) else HeadsetButtonReceiver.unregister(this)
            setStatus("本地媒体按键监听：${if (checked) "已开启" else "已关闭"}", Level.INFO)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        android.util.Log.i(LOG_TAG, "onNewIntent auto_action=${intent?.getStringExtra("auto_action")}")
        if (intent != null) {
            setIntent(intent)
            applyIntentAutomation()
        }
    }

    override fun onResume() {
        super.onResume()
        if (prefs.localListenerEnabled) HeadsetButtonReceiver.register(this)
        updateConnectionBadge()
    }

    override fun onDestroy() {
        if (prefs.localListenerEnabled) HeadsetButtonReceiver.unregister(this)
        super.onDestroy()
    }

    // ------------------------------------------------------------------ 视觉状态

    private fun setStatus(message: String, level: Level) {
        statusView.text = message
        val (bg, color) = when (level) {
            Level.INFO -> R.drawable.bg_status_info to R.color.info
            Level.SUCCESS -> R.drawable.bg_status_success to R.color.success
            Level.WARNING -> R.drawable.bg_status_warning to R.color.warning
            Level.ERROR -> R.drawable.bg_status_error to R.color.error
        }
        statusView.setBackgroundResource(bg)
        statusView.setTextColor(resources.getColor(color))
    }

    private fun showVerify(message: String, level: Level) {
        verifyView.visibility = View.VISIBLE
        verifyView.text = message
        val (bg, color) = when (level) {
            Level.INFO -> R.drawable.bg_status_info to R.color.info
            Level.SUCCESS -> R.drawable.bg_status_success to R.color.success
            Level.WARNING -> R.drawable.bg_status_warning to R.color.warning
            Level.ERROR -> R.drawable.bg_status_error to R.color.error
        }
        verifyView.setBackgroundResource(bg)
        verifyView.setTextColor(resources.getColor(color))
    }

    private fun updateConnectionBadge() {
        val connected = prefs.deviceAddress != null
        val text = when {
            !link.isLinkEnabled -> getString(R.string.badge_disconnected)
            !link.isBluetoothOn() -> getString(R.string.badge_bt_off)
            connected -> getString(R.string.badge_connected)
            else -> getString(R.string.badge_disconnected)
        }
        connectionBadge.text = text
        connectionBadge.setBackgroundResource(
            if (connected && link.isBluetoothOn()) R.drawable.bg_badge_ok else R.drawable.bg_badge_off
        )
        connectionBadge.setTextColor(
            resources.getColor(
                if (connected && link.isBluetoothOn()) R.color.success else R.color.text_tertiary
            )
        )
    }

    private var busyToken = 0

    /**
     * 处理中状态。
     * 置位时附带 8 秒安全超时：无论链路/协议发生什么，按钮都不会永久停在「处理中」。
     */
    private fun setBusy(busy: Boolean) {
        busyToken++
        if (busy) {
            val token = busyToken
            writeKeyButton.isEnabled = false
            readDeviceKeysButton.isEnabled = false
            writeKeyButton.text = "处理中…"
            window.decorView.postDelayed({
                if (token == busyToken) {
                    writeKeyButton.isEnabled = true
                    readDeviceKeysButton.isEnabled = true
                    writeKeyButton.text = getString(R.string.btn_write_key)
                    setStatus("操作超时未收到耳机应答，已恢复可操作状态", Level.WARNING)
                }
            }, 8000)
        } else {
            writeKeyButton.isEnabled = true
            readDeviceKeysButton.isEnabled = true
            writeKeyButton.text = getString(R.string.btn_write_key)
            operationInFlight = false
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = TypedValue
        .applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics)
        .toInt()

    // ------------------------------------------------------------------ 权限

    private fun ensureReadyThen(action: () -> Unit) {
        if (!link.isLinkEnabled) {
            action()
            return
        }
        requestBluetoothPermissions {
            if (!link.isBluetoothOn()) {
                setStatus("蓝牙未开启，无法连接耳机", Level.WARNING)
                AlertDialog.Builder(this)
                    .setTitle("蓝牙未开启")
                    .setMessage("需要开启系统蓝牙，才能连接耳机并修改按键配置。")
                    .setPositiveButton("开启蓝牙") { _, _ ->
                        runCatching { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                    }
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show()
                return@requestBluetoothPermissions
            }
            action()
        }
    }

    private fun requestBluetoothPermissions(onGranted: (() -> Unit)? = null) {
        if (!link.isLinkEnabled) {
            setStatus("严格零权限版本不申请任何权限", Level.INFO)
            onGranted?.invoke()
            return
        }
        val missing = BluetoothPermissions.missing(this)
        if (missing.isEmpty()) {
            onGranted?.invoke()
            return
        }
        pendingAction = onGranted
        if (permissionDialog?.isShowing == true) return

        val detail = missing.joinToString("\n") { "· ${BluetoothPermissions.label(it)}" }
        permissionDialog = AlertDialog.Builder(this)
            .setTitle("需要蓝牙 / 附近设备权限")
            .setMessage(
                "为了连接耳机并修改按键配置，本应用需要以下权限：\n\n$detail\n\n" +
                    "这些权限只用于本机蓝牙通信；本应用没有网络权限，不会联网上传任何数据。"
            )
            .setPositiveButton("去授权") { _, _ ->
                requestPermissions(missing.toTypedArray(), REQ_BLUETOOTH_PERMISSIONS)
            }
            .setNegativeButton("暂不") { _, _ ->
                pendingAction = null
                setStatus("未授予蓝牙权限：无法连接耳机，也无法写入按键配置", Level.WARNING)
            }
            .setCancelable(false)
            .create()
        permissionDialog?.show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_BLUETOOTH_PERMISSIONS) return

        val denied = permissions.filterIndexed { index, _ ->
            grantResults.getOrNull(index) != PackageManager.PERMISSION_GRANTED
        }
        val action = pendingAction
        pendingAction = null

        if (denied.isEmpty()) {
            setStatus("蓝牙 / 附近设备权限已授予，可以连接耳机", Level.SUCCESS)
            updateConnectionBadge()
            action?.invoke()
            return
        }

        setStatus(
            "权限被拒绝：${denied.joinToString("、") { BluetoothPermissions.label(it) }}；" +
                "耳机连接与按键写入将无法使用",
            Level.ERROR
        )
        if (denied.any { !shouldShowRequestPermissionRationale(it) }) {
            AlertDialog.Builder(this)
                .setTitle("权限已被永久拒绝")
                .setMessage(
                    "请到「系统设置 → 应用 → 原声·本地版 → 权限」中，" +
                        "手动开启「附近的设备」（Android 11 及以下为「位置信息」）。"
                )
                .setPositiveButton("打开设置") { _, _ -> openAppSettings() }
                .setNegativeButton(R.string.btn_cancel, null)
                .show()
        }
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        }
    }

    // ------------------------------------------------------------------ 设备

    private fun updateDeviceView() {
        val name = prefs.deviceName
        val address = prefs.deviceAddress
        deviceView.text = if (name != null && address != null) {
            getString(R.string.device_selected, name, address)
        } else {
            getString(R.string.device_none)
        }
    }

    private fun showBondedDevices() {
        if (!link.isLinkEnabled) {
            setStatus("严格零权限版本不支持蓝牙设备列表", Level.WARNING)
            return
        }
        val devices = link.bondedDevices()
        if (devices.isEmpty()) {
            setStatus("未发现已配对设备，请先在系统蓝牙设置中配对耳机", Level.WARNING)
            return
        }
        val labels = devices.map { "${it.name ?: "未知设备"}  ·  ${it.address}" as CharSequence }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择已配对耳机")
            .setItems(labels) { _, index ->
                val device = devices[index]
                prefs.deviceAddress = device.address
                prefs.deviceName = device.name ?: "未知设备"
                updateDeviceView()
                updateConnectionBadge()
                setStatus("已选择 ${prefs.deviceName}，可读取按键表或直接写入", Level.SUCCESS)
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun selectedDevice(): BluetoothDevice? {
        val address = prefs.deviceAddress ?: return null
        return link.bondedDevices().firstOrNull { it.address == address }
    }

    // ------------------------------------------------------------------ 按键总览

    private fun rebuildOverview() {
        keyOverviewContainer.removeAllViews()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        for (side in EarSide.entries) {
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (side == EarSide.RIGHT) marginStart = dp(8)
                }
            }
            column.addView(overviewHeader(side))
            for (gesture in Gesture.entries) {
                column.addView(overviewItem(side, gesture))
            }
            row.addView(column)
        }
        keyOverviewContainer.addView(row)
    }

    private fun overviewHeader(side: EarSide): TextView = TextView(this).apply {
        text = side.label
        setTextColor(resources.getColor(R.color.text_tertiary))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setPadding(dp(2), 0, 0, dp(6))
    }

    private fun overviewItem(side: EarSide, gesture: Gesture): View {
        val keyId = gesture.yscocoKeyId(side)
        val funcId = lastKeyTable[keyId]
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setBackgroundResource(R.drawable.bg_key_item)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { showKeyDetail(side, gesture) }
        }
        container.addView(TextView(this).apply {
            text = gesture.label
            setTextColor(resources.getColor(R.color.text_tertiary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        container.addView(TextView(this).apply {
            text = if (funcId == null) "未读取" else YscocoSppProtocol.funcLabel(funcId)
            setTextColor(resources.getColor(R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(2), 0, 0)
        })
        return container
    }

    private fun updateKeyCurrentView() {
        val side = EarSide.entries[sideSelector.selectedIndex]
        val gesture = Gesture.entries[gestureSelector.selectedIndex]
        val keyId = gesture.yscocoKeyId(side)
        val funcId = lastKeyTable[keyId]
        keyCurrentView.text = if (funcId == null) {
            getString(R.string.key_current_unknown)
        } else {
            getString(R.string.key_current_format, YscocoSppProtocol.funcLabel(funcId), funcId)
        }
    }

    /** 详情弹窗：展示该手势当前配置，并可直接选择新动作。 */
    private fun showKeyDetail(side: EarSide, gesture: Gesture) {
        val keyId = gesture.yscocoKeyId(side)
        val current = lastKeyTable[keyId]
        val message = getString(
            R.string.detail_body,
            keyId,
            current?.let { YscocoSppProtocol.funcLabel(it) } ?: getString(R.string.confirm_write_unknown),
            current ?: -1
        )
        val labels = YscocoSppProtocol.SUPPORTED_ACTIONS
            .map { it.second as CharSequence }
            .toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("${side.label} · ${gesture.label}")
            .setMessage(message)
            .setItems(labels) { _, index ->
                sideSelector.setSelection(EarSide.entries.indexOf(side))
                gestureSelector.setSelection(Gesture.entries.indexOf(gesture))
                knownActionSpinner.setSelection(index)
                funcIdEdit.setText(YscocoSppProtocol.SUPPORTED_ACTIONS[index].first.toString())
                confirmAndWrite()
            }
            .setNegativeButton(R.string.btn_close, null)
            .show()
    }

    /** 确认弹窗：写入前核对目标与当前值，避免误改。 */
    private fun confirmAndWrite() {
        val side = EarSide.entries[sideSelector.selectedIndex]
        val gesture = Gesture.entries[gestureSelector.selectedIndex]
        val keyId = gesture.yscocoKeyId(side)
        val funcId = funcIdEdit.text.toString().trim().toIntOrNull()
        if (funcId == null) {
            AlertDialog.Builder(this)
                .setTitle("funcId 无效")
                .setMessage("请在动作下拉框中选择一个动作，或填写 0~255 的数字。")
                .setPositiveButton(R.string.btn_close, null)
                .show()
            return
        }
        val current = lastKeyTable[keyId]
        val message = getString(
            R.string.confirm_write_message,
            "${side.label}·${gesture.label}",
            YscocoSppProtocol.funcLabel(funcId),
            current?.let { "${YscocoSppProtocol.funcLabel(it)}（funcId=$it）" }
                ?: getString(R.string.confirm_write_unknown)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.confirm_write_title)
            .setMessage(message)
            .setPositiveButton(R.string.btn_confirm) { _, _ ->
                ensureReadyThen { writeKeyConfig(funcId) }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showLocalRecords() {
        AlertDialog.Builder(this)
            .setTitle("本机已保存的写入记录")
            .setMessage(prefs.describeMappings())
            .setPositiveButton(R.string.btn_close, null)
            .show()
    }

    // ------------------------------------------------------------------ 高级

    private fun toggleAdvanced() {
        advancedExpanded = !advancedExpanded
        advancedPanel.visibility = if (advancedExpanded) View.VISIBLE else View.GONE
        advancedToggleLabel.text = getString(
            if (advancedExpanded) R.string.advanced_collapse else R.string.advanced_expand
        )
    }

    private fun updateAdvancedSummary() {
        advancedSummary.text = buildString {
            append("SPP UUID：").append(sppUuidEdit.text).append('\n')
            append("协议：").append(ProtocolMode.entries[protocolSpinner.selectedItemPosition].label).append('\n')
            append("通信：").append(Transport.entries[transportSpinner.selectedItemPosition].label)
        }
    }

    /** 表单编辑弹窗：统一编辑通道/协议参数，带格式校验。 */
    private fun showAdvancedEditor() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val scroll = ScrollView(this).apply { addView(container) }

        fun field(label: String, value: String, numeric: Boolean): EditText {
            container.addView(TextView(this).apply {
                text = label
                setTextColor(resources.getColor(R.color.text_tertiary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(12), 0, dp(4))
            })
            return EditText(this).apply {
                setText(value)
                inputType = if (numeric) android.text.InputType.TYPE_CLASS_NUMBER
                else android.text.InputType.TYPE_CLASS_TEXT
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setBackgroundResource(R.drawable.bg_subtle_panel)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                container.addView(this)
            }
        }

        val spp = field(getString(R.string.label_spp_uuid), sppUuidEdit.text.toString(), false)
        val svc = field(getString(R.string.label_ble_service_uuid), bleServiceUuidEdit.text.toString(), false)
        val chr = field(getString(R.string.label_ble_char_uuid), bleCharUuidEdit.text.toString(), false)
        val ntf = field(getString(R.string.label_ble_notify_uuid), bleNotifyUuidEdit.text.toString(), false)
        val mod = field("moduleID", moduleIdEdit.text.toString(), true)
        val msg = field("msgID", msgIdEdit.text.toString(), true)
        val qcy = field("QCY cmd", qcyCmdEdit.text.toString(), true)
        val hex = field(getString(R.string.label_payload_hex), payloadHexEdit.text.toString(), false)
        val range = field("探测范围（如 0-63）", probeRangeEdit.text.toString(), false)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.dialog_advanced_title)
            .setView(scroll)
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(R.string.btn_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val error = validateAdvanced(listOf(spp, svc, chr, ntf, mod, msg, qcy, hex, range))
                if (error != null) {
                    AlertDialog.Builder(this)
                        .setTitle("参数格式有误")
                        .setMessage(error)
                        .setPositiveButton(R.string.btn_close, null)
                        .show()
                    return@setOnClickListener
                }
                sppUuidEdit.setText(spp.text.toString().trim())
                bleServiceUuidEdit.setText(svc.text.toString().trim())
                bleCharUuidEdit.setText(chr.text.toString().trim())
                bleNotifyUuidEdit.setText(ntf.text.toString().trim())
                moduleIdEdit.setText(mod.text.toString().trim())
                msgIdEdit.setText(msg.text.toString().trim())
                qcyCmdEdit.setText(qcy.text.toString().trim())
                payloadHexEdit.setText(hex.text.toString().trim())
                probeRangeEdit.setText(range.text.toString().trim())
                persistInputs()
                updateAdvancedSummary()
                setStatus("通道与协议参数已保存", Level.SUCCESS)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun validateAdvanced(fields: List<EditText>): String? {
        val uuidFields = listOf(
            "SPP UUID" to fields[0],
            "BLE Service UUID" to fields[1],
            "BLE 写入特征 UUID" to fields[2],
            "BLE 通知特征 UUID" to fields[3]
        )
        for ((name, edit) in uuidFields) {
            val value = edit.text.toString().trim()
            if (value.isEmpty()) return "$name 不能为空"
            if (runCatching { UUID.fromString(value) }.isFailure) return "$name 格式不正确：$value"
        }
        val numberFields = listOf(
            "moduleID" to fields[4],
            "msgID" to fields[5],
            "QCY cmd" to fields[6]
        )
        for ((name, edit) in numberFields) {
            if (edit.text.toString().trim().toIntOrNull() == null) return "$name 必须是整数"
        }
        val hexValue = fields[7].text.toString().trim()
        if (hexValue.isNotEmpty()) {
            if (hexValue.length % 2 != 0) return "自定义负载必须是偶数个十六进制字符"
            if (!hexValue.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                return "自定义负载只能包含 0-9 与 a-f"
            }
        }
        val rangeValue = fields[8].text.toString().trim()
        if (rangeValue.isNotEmpty()) {
            val parts = rangeValue.split("-")
            val from = parts.getOrNull(0)?.trim()?.toIntOrNull()
            val to = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: from
            if (from == null || to == null || to < from) {
                return "探测范围格式应为 起始-结束，例如 0-63"
            }
        }
        return null
    }

    // ------------------------------------------------------------------ 日志

    private fun copyLog() {
        val text = responseView.text?.toString().orEmpty()
        if (text.isBlank() || text == getString(R.string.log_empty)) {
            toast(getString(R.string.toast_log_empty))
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("EarAPP", text))
        toast(getString(R.string.toast_copied))
    }

    private fun appendLine(line: String) {
        val current = responseView.text?.toString().orEmpty()
        val prefix = if (current.isBlank() || current == getString(R.string.log_empty)) "" else "$current\n"
        responseView.text = prefix + line
    }

    // ------------------------------------------------------------------ 通信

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
            when (frame.cmd) {
                YscocoSppProtocol.CMD_DATA -> {
                    val table = YscocoSppProtocol.parseKeyTable(frame.payload)
                    if (table.isNotEmpty()) {
                        lastKeyTable = table
                        for ((keyId, funcId) in table) {
                            android.util.Log.i(
                                LOG_TAG,
                                "KEYTABLE ${YscocoSppProtocol.keyLabel(keyId)} funcId=$funcId"
                            )
                        }
                        rebuildOverview()
                        updateKeyCurrentView()
                        reportVerifyResult(table)
                    }
                }

                YscocoSppProtocol.CMD_SET_KEY -> {
                    setStatus("耳机已应答写入，正在读回校验…", Level.INFO)
                    if (pendingVerifyKeyId != null) {
                        window.decorView.postDelayed({ readDeviceKeyTable() }, 700)
                    }
                }

                YscocoSppProtocol.CMD_NOTIFY -> {
                    val battery = YscocoSppProtocol.parseBattery(frame.payload)
                    if (battery != null) {
                        batteryView.visibility = View.VISIBLE
                        batteryView.text = getString(R.string.battery_format, battery.first, battery.second)
                        appendLine("   电量：左 ${battery.first}% / 右 ${battery.second}%")
                        android.util.Log.i(LOG_TAG, "BATTERY L=${battery.first} R=${battery.second}")
                    }
                }
            }
        }
    }

    /** 写入后自动读回校验，明确告诉用户是否真的生效。 */
    private fun reportVerifyResult(table: Map<Int, Int>) {
        val keyId = pendingVerifyKeyId
        val expected = pendingVerifyFuncId
        val fresh = System.currentTimeMillis() - pendingVerifyAt < 8000
        pendingVerifyKeyId = null
        pendingVerifyFuncId = null
        setBusy(false)

        if (keyId == null || expected == null || !fresh) {
            setStatus("已读取耳机按键表（${table.size} 项）", Level.SUCCESS)
            showVerify("已同步耳机当前配置", Level.INFO)
            return
        }
        val actual = table[keyId]
        if (actual == expected) {
            setStatus(
                getString(
                    R.string.verify_ok,
                    YscocoSppProtocol.keyLabel(keyId),
                    YscocoSppProtocol.funcLabel(expected),
                    expected
                ),
                Level.SUCCESS
            )
            showVerify(
                getString(
                    R.string.verify_ok,
                    YscocoSppProtocol.keyLabel(keyId),
                    YscocoSppProtocol.funcLabel(expected),
                    expected
                ),
                Level.SUCCESS
            )
        } else {
            val actualText = actual?.let { "${YscocoSppProtocol.funcLabel(it)}（funcId=$it）" } ?: "未读取到"
            val failText = getString(
                R.string.verify_fail,
                YscocoSppProtocol.keyLabel(keyId),
                expected,
                actualText
            )
            setStatus(failText, Level.ERROR)
            showVerify(failText, Level.ERROR)
        }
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
            setStatus("尚未选择耳机，请先点击「选择已配对耳机」", Level.WARNING)
            setBusy(false)
            return
        }
        responseView.text = ""
        rxBuffer = ByteArray(0)
        appendLine("→ $actionLabel：${WuqiCliProtocol.hex(packet)}")
        android.util.Log.i(LOG_TAG, "TX $actionLabel ${WuqiCliProtocol.hex(packet)}")
        // 只有查询类帧（cmd 0x27）允许无应答补发，写入类帧绝不重复发送
        val isQuery = packet.size > 1 && (packet[1].toInt() and 0xFF) == YscocoSppProtocol.CMD_DATA
        link.sendRaw(
            device = device,
            transport = prefs.transport,
            sppUuid = parseUuid(prefs.sppUuid),
            serviceUuid = parseUuid(prefs.bleServiceUuid),
            writeUuid = parseUuid(prefs.bleCharacteristicUuid),
            notifyUuid = parseUuid(prefs.bleNotifyUuid),
            packet = packet,
            onStatus = { message ->
                when {
                    message.contains("失败") || message.contains("异常") || message.contains("未授予") ->
                        setStatus(message, Level.ERROR)
                    message.contains("未收到应答") -> setStatus(message, Level.WARNING)
                    else -> setStatus(message, Level.INFO)
                }
            },
            onResponse = responseCallback,
            retryOnSilence = isQuery,
            onDone = { setBusy(false) }
        )
    }

    private fun readDeviceKeyTable() {
        persistInputs()
        if (!link.isLinkEnabled) {
            setStatus("严格零权限版本不支持读取耳机按键表", Level.WARNING)
            return
        }
        setBusy(true)
        val frame = YscocoSppProtocol.readKeyTable(nextSeq())
        setStatus("正在读取耳机按键表…", Level.INFO)
        sendFrame(frame, "读取按键表")
    }

    private fun querySubId(subId: Int) {
        persistInputs()
        if (!link.isLinkEnabled) {
            setStatus("严格零权限版本不支持查询", Level.WARNING)
            return
        }
        val frame = YscocoSppProtocol.query(nextSeq(), subId)
        setStatus("查询 subId=0x%02X …".format(subId and 0xFF), Level.INFO)
        sendFrame(frame, "查询 subId=0x%02X".format(subId and 0xFF))
    }

    private fun discoverBleServices() {
        if (!link.isLinkEnabled) {
            setStatus("严格零权限版本不支持读取 BLE 服务", Level.WARNING)
            return
        }
        val device = selectedDevice()
        if (device == null) {
            setStatus("请先选择已配对耳机", Level.WARNING)
            return
        }
        setStatus("正在连接并读取 BLE 服务，请保持耳机开机…", Level.INFO)
        link.discoverBleServices(device, statusCallback)
    }

    /**
     * 写入按键配置。
     * [funcIdOverride] 由确认弹窗或 adb 自动化一次性传入，不会残留到后续操作。
     */
    private fun writeKeyConfig(funcIdOverride: Int? = null) {
        persistInputs()
        val side = EarSide.entries[sideSelector.selectedIndex]
        val gesture = Gesture.entries[gestureSelector.selectedIndex]
        val funcId = funcIdOverride
            ?: funcIdEdit.text.toString().trim().toIntOrNull()
            ?: 0
        val label = YscocoSppProtocol.funcLabel(funcId)

        if (prefs.protocolMode == ProtocolMode.YSCOCO_SPP) {
            val keyId = gesture.yscocoKeyId(side)
            prefs.saveYscocoFuncId(side, gesture, funcId)
            pendingVerifyKeyId = keyId
            pendingVerifyFuncId = funcId
            pendingVerifyAt = System.currentTimeMillis()
            setBusy(true)
            val frame = YscocoSppProtocol.setKey(nextSeq(), keyId, funcId)
            setStatus("正在写入：${YscocoSppProtocol.keyLabel(keyId)} → $label …", Level.INFO)
            sendFrame(frame, "设置按键")
            return
        }

        val custom = WuqiCliProtocol.parseHex(prefs.customPayloadHex)
        val payload = custom ?: byteArrayOf(gesture.keyId(side).toByte(), funcId.toByte())
        val packet = when (prefs.protocolMode) {
            ProtocolMode.WUQI_CLI -> WuqiCliProtocol.buildCliMessage(prefs.moduleId, prefs.msgId, payload)
            ProtocolMode.WUQI_PACK -> WuqiCliProtocol.buildPackMessage(payload)
            ProtocolMode.QCY_FRAME -> WuqiCliProtocol.buildQcyFrame(prefs.qcyCmdId, payload)
            ProtocolMode.DIRECT_CHAR -> payload
            ProtocolMode.YSCOCO_SPP -> YscocoSppProtocol.setKey(nextSeq(), gesture.yscocoKeyId(side), funcId)
        }
        setStatus("已发送：${side.label}·${gesture.label} → $label（${prefs.protocolMode.label}）", Level.INFO)
        sendFrame(packet, "写入按键配置")
    }

    private fun probeMsgIds() {
        persistInputs()
        if (!link.isLinkEnabled) {
            setStatus("严格零权限版本不支持探测", Level.WARNING)
            return
        }
        val device = selectedDevice()
        if (device == null) {
            setStatus("请先选择已配对耳机", Level.WARNING)
            return
        }
        val range = probeRangeEdit.text.toString().trim()
        val parts = range.split("-")
        val from = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
        val to = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: from
        if (to < from) {
            setStatus("探测范围格式应为 起始-结束，例如 0-63", Level.WARNING)
            return
        }
        responseView.text = ""
        setStatus("开始探测 msgID $from..$to（moduleID=${prefs.moduleId}，${prefs.transport.label}）…", Level.INFO)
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

    /** 自动化动作统一入口：上一个蓝牙操作未结束时直接拒绝，避免静默排队。 */
    private fun runAutomated(action: () -> Unit) {
        if (operationInFlight) {
            setStatus("上一个蓝牙操作仍在进行，请稍候再试", Level.WARNING)
            android.util.Log.i(LOG_TAG, "skip: operation in flight")
            return
        }
        operationInFlight = true
        mainHandler.postDelayed({ operationInFlight = false }, 12000)
        ensureReadyThen {
            try {
                action()
            } finally {
                // sendFrame 内部会通过 onDone 复位按钮，这里只负责解除占用标记
            }
        }
    }

    // ------------------------------------------------------------------ 自动化

    /**
     * adb 自动化入口（无需触屏）：
     *   adb shell am start -n com.yscoco.yssound.local/.MainActivity \
     *     --es auto_action read_keys --es spp_uuid 00001101-0000-1000-8000-00805F9B34FB
     * 支持：read_keys / discover / probe / write / query
     */
    private fun applyIntentAutomation() {
        val intent = intent ?: return
        android.util.Log.i(LOG_TAG, "applyIntentAutomation action=${intent.getStringExtra("auto_action")}")
        intent.getStringExtra("spp_uuid")?.let { sppUuidEdit.setText(it) }
        intent.getStringExtra("service_uuid")?.let { bleServiceUuidEdit.setText(it) }
        intent.getStringExtra("write_uuid")?.let { bleCharUuidEdit.setText(it) }
        intent.getStringExtra("notify_uuid")?.let { bleNotifyUuidEdit.setText(it) }
        intent.getStringExtra("module_id")?.let { moduleIdEdit.setText(it) }
        intent.getStringExtra("msg_id")?.let { msgIdEdit.setText(it) }
        intent.getStringExtra("qcy_cmd")?.let { qcyCmdEdit.setText(it) }
        intent.getStringExtra("func_id")?.toIntOrNull()?.let { funcIdEdit.setText(it.toString()) }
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
            if (index >= 0) {
                sideSelector.setSelection(index)
            } else {
                setStatus("未知耳机侧参数：$value（可选 left/right）", Level.ERROR)
            }
        }
        intent.getStringExtra("gesture")?.lowercase()?.let { value ->
            val alias = when (value) {
                "long", "longpress", "long-press" -> "long_press"
                else -> value
            }
            val index = Gesture.entries.indexOfFirst { it.name.lowercase() == alias }
            if (index >= 0) {
                gestureSelector.setSelection(index)
            } else {
                setStatus("未知手势参数：$value（可选 single/double/triple/long_press）", Level.ERROR)
            }
        }

        val funcIdOverride = intent.getStringExtra("func_id")?.toIntOrNull()
        when (intent.getStringExtra("auto_action")?.lowercase()) {
            "read_keys" -> mainHandler.postDelayed({ runAutomated { readDeviceKeyTable() } }, 1200)
            "discover" -> mainHandler.postDelayed({ runAutomated { discoverBleServices() } }, 1200)
            "probe" -> mainHandler.postDelayed({ runAutomated { probeMsgIds() } }, 1200)
            "write" -> mainHandler.postDelayed({ runAutomated { writeKeyConfig(funcIdOverride) } }, 1200)
            "query" -> {
                val subId = intent.getStringExtra("sub_id")?.toIntOrNull() ?: 0
                mainHandler.postDelayed({ runAutomated { querySubId(subId) } }, 1200)
            }
        }
    }

    // ------------------------------------------------------------------ 工具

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

    companion object {
        private const val LOG_TAG = "EarAPP"
        private const val REQ_BLUETOOTH_PERMISSIONS = 0x2701
    }
}
