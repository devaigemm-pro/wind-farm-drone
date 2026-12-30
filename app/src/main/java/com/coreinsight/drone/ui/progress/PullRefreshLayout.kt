package com.coreinsight.drone.ui.progress

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout

/**
 * Minimal pull-to-refresh (the project has no SwipeRefreshLayout dependency).
 * Wraps ONE scrollable child; when the child is at the top and the user drags down past
 * a threshold, [onRefresh] fires on release. The loading state is shown by the screen itself.
 */
class PullRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onRefresh: (() -> Unit)? = null

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val threshold = 96 * resources.displayMetrics.density
    private var startY = 0f
    private var startX = 0f
    private var pulling = false
    private var pullDistance = 0f

    private fun child() = if (childCount > 0) getChildAt(0) else null

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        val c = child() ?: return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startY = ev.y; startX = ev.x; pulling = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = ev.y - startY
                val dx = ev.x - startX
                if (!pulling && dy > slop && dy > Math.abs(dx) && !c.canScrollVertically(-1)) {
                    pulling = true
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> pulling = false
        }
        return pulling
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val c = child() ?: return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (pulling) {
                    pullDistance = (ev.y - startY).coerceAtLeast(0f)
                    c.translationY = (pullDistance * 0.4f).coerceAtMost(threshold)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val fire = pulling && ev.actionMasked == MotionEvent.ACTION_UP && pullDistance >= threshold
                pulling = false
                pullDistance = 0f
                c.animate().translationY(0f).setDuration(150).start()
                if (fire) onRefresh?.invoke()
            }
        }
        return true
    }
}
