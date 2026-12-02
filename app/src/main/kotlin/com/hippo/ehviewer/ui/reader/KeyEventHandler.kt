package com.hippo.ehviewer.ui.reader

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

fun Modifier.keyEventHandler(
    volumeKeysEnabled: () -> Boolean,
    volumeKeysInverted: () -> Boolean,
    movePrevious: () -> Unit,
    moveNext: () -> Unit,
    volumePrevious: () -> Unit = movePrevious,
    volumeNext: () -> Unit = moveNext,
) = onPreviewKeyEvent {
    if (it.type == KeyEventType.KeyDown) {
        when (it.key) {
            // TV remote: Left/Right are the natural prev/next page keys. Up/Down kept
            // for backward compatibility and for webtoon vertical scroll.
            Key.DirectionLeft, Key.DirectionUp, Key.PageUp -> movePrevious()
            Key.DirectionRight, Key.DirectionDown, Key.PageDown -> moveNext()
            Key.VolumeUp if volumeKeysEnabled() -> if (volumeKeysInverted()) volumeNext() else volumePrevious()
            Key.VolumeDown if volumeKeysEnabled() -> if (volumeKeysInverted()) volumePrevious() else volumeNext()
            else -> return@onPreviewKeyEvent false
        }
        true
    } else {
        false
    }
}
