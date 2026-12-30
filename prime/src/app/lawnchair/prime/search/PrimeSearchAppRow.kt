package app.lawnchair.prime.search

import android.content.Context
import android.view.View
import android.widget.LinearLayout

/**
 * A full-width app row with fixed slots based on the actual measured content width.
 * Partial rows keep the same slot width and use the caller's gravity for alignment.
 * Parent padding (including the overlay, tabs and result cards) is already excluded
 * from the incoming width spec, so it must not be estimated from display metrics.
 */
class PrimeSearchAppRow(context: Context, private val columns: Int) : LinearLayout(context) {

    init {
        orientation = HORIZONTAL
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = View.MeasureSpec.getMode(widthMeasureSpec)
        if (mode == View.MeasureSpec.UNSPECIFIED) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        val width = View.MeasureSpec.getSize(widthMeasureSpec)
        val available = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val cellWidth = available / columns.coerceAtLeast(1)
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            // Change the slot before measurement, without requesting another layout.
            child.layoutParams.width = cellWidth
        }
        // Every caller adds the row as MATCH_PARENT. In wrap-content parents the
        // initial spec can be AT_MOST; keep the full width for partial-row gravity.
        super.onMeasure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            heightMeasureSpec,
        )
    }
}
