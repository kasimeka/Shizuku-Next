package androidx.compose.material.icons.automirrored.filled

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.vendoredIcon
import androidx.compose.ui.graphics.vector.ImageVector
import moe.shizuku.manager.R

private var _ic_mi_automirrored_filled_arrow_back: ImageVector? = null
val Icons.AutoMirrored.Filled.ArrowBack: ImageVector
    get() =
        _ic_mi_automirrored_filled_arrow_back
            ?: vendoredIcon(R.drawable.ic_mi_automirrored_filled_arrow_back, "ic_mi_automirrored_filled_arrow_back")
                .also { _ic_mi_automirrored_filled_arrow_back = it }

private var _ic_mi_automirrored_filled_keyboard_arrow_right: ImageVector? = null
val Icons.AutoMirrored.Filled.KeyboardArrowRight: ImageVector
    get() =
        _ic_mi_automirrored_filled_keyboard_arrow_right
            ?: vendoredIcon(
                    R.drawable.ic_mi_automirrored_filled_keyboard_arrow_right,
                    "ic_mi_automirrored_filled_keyboard_arrow_right",
                )
                .also { _ic_mi_automirrored_filled_keyboard_arrow_right = it }

private var _ic_mi_automirrored_filled_open_in_new: ImageVector? = null
val Icons.AutoMirrored.Filled.OpenInNew: ImageVector
    get() =
        _ic_mi_automirrored_filled_open_in_new
            ?: vendoredIcon(R.drawable.ic_mi_automirrored_filled_open_in_new, "ic_mi_automirrored_filled_open_in_new")
                .also { _ic_mi_automirrored_filled_open_in_new = it }

private var _ic_mi_automirrored_filled_send: ImageVector? = null
val Icons.AutoMirrored.Filled.Send: ImageVector
    get() =
        _ic_mi_automirrored_filled_send
            ?: vendoredIcon(R.drawable.ic_mi_automirrored_filled_send, "ic_mi_automirrored_filled_send").also {
                _ic_mi_automirrored_filled_send = it
            }
