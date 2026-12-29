package com.asterfall.accountbook.feature.capture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Region
import android.view.Display
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

internal data class Stroke(val x: Float, val from: Float, val to: Float, val duration: Long) {
    init {
        require(x in 0f..1f && from in 0f..1f && to in 0f..1f && duration > 0)
    }
}

internal object RpaGesture {
    val scrollWechat = Stroke(0.5f, 0.78f, 0.32f, 480L)
    val scrollAlipay = Stroke(0.5f, 0.72f, 0.43f, 720L)
    private const val TAP_MILLIS = 70L

    fun tap(label: ScreenLabel, width: Int, height: Int): Stroke {
        val y = label.y.toFloat() / height
        return Stroke(label.x.toFloat() / width, y, y, TAP_MILLIS)
    }

    suspend fun send(service: AccessibilityService, stroke: Stroke, guard: (Int) -> Unit) {
        val display = service.resources.displayMetrics
        val path = Path().apply {
            moveTo(display.widthPixels * stroke.x, display.heightPixels * stroke.from)
            if (stroke.from != stroke.to) {
                lineTo(display.widthPixels * stroke.x, display.heightPixels * stroke.to)
            }
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, stroke.duration)).build()
        val completed = suspendCancellableCoroutine { continuation ->
            val callback = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) =
                    continuation.resume(true)

                override fun onCancelled(gestureDescription: GestureDescription) =
                    continuation.resume(false)
            }
            // 分屏或浮窗下，整段滑动必须仍落在当前目标窗口内。
            val window = checkNotNull(service.rootInActiveWindow?.window)
            check(window.displayId == Display.DEFAULT_DISPLAY)
            val region = Region().also(window::getRegionInScreen)
            val x = (display.widthPixels * stroke.x).toInt()
            val from = (display.heightPixels * stroke.from).toInt()
            val to = (display.heightPixels * stroke.to).toInt()
            check((minOf(from, to)..maxOf(from, to)).all { y -> region.contains(x, y) })
            guard(window.id)
            if (!service.dispatchGesture(gesture, callback, null)) continuation.resume(false)
        }
        check(completed)
    }
}
