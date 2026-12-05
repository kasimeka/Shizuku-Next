package androidx.compose.material.icons

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.ShizukuApplication

/**
 * Minimal local replacement for `androidx.compose.material:material-icons-core` (293 classes / 1.9 MB). All icons
 * actually used by this app are vendored as `<vector>` XML drawables in `res/drawable/ic_mi_*.xml`.
 */
object Icons {
    object Filled

    object Outlined

    object Rounded

    object Sharp

    object TwoTone

    val Default = Filled

    object AutoMirrored {
        object Filled

        object Outlined

        object Rounded

        object Sharp

        object TwoTone

        val Default = Filled
    }
}

/**
 * Loads a vendored `<vector>` XML drawable at runtime, falling back to a uniquely named placeholder `ImageVector` in
 * pure-JVM unit tests where `ShizukuApplication.appContext` is not initialized.
 */
internal fun vendoredIcon(resId: Int, name: String): ImageVector {
    val res = runCatching { ShizukuApplication.appContext.resources }.getOrNull()
    if (res != null) {
        return ImageVector.vectorResource(null, res, resId)
    }
    return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        .build()
}
