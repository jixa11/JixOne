package com.metrolist.music.ui.jix

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metrolist.music.R
import com.metrolist.music.unblock.Unblocker

/**
 * The no-filter connection at a glance: a glowing dot in the top bar.
 * Green = music plays (own connection or a server), red pulsing = finding
 * a server, red = no server works. Tapping opens the connection page.
 * Hidden when the feature is off.
 */
@Composable
fun UnblockDot(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val state by Unblocker.state.collectAsState()
    if (state is Unblocker.State.Off) return
    val busy = state is Unblocker.State.Searching || state is Unblocker.State.Checking
    val ok = state is Unblocker.State.Connected || state is Unblocker.State.Direct
    val color = if (ok) Color(0xFF22E07A) else Color(0xFFFF3B47)
    val pulse =
        if (busy) {
            val t = rememberInfiniteTransition(label = "unblock")
            t.animateFloat(1f, 0.35f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse").value
        } else {
            1f
        }
    val description = stringResource(R.string.jix_unblock_title)
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .semantics { contentDescription = description },
    ) {
        // Halo
        Box(
            Modifier
                .size(22.dp)
                .scale(if (busy) 1.6f - pulse * 0.6f else 1f)
                .alpha(0.30f * pulse)
                .clip(CircleShape)
                .background(color),
        )
        Box(
            Modifier
                .size(12.dp)
                .shadow(8.dp, CircleShape, ambientColor = color, spotColor = color)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.55f + 0.45f * pulse)),
        )
    }
}
