package com.yscoco.yssound.local

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.view.KeyEvent
import android.widget.Toast

/**
 * 纯本地耳机媒体按键监听：不申请 BLUETOOTH / RECORD_AUDIO 等任何权限。
 *
 * 注意：Android 12+ 的媒体按键优先路由到当前活跃的 MediaSession，
 * 因此本接收器主要用于系统仍发送 ACTION_MEDIA_BUTTON 广播的场景；
 * 真正“改写耳机内部按键功能”仍需通过 EarphoneLinkManager 向耳机写入配置。
 */
class HeadsetButtonReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null || intent.action != AudioManager.ACTION_MEDIA_BUTTON) return
        val event: KeyEvent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
        }
        if (event == null || event.action != KeyEvent.ACTION_UP) return

        val gesture = when (event.keyCode) {
            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> Gesture.SINGLE
            KeyEvent.KEYCODE_MEDIA_NEXT -> Gesture.DOUBLE
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> Gesture.TRIPLE
            else -> return
        }
        val action = LocalPrefs(context).getAction(EarSide.LEFT, gesture)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        when (action) {
            KeyAction.VOLUME_UP -> audio?.adjustSuggestedStreamVolume(
                AudioManager.ADJUST_RAISE, AudioManager.STREAM_MUSIC, 0
            )
            KeyAction.VOLUME_DOWN -> audio?.adjustSuggestedStreamVolume(
                AudioManager.ADJUST_LOWER, AudioManager.STREAM_MUSIC, 0
            )
            KeyAction.DISABLED -> { /* 本地忽略该按键 */ }
            else -> { /* 播放控制由系统当前媒体会话执行；本应用不拦截或劫持 */ }
        }

        val message = "本地按键：${gesture.label} → ${action.label}"
        LocalPrefs(context).saveLastEvent(message)
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private var registeredReceiver: HeadsetButtonReceiver? = null

        fun register(context: Context) {
            if (registeredReceiver != null) return
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val component = android.content.ComponentName(context, HeadsetButtonReceiver::class.java)
            @Suppress("DEPRECATION")
            audio.registerMediaButtonEventReceiver(component)
            val filter = android.content.IntentFilter(AudioManager.ACTION_MEDIA_BUTTON)
            val receiver = HeadsetButtonReceiver()
            context.registerReceiver(receiver, filter)
            registeredReceiver = receiver
        }

        fun unregister(context: Context) {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val component = android.content.ComponentName(context, HeadsetButtonReceiver::class.java)
            @Suppress("DEPRECATION")
            audio.unregisterMediaButtonEventReceiver(component)
            registeredReceiver?.let { receiver ->
                runCatching { context.unregisterReceiver(receiver) }
                registeredReceiver = null
            }
        }
    }
}
