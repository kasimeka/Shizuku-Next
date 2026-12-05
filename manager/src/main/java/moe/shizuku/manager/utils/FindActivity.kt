package moe.shizuku.manager.utils

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

/** The activity this context belongs to, through any wrappers, or null when it is not an activity's. */
fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
