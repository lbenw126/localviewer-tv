/*
 * TV focus navigation enhancements for Android TV remote (D-pad).
 * Compose Material3 already supports D-pad focus movement; this file adds:
 *  - a globally visible focus indicator (thick border) for TV
 *  - initial focus capture so the remote is usable right after launch
 * All logic is guarded to be harmless on touch devices.
 */
package com.hippo.ehviewer.ui.tv

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * Wraps TV content with an invisible focus anchor that grabs initial focus on launch,
 * so D-pad presses immediately move focus to the first interactive element instead of
 * doing nothing. Harmless on touch devices.
 */
@Composable
fun TvInitialFocus(content: @Composable () -> Unit) {
    val anchor = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // Longer delay so the destination's own focus requesters (reader, search bar)
        // win first; the anchor only fills in when nothing else grabbed focus, avoiding
        // the first D-pad press being swallowed by a competing requestFocus().
        kotlinx.coroutines.delay(600)
        runCatching { anchor.requestFocus() }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        content()
        Box(
            modifier = Modifier
                .sizeTvAnchor()
                .focusRequester(anchor)
                .focusable()
                .onPreviewKeyEvent {
                    // Allow D-pad / OK to propagate to Compose's own focus system.
                    false
                },
        )
    }
}

private fun Modifier.sizeTvAnchor() = this.then(
    Modifier.size(1.dp).background(Color.Transparent),
)

/**
 * Modifier extension that draws a thick focus ring + soft highlight when the host
 * composable (an already-focusable card) gains focus. Unlike [TvFocusableItem] this
 * does not add a second focusable node, so it is safe to append to cards that are
 * already clickable/focusable. Use via `Modifier.tvFocusRing()`.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.tvFocusRing(): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val ringColor = MaterialTheme.colorScheme.primary
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
    this
        // isFocused for a focusable card hasFocus for a non-focusable Row whose child holds focus
        .onFocusChanged { focused = it.isFocused || it.hasFocus }
        // Draw AFTER content so an opaque card containerColor cannot hide the ring.
        .drawWithContent {
            drawContent()
            if (focused) {
                val stroke = 4.dp.toPx()
                val r = CornerRadius(12.dp.toPx())
                val half = stroke / 2
                drawRoundRect(
                    color = highlight,
                    cornerRadius = r,
                )
                drawRoundRect(
                    color = ringColor,
                    topLeft = Offset(half, half),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = r,
                    style = Stroke(width = stroke),
                )
            }
        }
        .zIndex(if (focused) 1f else 0f)
}

/**
 * A focus-aware item wrapper that draws a visible border when focused — useful for
 * grid/list cells on TV where the default ripple is hard to see from a distance.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvFocusableItem(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val border = if (focused) {
        BorderStroke(4.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(0.dp, Color.Transparent)
    }
    val bg = if (focused) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent
    Box(
        modifier = modifier
            .background(bg, RoundedCornerShape(12.dp))
            .border(border, RoundedCornerShape(12.dp))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .zIndex(if (focused) 1f else 0f),
    ) {
        content()
    }
}
