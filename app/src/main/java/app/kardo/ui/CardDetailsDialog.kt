package app.kardo.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDialog

/** A bounded, full-height host without AlertDialog's wrap-content parent panel. */
class CardDetailsDialog(
    private val activity: AppCompatActivity,
    body: View,
) : AppCompatDialog(activity) {
    init {
        supportRequestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window?.setHideOverlayWindows(true)
        body.apply {
            isSaveEnabled = false
            isSaveFromParentEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        setContentView(body, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        window?.apply {
            setBackgroundDrawable(context.shape(Palette.background, 26))
            decorView.setPadding(0, 0, 0, 0)
            decorView.clipToOutline = true
            setGravity(Gravity.CENTER)
        }
    }

    override fun onStart() {
        super.onStart()
        val bounds = activity.windowManager.currentWindowMetrics.bounds
        val width = minOf(bounds.width() - context.dp(24), context.dp(560)).coerceAtLeast(1)
        val height = minOf((bounds.height() * .91f).toInt(), context.dp(760)).coerceAtLeast(1)
        window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setHideOverlayWindows(true)
            setLayout(width, height)
        }
    }
}
