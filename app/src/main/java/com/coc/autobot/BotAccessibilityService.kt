package com.coc.autobot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import kotlin.math.max
import kotlin.random.Random

class BotAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: BotAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not needed; gestures are dispatched actively by FloatingBotService
    }

    override fun onInterrupt() {
        instance = null
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun humanTap(x: Float, y: Float, spread: Float = 8f) {
        val jitterX = (Random.nextFloat() - 0.5f) * 2f * spread
        val jitterY = (Random.nextFloat() - 0.5f) * 2f * spread
        val fx = max(1f, x + jitterX)
        val fy = max(1f, y + jitterY)

        val path = Path().apply { moveTo(fx, fy) }
        val duration = Random.nextLong(35L, 75L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    fun humanSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 280L) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }
}
