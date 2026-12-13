package com.scell.moonlight.desktop.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged

@Stable
class TextInputFocusTracker {
    private var activeTokens by mutableStateOf(emptySet<Any>())

    val isFocused: Boolean
        get() = activeTokens.isNotEmpty()

    fun setFocused(token: Any, focused: Boolean) {
        activeTokens = if (focused) {
            activeTokens + token
        } else {
            activeTokens - token
        }
    }
}

val LocalTextInputFocus = compositionLocalOf<TextInputFocusTracker?> { null }

/**
 * Marks a text input as active in [LocalTextInputFocus] while focused and cleans up on dispose
 * so global single-key/arrow playback shortcuts yield to text editing.
 */
fun Modifier.trackTextInputFocus(): Modifier = composed {
    val tracker = LocalTextInputFocus.current ?: return@composed this
    val token = remember { Any() }
    DisposableEffect(tracker) {
        onDispose { tracker.setFocused(token, false) }
    }
    this.onFocusChanged { state ->
        tracker.setFocused(token, state.isFocused || state.hasFocus)
    }
}
