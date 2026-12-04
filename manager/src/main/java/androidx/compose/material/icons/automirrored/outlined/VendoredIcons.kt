package androidx.compose.material.icons.automirrored.outlined

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuApplication

private var _ic_mi_automirrored_outlined_receipt_long: ImageVector? = null
val Icons.AutoMirrored.Outlined.ReceiptLong: ImageVector
    get() = _ic_mi_automirrored_outlined_receipt_long ?: ImageVector.vectorResource(null, ShizukuApplication.appContext.resources, R.drawable.ic_mi_automirrored_outlined_receipt_long).also { _ic_mi_automirrored_outlined_receipt_long = it }

private var _ic_mi_automirrored_outlined_wysiwyg: ImageVector? = null
val Icons.AutoMirrored.Outlined.Wysiwyg: ImageVector
    get() = _ic_mi_automirrored_outlined_wysiwyg ?: ImageVector.vectorResource(null, ShizukuApplication.appContext.resources, R.drawable.ic_mi_automirrored_outlined_wysiwyg).also { _ic_mi_automirrored_outlined_wysiwyg = it }

