package com.cl0de.app.data

import android.graphics.Bitmap
import kotlin.math.sqrt

/**
 * Everything handed to another process crosses a Binder parcel, and all parcels in flight share
 * one buffer of about 1 MB. A long agent reply shared as text, a huge clipboard copy, a big
 * notification, or a full-density widget picture can fill it alone and crash the app with
 * TransactionTooLargeException (upstream issue 73). Text and pictures are cut to a safe size
 * here, at the door, with the cut said out loud instead of hidden.
 */
object ParcelSafe {
    /** Share and clipboard text: 100k chars parcel to about 200 KB, safely under the shared buffer. */
    const val TEXT_MAX = 100_000

    /** Notification title and body: the shade shows far less than this anyway. */
    const val NOTE_TITLE_MAX = 200
    const val NOTE_TEXT_MAX = 2_000

    /** Widget pictures: 360k pixels of ARGB parcel to about 1.4 MB raw, and the launcher scales
     *  the picture down to the widget's dp size regardless, so more pixels only risk the crash. */
    const val BITMAP_MAX_PIXELS = 360_000

    fun text(s: String, max: Int = TEXT_MAX): String =
        if (s.length <= max) s else s.take(max) + "\n" + I18n.t("… (cut here: too long to send whole)")

    /** A copy of [b] small enough to parcel to the home screen, or [b] itself when it already fits. */
    fun bitmap(b: Bitmap): Bitmap {
        val pixels = b.width.toLong() * b.height
        if (pixels <= BITMAP_MAX_PIXELS) return b
        val scale = sqrt(BITMAP_MAX_PIXELS.toDouble() / pixels)
        val w = (b.width * scale).toInt().coerceAtLeast(1)
        val h = (b.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(b, w, h, true)
    }
}
