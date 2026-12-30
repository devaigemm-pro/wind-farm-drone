package com.coreinsight.drone.ui.common

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.coreinsight.drone.R
import com.google.android.material.button.MaterialButton

/**
 * Shared behaviour of the three capture screens (repair / cleaning / hoist certification):
 *  - opens in PORTRAIT; the rotate button switches to landscape and back;
 *  - the camera is OFF until the user taps the camera icon;
 *  - the camera is the full-screen background and the stages/steps panel is translucent over it:
 *    landscape = 280dp panel on the right (full width, left-aligned, while the camera is off); portrait = full-width panel on the lower half
 *    (whole screen while the camera is off);
 *  - the camera / gallery / rotate icons sit in the Anterior-Siguiente bar in landscape and in a
 *    strip above it in portrait.
 */
class CaptureScreenController(
    private val activity: Activity,
    private val root: ConstraintLayout,
    private val cameraPreview: View,
    private val contentRow: View,
    private val sidePanel: View,
    private val reviewLayout: LinearLayout,
    private val toolBar: View,
    private val bottomBar: LinearLayout,
    private val btnGallery: View,
    private val btnShowPanel: View,
    private val overlayInfo: View,
    private val syncBadge: View,
    private val tvSyncBadgeCount: android.widget.TextView,
    private val tvStageOverlay: android.widget.TextView,
    private val btnCamera: MaterialButton,
    private val btnRotate: MaterialButton,
    private val btnCapture: View,
    private val btnClosePanel: View,
    private val onStartCamera: () -> Unit,
    private val onStopCamera: () -> Unit
) {
    var cameraActive = false
        private set
    private var landscape = false
    private var loaded = false
    private var editable = false
    private var pendingSync = 0
    private var title = ""

    /** The stages panel is open. Owned here so sync updates can never re-open a closed panel. */
    var panelVisible = true
        private set

    private val density get() = root.resources.displayMetrics.density
    val isPortrait: Boolean
        get() = root.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE

    init {
        // Re-fit the stage name whenever the overlay's width changes (rotation, badge appearing).
        overlayInfo.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitOverlayText() }
        btnCamera.setOnClickListener { setCamera(!cameraActive) }
        btnRotate.setOnClickListener { toggleOrientation() }
    }

    /** Called from the fragment's onResume: portrait unless the user asked for landscape. */
    fun onResume() {
        activity.requestedOrientation =
            if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    /** loaded = repair/cleaning data is on screen; editable = not a read-only review. */
    fun setMode(loaded: Boolean, editable: Boolean) {
        this.loaded = loaded
        this.editable = loaded && editable
        if (!this.editable && cameraActive) {
            cameraActive = false
            onStopCamera()
        }
        applyLayout()
    }

    /** The camera permission was denied: go back to the "camera off" state. */
    fun cancelCamera() {
        cameraActive = false
        applyLayout()
    }

    private fun setCamera(on: Boolean) {
        if (!editable) return
        cameraActive = on
        applyLayout()          // make the preview visible BEFORE binding the camera
        if (on) onStartCamera() else onStopCamera()
    }

    fun togglePanel() {
        panelVisible = !panelVisible
        applyLayout()
    }

    /** Photos still syncing (shown as a badge at the top-left while the panel is closed). */
    fun setPendingSync(count: Int) {
        pendingSync = count
        applyOverlays()
    }

    /** Current stage name (shown over the camera while the panel is closed). */
    fun setTitle(text: String) {
        title = text
        applyOverlays()
    }

    private fun applyOverlays() {
        overlayInfo.isVisible = editable && !panelVisible
        syncBadge.isVisible = pendingSync > 0
        tvSyncBadgeCount.text = pendingSync.toString()
        tvStageOverlay.text = title
        tvStageOverlay.isVisible = title.isNotBlank()
        fitOverlayText()
    }

    private var fitKey = ""

    /**
     * Keeps the whole stage name readable over the camera: uses the largest text size (20 → 12sp)
     * that fits in at most 3 lines; if it still does not fit at 12sp it simply uses more rows.
     */
    private fun fitOverlayText() {
        if (!tvStageOverlay.isVisible || title.isBlank()) return
        val width = overlayInfo.width
        if (width <= 0) return
        val lp = tvStageOverlay.layoutParams as ViewGroup.MarginLayoutParams
        val badgeWidth = if (syncBadge.isVisible) syncBadge.width else 0
        val avail = width - badgeWidth - lp.marginStart - lp.marginEnd -
            tvStageOverlay.paddingLeft - tvStageOverlay.paddingRight
        if (avail <= 0) return
        val key = "$title|$avail"
        if (key == fitKey) return
        fitKey = key
        val metrics = root.resources.displayMetrics
        val sizes = intArrayOf(20, 18, 16, 15, 14, 13, 12)
        var chosen = sizes.last()
        for (sp in sizes) {
            val paint = TextPaint(tvStageOverlay.paint)
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), metrics)
            val lines = StaticLayout.Builder.obtain(title, 0, title.length, paint, avail).build().lineCount
            if (lines <= 3) { chosen = sp; break }
        }
        tvStageOverlay.setTextSize(TypedValue.COMPLEX_UNIT_SP, chosen.toFloat())
    }

    private fun toggleOrientation() {
        landscape = !landscape
        activity.requestedOrientation =
            if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    /** Re-applies visibilities and the portrait/landscape arrangement. Idempotent. */
    fun applyLayout() {
        val portrait = isPortrait
        val cameraShown = editable && cameraActive
        cameraPreview.isVisible = cameraShown
        btnCapture.isVisible = cameraShown
        toolBar.isVisible = loaded && portrait
        btnCamera.isVisible = editable
        btnClosePanel.isVisible = editable
        sidePanel.isVisible = editable && panelVisible
        btnShowPanel.isVisible = editable && !panelVisible
        applyOverlays()
        btnRotate.contentDescription =
            if (portrait) "Cambiar a horizontal" else "Cambiar a vertical"
        btnCamera.contentDescription = if (cameraActive) "Apagar cámara" else "Activar cámara"
        btnCamera.setBackgroundColor(
            ContextCompat.getColor(
                root.context, if (cameraActive) R.color.status_yellow else R.color.primary
            )
        )
        moveTools(toBottomBar = !portrait)

        // Stages/steps panel, translucent over the camera in both orientations.
        (sidePanel.layoutParams as FrameLayout.LayoutParams).let { lp ->
            if (portrait) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                if (cameraShown) {
                    lp.height = (root.resources.displayMetrics.heightPixels * 0.5f).toInt()
                    lp.gravity = Gravity.BOTTOM
                } else {
                    lp.height = ViewGroup.LayoutParams.MATCH_PARENT
                    lp.gravity = Gravity.NO_GRAVITY
                }
            } else {
                // Landscape: 280dp column on the right over the camera; with the camera off,
                // the list spreads across the whole width, aligned to the left.
                lp.width = if (cameraShown) (280 * density).toInt() else ViewGroup.LayoutParams.MATCH_PARENT
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT
                lp.gravity = if (cameraShown) Gravity.END else Gravity.START
            }
            sidePanel.layoutParams = lp
        }
        sidePanel.background = GradientDrawable().apply {
            setColor(0xB3000000.toInt())
            cornerRadius = if (portrait) 16 * density else 0f
        }

        // Review mode: stages above photos in portrait, side by side in landscape.
        reviewLayout.orientation = if (portrait) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val weights = floatArrayOf(4f, 6f)
        for (i in 0 until minOf(2, reviewLayout.childCount)) {
            val lp = reviewLayout.getChildAt(i).layoutParams as LinearLayout.LayoutParams
            lp.width = if (portrait) ViewGroup.LayoutParams.MATCH_PARENT else 0
            lp.height = if (portrait) 0 else ViewGroup.LayoutParams.MATCH_PARENT
            lp.weight = weights[i]
            reviewLayout.getChildAt(i).layoutParams = lp
        }
    }

    /** Landscape: tool icons join Anterior/Siguiente in the bottom bar. Portrait: own strip. */
    private fun moveTools(toBottomBar: Boolean) {
        val tools = listOf<View>(btnCamera, btnGallery, btnRotate)
        val target: LinearLayout = if (toBottomBar) bottomBar else toolBar as LinearLayout
        if (btnCamera.parent === target) return
        tools.forEach { (it.parent as? ViewGroup)?.removeView(it) }
        if (toBottomBar) {
            val idx = bottomBar.indexOfChild(btnCapture).coerceAtLeast(0)
            tools.forEachIndexed { i, v -> bottomBar.addView(v, idx + i) }
        } else {
            tools.forEach { target.addView(it) }
        }
    }
}
