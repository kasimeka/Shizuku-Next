package androidx.compose.material.icons

/**
 * Minimal local replacement for `androidx.compose.material:material-icons-core` (293 classes / 1.9 MB).
 * All icons actually used by this app are vendored as `<vector>` XML drawables in `res/drawable/ic_mi_*.xml`.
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
