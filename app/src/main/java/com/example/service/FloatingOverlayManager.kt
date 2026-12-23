package com.example.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.R
import com.example.domain.model.CapturePhase
import com.example.domain.model.CaptureSessionState
import kotlin.math.abs

/**
 * Lightweight SYSTEM_ALERT_WINDOW floating pill toolbar with draggable grip and
 * 4 direct controls: Start/Pause Auto-Scroll, Manual Capture Step, Stop & Stitch, and Cancel.
 */
class FloatingOverlayManager(
    private val context: Context,
    private val onToggleAuto: () -> Unit,
    private val onManualStep: () -> Unit,
    private val onStopAndStitch: () -> Unit,
    private val onCancel: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var statusDot: View? = null
    private var countText: TextView? = null
    private var autoLabel: TextView? = null
    private var autoButton: LinearLayout? = null
    private var stepButton: LinearLayout? = null
    private var stitchButton: LinearLayout? = null

    val isShowing: Boolean
        get() = rootView != null

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        mainHandler.post {
            if (rootView != null) return@post
            val screenWidth = getScreenWidth()
            val screenHeight = getScreenHeight()

            val layoutParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(16)
                y = (screenHeight * 0.62f).toInt().coerceAtLeast(dp(120))
            }

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(28).toFloat()
                    setColor(Color.parseColor("#EE11161D"))
                    setStroke(dp(1), Color.parseColor("#334155"))
                }
                elevation = dp(12).toFloat()
            }

            // Draggable grip + status dot + frame counter badge
            val handleArea = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(8), dp(8), dp(8))
                minimumHeight = dp(44)
            }

            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#14B8A6"))
                }
            }
            statusDot = dot
            handleArea.addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(6)
            })

            val counter = TextView(context).apply {
                text = "00"
                setTextColor(Color.parseColor("#F1F5F9"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.MONOSPACE
            }
            countText = counter
            handleArea.addView(counter)

            // Attach drag gesture to handleArea so buttons remain crisp & instant
            var initialX = 0
            var initialY = 0
            var initialTouchX = 0f
            var initialTouchY = 0f
            var isDragging = false

            handleArea.setOnTouchListener { _, event ->
                val p = params ?: return@setOnTouchListener false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = p.x
                        initialY = p.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDragging = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - initialTouchX
                        val dy = event.rawY - initialTouchY
                        if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                            isDragging = true
                        }
                        if (isDragging) {
                            p.x = (initialX + dx.toInt()).coerceIn(dp(4), (screenWidth - (rootView?.width ?: dp(240))).coerceAtLeast(dp(4)))
                            p.y = (initialY + dy.toInt()).coerceIn(dp(36), (screenHeight - dp(120)).coerceAtLeast(dp(36)))
                            runCatching { windowManager.updateViewLayout(rootView, p) }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (isDragging) {
                            // Snap neatly toward closer horizontal edge
                            val viewWidth = rootView?.width ?: dp(240)
                            val mid = p.x + viewWidth / 2
                            p.x = if (mid < screenWidth / 2) {
                                dp(12)
                            } else {
                                (screenWidth - viewWidth - dp(12)).coerceAtLeast(dp(12))
                            }
                            runCatching { windowManager.updateViewLayout(rootView, p) }
                        }
                        true
                    }
                    else -> false
                }
            }

            container.addView(handleArea)
            container.addView(makeDivider())

            // Auto-Scroll button
            val autoBtnPair = makeActionButton(
                iconRes = android.R.drawable.ic_media_play,
                label = context.getString(R.string.overlay_auto),
                tint = Color.parseColor("#2DD4BF"),
                onClick = onToggleAuto
            )
            autoButton = autoBtnPair.first
            autoLabel = autoBtnPair.second
            container.addView(autoBtnPair.first)

            // Manual Step button
            val stepBtnPair = makeActionButton(
                iconRes = android.R.drawable.ic_menu_camera,
                label = context.getString(R.string.overlay_step),
                tint = Color.parseColor("#E2E8F0"),
                onClick = onManualStep
            )
            stepButton = stepBtnPair.first
            container.addView(stepBtnPair.first)

            // Stop & Stitch button
            val stitchBtnPair = makeActionButton(
                iconRes = android.R.drawable.ic_menu_save,
                label = context.getString(R.string.overlay_stitch),
                tint = Color.parseColor("#14B8A6"),
                accentBg = true,
                onClick = onStopAndStitch
            )
            stitchButton = stitchBtnPair.first
            container.addView(stitchBtnPair.first)

            // Cancel button
            val cancelBtnPair = makeActionButton(
                iconRes = android.R.drawable.ic_menu_close_clear_cancel,
                label = context.getString(R.string.overlay_cancel),
                tint = Color.parseColor("#FCA5A5"),
                onClick = onCancel
            )
            container.addView(cancelBtnPair.first)

            rootView = container
            params = layoutParams

            runCatching {
                windowManager.addView(container, layoutParams)
            }
        }
    }

    fun updateState(state: CaptureSessionState) {
        mainHandler.post {
            countText?.text = state.capturedFrames.toString().padStart(2, '0')
            val isAuto = state.phase == CapturePhase.AUTO_SCROLLING
            val isBusy = state.phase == CapturePhase.STITCHING || state.phase == CapturePhase.EXTRACTING_OCR
            autoLabel?.text = if (isAuto) {
                context.getString(R.string.overlay_pause)
            } else {
                context.getString(R.string.overlay_auto)
            }

            val dotColor = when (state.phase) {
                CapturePhase.AUTO_SCROLLING -> Color.parseColor("#2DD4BF")
                CapturePhase.END_REACHED -> Color.parseColor("#F59E0B")
                CapturePhase.ERROR -> Color.parseColor("#EF4444")
                CapturePhase.CAPTURING_STEP -> Color.parseColor("#38BDF8")
                else -> Color.parseColor("#94A3B8")
            }
            (statusDot?.background as? GradientDrawable)?.setColor(dotColor)

            stepButton?.alpha = if (isAuto || isBusy) 0.45f else 1f
            stepButton?.isEnabled = !isAuto && !isBusy
            autoButton?.isEnabled = !isBusy
            stitchButton?.alpha = if (state.capturedFrames > 0 && !isBusy) 1f else 0.5f
            stitchButton?.isEnabled = state.capturedFrames > 0 && !isBusy
        }
    }

    /**
     * Temporarily hides the overlay window during a frame grab so the toolbar
     * does not appear inside the stitched long screenshot.
     */
    fun setHiddenForCapture(hidden: Boolean) {
        mainHandler.post {
            rootView?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        }
    }

    fun dismiss() {
        mainHandler.post {
            val view = rootView ?: return@post
            runCatching { windowManager.removeViewImmediate(view) }
            rootView = null
            params = null
            statusDot = null
            countText = null
            autoLabel = null
            autoButton = null
            stepButton = null
            stitchButton = null
        }
    }

    private fun makeActionButton(
        iconRes: Int,
        label: String,
        tint: Int,
        accentBg: Boolean = false,
        onClick: () -> Unit
    ): Pair<LinearLayout, TextView> {
        val btn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumWidth = dp(52)
            minimumHeight = dp(48)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                if (accentBg) {
                    setColor(Color.parseColor("#1A14B8A6"))
                    setStroke(dp(1), Color.parseColor("#5514B8A6"))
                } else {
                    setColor(Color.TRANSPARENT)
                }
            }
            setOnClickListener { onClick() }
        }

        val icon = ImageView(context).apply {
            setImageResource(iconRes)
            setColorFilter(tint)
            contentDescription = label
        }
        btn.addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)))

        val textView = TextView(context).apply {
            text = label
            setTextColor(tint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(2), 0, 0)
        }
        btn.addView(textView)

        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginStart = dp(2)
            marginEnd = dp(2)
        }
        btn.layoutParams = lp
        return btn to textView
    }

    private fun makeDivider(): View {
        return View(context).apply {
            setBackgroundColor(Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(26)).apply {
                marginEnd = dp(4)
            }
        }
    }

    private fun getScreenWidth(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.maximumWindowMetrics.bounds.width()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels
        }
    }

    private fun getScreenHeight(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.maximumWindowMetrics.bounds.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            dm.heightPixels
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        context.resources.displayMetrics
    ).toInt()
}
