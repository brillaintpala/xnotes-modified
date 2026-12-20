package com.xnotes.platform

import android.content.Context
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.max

/** App-wide, persisted switch shared by both native canvas surfaces. */
object PalmRejectionState {
    private const val PREFS = "palm_rejection"
    private const val KEY_ENABLED = "enabled"

    var enabled by mutableStateOf(false)
        private set

    fun load(context: Context) {
        enabled = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun toggle(context: Context) {
        val next = !enabled
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, next).apply()
        enabled = next
    }
}

/**
 * Filters finger contacts before either native canvas' gesture recognizers see them. The first
 * small touch owns the stream; later simultaneous fingers are ignored, matching the PR's default
 * "first touch only" behavior. A contact reported as at least 56dp, or twice the accepted tip's
 * diameter once it exceeds 24dp, is treated as a palm even when it lands first. Stylus and mouse
 * events are never classified. Two-finger gestures are intentionally not passed through while
 * this conservative mode is on.
 *
 * MotionEvent pointer-up actions are remapped when the accepted pointer is the only contact that
 * reached the canvas. This keeps the existing controllers' single-pointer stream well-formed even
 * when Android continues reporting a rejected palm alongside it.
 */
class PalmRejectionTouchFilter(private val density: Float) {
    private var ownerId: Int? = null
    private var ownerSize: Float? = null
    private var ownerClosed = false
    private var bypassNonTouchStream = false
    private var wasEnabled = false

    /** Returns null when the event is consumed, the original event when no rewriting is needed,
     * or a temporary filtered event which the caller must recycle. */
    fun filter(event: MotionEvent, enabled: Boolean): MotionEvent? {
        if (!enabled) {
            if (wasEnabled) reset()
            wasEnabled = false
            return event
        }
        wasEnabled = true
        if (bypassNonTouchStream) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) bypassNonTouchStream = false
            return event
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetStream()
                if (!isFinger(event, 0)) {
                    bypassNonTouchStream = true
                    return event
                }
                if (isPalm(event, 0)) return null
                ownerId = event.getPointerId(0)
                ownerSize = contactSize(event, 0)
                return event
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                if (!isFinger(event, index)) {
                    // Let an active hardware pen retain its complete native pointer stream.
                    // Android may interleave it with touch contacts; once it does, stop rewriting
                    // this stream rather than risk dropping real stylus samples.
                    bypassNonTouchStream = true
                    return event
                }
                val id = event.getPointerId(index)
                if (ownerId == null && !ownerClosed && !isPalm(event, index)) {
                    ownerId = id
                    ownerSize = contactSize(event, index)
                    return subset(event, intArrayOf(index), MotionEvent.ACTION_DOWN)
                }
                return null
            }
            MotionEvent.ACTION_MOVE -> {
                val id = ownerId ?: return null
                val index = event.findPointerIndex(id)
                return if (index >= 0) subset(event, intArrayOf(index), MotionEvent.ACTION_MOVE) else null
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                if (id == ownerId) {
                    val single = subset(event, intArrayOf(index), MotionEvent.ACTION_UP)
                    ownerId = null
                    ownerClosed = true
                    ownerSize = null
                    return single
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) resetStream()
                return null
            }
            MotionEvent.ACTION_CANCEL -> {
                val id = ownerId
                val index = id?.let(event::findPointerIndex) ?: -1
                val cancelled = if (index >= 0) subset(event, intArrayOf(index), MotionEvent.ACTION_CANCEL) else null
                resetStream()
                return cancelled
            }
        }
        return event
    }

    private fun isFinger(event: MotionEvent, index: Int): Boolean =
        event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER

    private fun contactSize(event: MotionEvent, index: Int): Float {
        val major = event.getTouchMajor(index)
        val minor = event.getTouchMinor(index)
        return max(major, minor).takeIf { it.isFinite() && it > 1f } ?: 0f
    }

    private fun isPalm(event: MotionEvent, index: Int): Boolean {
        val size = contactSize(event, index)
        if (size <= 1f) return false // many digitizers expose no contact geometry
        val absolutePalm = size >= 56f * density
        val baseline = ownerSize ?: return absolutePalm
        return absolutePalm || (size >= 24f * density && size >= baseline * 2f)
    }

    private fun subset(event: MotionEvent, indices: IntArray, action: Int): MotionEvent {
        val props = Array(indices.size) { slot ->
            MotionEvent.PointerProperties().also { event.getPointerProperties(indices[slot], it) }
        }
        val coords = Array(indices.size) { slot ->
            MotionEvent.PointerCoords().also { event.getPointerCoords(indices[slot], it) }
        }
        return MotionEvent.obtain(
            event.downTime, event.eventTime, action, indices.size, props, coords,
            event.metaState, event.buttonState, event.xPrecision, event.yPrecision,
            event.deviceId, event.edgeFlags, event.source, event.flags,
        )
    }

    private fun resetStream() {
        ownerId = null
        ownerSize = null
        ownerClosed = false
        bypassNonTouchStream = false
    }

    private fun reset() {
        resetStream()
    }
}
