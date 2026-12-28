package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors

/**
 * iOS 26's search field (`.searchable`): a 44-high capsule, the magnifier 16 in, the text and
 * placeholder 17pt, and the filled "x" to clear once there is text. Material's TextField has a
 * 56 minimum height, which made every search bar a third taller than the iPhone's. While it has
 * focus, Cancel beside it clears the search and closes the keyboard (iOS d063b897 PinnedListHeader).
 */
@Composable
fun IosSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    /** Set where the field is opened by a button: it takes the
     *  keyboard as it appears, and Cancel, always there, closes it. */
    onCancel: (() -> Unit)? = null,
    /** False where the field always shows and its "x" is enough (Chats' search, iOS 0cfb9cd4). */
    showsCancel: Boolean = true,
) {
    val colors = LocalAppColors.current
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    if (onCancel != null) {
        // once: not again when the list comes back from a chat with the search still open
        var asked by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            if (!asked) {
                asked = true
                runCatching { focusRequester.requestFocus() }
            }
        }
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = colors.textPrimary, fontSize = 17.sp),
        cursorBrush = SolidColor(KaspaTeal),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false),
        modifier = Modifier
            .weight(1f)
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .height(44.dp)
            .clip(RoundedCornerShape(50))
            .background(if (colors.background == Color.White) Color(0xFFEEEEEF) else colors.surface), // iOS on a white page: a shade darker than its cards
        decorationBox = { inner ->
            Row(
                modifier = Modifier.padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(7.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(placeholder, color = colors.textTertiary, fontSize = 17.sp, maxLines = 1)
                    }
                    inner()
                }
                if (value.isNotEmpty()) {
                    Icon(
                        Icons.Default.Cancel,
                        contentDescription = stringResource(R.string.clear_search),
                        tint = colors.textSecondary,
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .clickable { onValueChange("") },
                    )
                }
            }
        },
    )
    if (showsCancel && (focused || onCancel != null)) {
        Text(
            stringResource(R.string.cancel),
            color = KaspaTeal,
            fontSize = 17.sp,
            modifier = Modifier.clickable {
                onValueChange("")
                focusManager.clearFocus()
                onCancel?.invoke()
            },
        )
    }
    }
}

/** Scrolling this list closes the keyboard, and leaves the search as typed (iOS
 *  `.scrollDismissesKeyboard(.immediately)`). [downOnly]: only a swipe down does (iOS `.interactively`). */
@Composable
fun Modifier.dismissKeyboardOnScroll(downOnly: Boolean = false): Modifier {
    val focusManager = LocalFocusManager.current
    val connection = remember(focusManager, downOnly) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val swiped = if (downOnly) available.y > 0f else available.y != 0f
                if (source == NestedScrollSource.Drag && swiped) focusManager.clearFocus()
                return Offset.Zero
            }
        }
    }
    return nestedScroll(connection)
}
