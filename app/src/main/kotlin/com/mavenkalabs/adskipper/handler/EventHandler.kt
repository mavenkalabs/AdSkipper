package com.mavenkalabs.adskipper.handler

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Context.AUDIO_SERVICE
import android.graphics.Path
import android.media.AudioManager
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.mavenkalabs.adskipper.rules.BaseRule

abstract class EventHandler(val service: AccessibilityService, val rule: BaseRule? = null): AutoCloseable {
    abstract fun handle(event: AccessibilityEvent, rootNode: AccessibilityNodeInfo)

    override fun close() {
    }

    protected fun tapAt(x: Float, y: Float) : Boolean {
        val clickPath = Path().apply { moveTo(x, y) }
        val stroke = StrokeDescription(clickPath, 0L, ViewConfiguration.getTapTimeout().toLong())
        val gestureBuilder = GestureDescription.Builder()
        gestureBuilder.addStroke(stroke)

        return service.dispatchGesture(gestureBuilder.build(), null, null)
    }

    protected fun toggleMute(mute: Boolean) {
        val audioManager = service.getSystemService(AUDIO_SERVICE) as AudioManager
        val isCurrentlyMuted = audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
        if (isCurrentlyMuted != mute) {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0
            )
        }
    }
}