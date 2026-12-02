package com.huertointeligente.app.util

import android.content.Context
import android.util.TypedValue
import androidx.annotation.AttrRes
import androidx.core.content.ContextCompat
import com.huertointeligente.app.R
import com.huertointeligente.app.domain.Level
import java.util.Locale

fun Float.fmt0(): String = String.format(Locale.getDefault(), "%.0f", this)

fun Float.fmt1(): String = String.format(Locale.getDefault(), "%.1f", this)

fun Float.fmt2(): String = String.format(Locale.getDefault(), "%.2f", this)

/** Formateador de tiempo relativo en español natural ("Hace un momento", "Hace 2 min", "Hace 3 h"). */
fun relativeTime(timestamp: Long): String {
    if (timestamp <= 0L) return "Sin datos"
    val diffMs = (System.currentTimeMillis() - timestamp).coerceAtLeast(0L)
    val diffSec = diffMs / 1000L
    return when {
        diffSec < 20 -> "Hace un momento"
        diffSec < 60 -> "Hace $diffSec seg"
        diffSec < 3600 -> "Hace ${diffSec / 60} min"
        diffSec < 86400 -> "Hace ${diffSec / 3600} h"
        else -> "Hace ${diffSec / 86400} días"
    }
}

/** Color del tema (por ejemplo colorOnSurface) con un valor de respaldo. */
fun Context.themeColor(@AttrRes attr: Int, fallback: Int): Int {
    val tv = TypedValue()
    return if (theme.resolveAttribute(attr, tv, true)) {
        if (tv.resourceId != 0) ContextCompat.getColor(this, tv.resourceId) else tv.data
    } else fallback
}

fun Context.levelColor(level: Level): Int = ContextCompat.getColor(
    this,
    when (level) {
        Level.LOW -> R.color.status_warn
        Level.OPTIMAL -> R.color.status_ok
        Level.HIGH -> R.color.status_bad
    }
)
