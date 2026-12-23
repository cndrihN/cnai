package io.github.mangi.eta.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import io.github.mangi.eta.R

/** Renders and caches CNAI's complete adaptive-icon artwork for notification large icons. */
internal object NotificationBranding {
    @Volatile private var cachedLargeIcon: Bitmap? = null

    fun appLargeIcon(context: Context): Bitmap {
        cachedLargeIcon?.let { return it }
        return synchronized(this) {
            cachedLargeIcon ?: run {
                val appContext = context.applicationContext
                val size = appContext.resources
                    .getDimensionPixelSize(android.R.dimen.notification_large_icon_width)
                    .coerceAtLeast(1)
                val drawable = requireNotNull(
                    ContextCompat.getDrawable(appContext, R.drawable.ic_cnai_logo),
                ) { "CNAI notification logo resource is missing" }
                Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
                    drawable.setBounds(0, 0, size, size)
                    drawable.draw(Canvas(bitmap))
                }.also { cachedLargeIcon = it }
            }
        }
    }
}
