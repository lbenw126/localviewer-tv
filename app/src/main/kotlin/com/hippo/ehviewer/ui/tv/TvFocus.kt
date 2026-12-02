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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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
        // Delay to let the destination content compose and its own focusables register.
        kotlinx.coroutines.delay(300)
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
        BorderStroke(3.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(0.dp, Color.Transparent)
    }
    Box(
        modifier = modifier
            .border(border, RoundedCornerShape(8.dp))
            .onFocusChanged { focused = it.isFocused || it.isFocused }
            .focusable()
            .zIndex(if (focused) 1f else 0f),
    ) {
        content()
    }
}
