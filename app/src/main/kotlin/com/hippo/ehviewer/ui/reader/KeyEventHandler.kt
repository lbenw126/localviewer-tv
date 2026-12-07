package com.hippo.ehviewer.ui.reader

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * TV remote key handling for the reader.
 *
 * - Direction / PageUp-Down keys flip pages only when [pageKeysEnabled] is true.
 *   While the reader menu (app bar) is visible this is false, so D-pad presses reach
 *   Compose's focus system and can move between buttons / slider / back instead of
 *   being swallowed by page turning.
 * - Enter / NumPadEnter / Menu toggle the reader menu, giving the remote a reliable
 *   way to open chrome without tapping a screen region.
 * - Volume keys keep their historic page-turn / gallery-hop behaviour.
 */
fun Modifier.keyEventHandler(
    volumeKeysEnabled: () -> Boolean,
    volumeKeysInverted: () -> Boolean,
    movePrevious: () -> Unit,
    moveNext: () -> Unit,
    volumePrevious: () -> Unit = movePrevious,
    volumeNext: () -> Unit = moveNext,
    pageKeysEnabled: () -> Boolean = { true },
    onToggleMenu: () -> Unit = {},
) = onPreviewKeyEvent {
    if (it.type == KeyEventType.KeyDown) {
        when (it.key) {
            // TV remote: Left/Right are the natural prev/next page keys. Up/Down kept
            // for backward compatibility and for webtoon vertical scroll.
            Key.DirectionLeft, Key.DirectionUp, Key.PageUp -> if (pageKeysEnabled()) {
                movePrevious()
                true
            } else {
                false
            }
            Key.DirectionRight, Key.DirectionDown, Key.PageDown -> if (pageKeysEnabled()) {
                moveNext()
                true
            } else {
                false
            }
            // Confirm opens the menu when chrome is hidden; when chrome is visible we
            // let Enter reach the focused button instead (pageKeysEnabled == false).
            Key.Enter, Key.NumPadEnter -> if (pageKeysEnabled()) {
                onToggleMenu()
                true
            } else {
                false
            }
            // Menu key always toggles chrome, independent of focus.
            Key.Menu -> {
                onToggleMenu()
                true
            }
            Key.VolumeUp if volumeKeysEnabled() -> {
                if (volumeKeysInverted()) volumeNext() else volumePrevious()
                true
            }
            Key.VolumeDown if volumeKeysEnabled() -> {
                if (volumeKeysInverted()) volumePrevious() else volumeNext()
                true
            }
            else -> false
        }
    } else {
        false
    }
}
