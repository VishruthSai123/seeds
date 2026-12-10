package com.openmausbot.companion.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Call routing: a connected Bluetooth headset keeps its own mic and earpiece;
 * otherwise the call is on speaker. `USAGE_VOICE_COMMUNICATION` on the speaker
 * and `MODE_IN_COMMUNICATION` are what make the platform treat this as a call
 * (and what makes echo cancellation work for barge-in).
 */
class CallAudioRoute(context: Context) {
    private val manager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private val _label = MutableStateFlow("Speaker")
    val label: StateFlow<String> = _label.asStateFlow()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = apply()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = apply()
    }

    fun start() {
        runCatching { manager.registerAudioDeviceCallback(callback, handler) }
        runCatching {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            apply()
        }
    }

    fun stop() {
        runCatching { manager.unregisterAudioDeviceCallback(callback) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { manager.clearCommunicationDevice() }
        manager.isSpeakerphoneOn = false
        manager.mode = AudioManager.MODE_NORMAL
    }

    private fun apply() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val headset = manager.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
            }
            if (headset != null && manager.setCommunicationDevice(headset)) {
                _label.value = when (headset.type) {
                    AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset"
                    else -> "Bluetooth"
                }
                return
            }
            runCatching { manager.clearCommunicationDevice() }
        }
        manager.isSpeakerphoneOn = true
        _label.value = "Speaker"
    }
}
