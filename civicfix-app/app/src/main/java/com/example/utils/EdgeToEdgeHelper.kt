package com.example.utils

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/**
 * Applies system bar and IME insets cleanly to XML root containers in edge-to-edge mode.
 */
object EdgeToEdgeHelper {
    fun applySystemBarsPadding(
        view: View,
        applyTop: Boolean = true,
        applyBottom: Boolean = true,
        includeIme: Boolean = false
    ) {
        val initialLeft = view.paddingLeft
        val initialTop = view.paddingTop
        val initialRight = view.paddingRight
        val initialBottom = view.paddingBottom

        val mask = if (includeIme) {
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
        } else {
            WindowInsetsCompat.Type.systemBars()
        }

        ViewCompat.setOnApplyWindowInsetsListener(view) { target, insets ->
            val bars = insets.getInsets(mask)
            target.updatePadding(
                left = initialLeft + bars.left,
                top = if (applyTop) initialTop + bars.top else initialTop,
                right = initialRight + bars.right,
                bottom = if (applyBottom) initialBottom + bars.bottom else initialBottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }
}
