package com.notinomi.audioroutetest

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/**
 * Adds system-bar and display-cutout safe space without discarding the layout's design padding.
 */
fun View.applySafeDrawingInsets() {
    val initialLeft = paddingLeft
    val initialTop = paddingTop
    val initialRight = paddingRight
    val initialBottom = paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, windowInsets ->
        val safe = windowInsets.getInsets(
            WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout(),
        )
        view.updatePadding(
            left = initialLeft + safe.left,
            top = initialTop + safe.top,
            right = initialRight + safe.right,
            bottom = initialBottom + safe.bottom,
        )
        windowInsets
    }
    ViewCompat.requestApplyInsets(this)
}
