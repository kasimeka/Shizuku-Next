package moe.shizuku.manager.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.ui.theme.LocalAmoledTheme

/**
 * The hairline a card wears on the pure black theme, as a [BorderStroke] for `Card(border = ...)` or `Surface(border =
 * ...)`. Passing it directly to `Card` ensures the border uses the exact same shape as the card's container and clip,
 * avoiding clipped corners.
 */
@Composable
fun cardOutlineBorder(): BorderStroke? =
    if (LocalAmoledTheme.current) {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    } else {
        null
    }
