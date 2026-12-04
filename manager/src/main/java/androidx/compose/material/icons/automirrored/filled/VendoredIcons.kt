package androidx.compose.material.icons.automirrored.filled

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuApplication

private var _ic_mi_automirrored_filled_open_in_new: ImageVector? = null
val Icons.AutoMirrored.Filled.OpenInNew: ImageVector
    get() = _ic_mi_automirrored_filled_open_in_new ?: ImageVector.vectorResource(null, ShizukuApplication.appContext.resources, R.drawable.ic_mi_automirrored_filled_open_in_new).also { _ic_mi_automirrored_filled_open_in_new = it }

