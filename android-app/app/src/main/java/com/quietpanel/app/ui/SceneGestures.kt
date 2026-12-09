package com.quietpanel.app.ui

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Handles panel touch ergonomics:
 * - Tap anywhere: switch Clock <-> Weather
 * - Horizontal swipe: switch Clock <-> Weather
 * - Long-press (system ~450ms) OR downward swipe from top edge: open Controls
 */
class SceneGestures(
    context: Context,
    private val onToggleScene: () -> Unit,
    private val onOpenControls: () -> Unit,
    private val onUserActivity: () -> Unit
) : View.OnTouchListener {

    private val density = context.resources.displayMetrics.density
    private var topEdgePullActive = false
    private var startY = 0f

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            onToggleScene()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            onOpenControls()
        }

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float
        ): Boolean {
            if (e1 == null) return false
            val dx = e2.x - e1.x
            val dy = e2.y - e1.y
            val swipeThreshold = 42f * density

            if (abs(dx) > swipeThreshold && abs(dx) > abs(dy) * 1.3f) {
                onToggleScene()
                return true
            }
            if (dy > swipeThreshold && abs(dy) > abs(dx) * 1.3f && e1.y < (e2.y) && topEdgePullActive) {
                topEdgePullActive = false
                onOpenControls()
                return true
            }
            return false
        }
    })

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        onUserActivity()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startY = event.y
                topEdgePullActive = event.y < (v.height * 0.18f)
            }
            MotionEvent.ACTION_MOVE -> {
                if (topEdgePullActive && (event.y - startY) > (34f * density)) {
                    topEdgePullActive = false
                    onOpenControls()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                topEdgePullActive = false
            }
        }
        return detector.onTouchEvent(event)
    }
}
