package org.openblocker.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openblocker.android.Blocker
import org.openblocker.android.R
import org.openblocker.android.core.Block
import org.openblocker.android.core.BlockList
import org.openblocker.android.core.UnlockStyle
import org.openblocker.android.core.endOfDay
import org.openblocker.android.core.insertedCharacters
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Ends a block early, after typing a long text. Fills the screen, because the keyboard takes half of it. */
@Composable
fun UnlockScreen(blocker: Blocker, list: BlockList, block: Block, onClose: () -> Unit) {
    // Kept while the phone is turned, along with what has been typed.
    val language = stringResource(R.string.texts_language)
    val name = names(LocalContext.current, blocker, list).firstOrNull().orEmpty() // all of them could be a lot to type
    val text = rememberSaveable { createText(blocker, list, block, language, name) }
    val typed = rememberTextFieldState()
    var pasted by remember { mutableStateOf(false) }

    val answer = typed.text
    val correct = text.commonPrefixWith(answer).length
    val done = text.contentEquals(answer)

    BackHandler(onBack = onClose)
    fun unlock() {
        if (text.contentEquals(typed.text) && blocker.update { state -> state.edit(list.id) { it.unlock(System.currentTimeMillis()) } }) onClose()
    }

    Surface(color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            // On a phone held sideways, the keyboard leaves room for the text field and two lines.
            val cramped = maxHeight < 300.dp
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = if (cramped) 4.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (cramped) 4.dp else 12.dp),
            ) {
                if (!cramped) {
                    Text(
                        stringResource(R.string.unlock_title, shortName(LocalContext.current, blocker, list)),
                        maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    )
                }
                Challenge(text, answer.length, correct, monospace = list.unlockText.style == UnlockStyle.RANDOM, cramped, Modifier.weight(1f))
                val focus = remember { FocusRequester() }
                LaunchedEffect(focus) { focus.requestFocus() }
                OutlinedTextField(
                    state = typed,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    placeholder = { Text(stringResource(R.string.start_typing)) },
                    supportingText = if (pasted) ({ Text(stringResource(R.string.only_typing), color = Amber) }) else null,
                    isError = answer.length > correct,
                    inputTransformation = remember { OnlyTyping { pasted = it } },
                    // As for a password: no suggestions, corrections or swiping, just letters.
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Password, ImeAction.Done),
                    onKeyboardAction = { if (done) unlock() else it() },
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = if (cramped) 1 else 2),
                )
                if (!cramped) {
                    LinearProgressIndicator(
                        progress = { correct.toFloat() / text.length },
                        modifier = Modifier.fillMaxWidth(),
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        drawStopIndicator = {},
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onClose, Modifier.weight(1f)) { Text(stringResource(R.string.keep_blocking)) }
                        Button(
                            onClick = ::unlock,
                            modifier = Modifier.weight(1f),
                            enabled = done,
                            colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError),
                        ) { Text(stringResource(R.string.unlock)) }
                    }
                }
            }
        }
    }
}

/** The text to type: what's right so far in green, what's wrong in red, and always scrolled to where you are. */
@Composable
private fun Challenge(text: String, typed: Int, correct: Int, monospace: Boolean, cramped: Boolean, modifier: Modifier) {
    val scroll = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var top by remember { mutableIntStateOf(0) }
    val line = layout?.getLineForOffset(correct.coerceAtMost(text.length)) ?: 0
    LaunchedEffect(line, top, cramped) {
        // The line before stays visible if there's room; at the start, so does the explanation.
        val first = if (cramped) line else line - 1
        val target = if (line == 0) 0f else top + (layout?.getLineTop(first) ?: 0f)
        scroll.animateScrollTo(target.toInt())
    }

    val colors = MaterialTheme.colorScheme
    val shown = buildAnnotatedString {
        val wrongUntil = typed.coerceIn(correct, text.length)
        withStyle(SpanStyle(color = colors.tertiary)) { append(text.substring(0, correct)) }
        withStyle(SpanStyle(color = colors.error, textDecoration = TextDecoration.Underline)) { append(text.substring(correct, wrongUntil)) }
        if (wrongUntil < text.length) {
            val next = if (wrongUntil == correct) SpanStyle(color = colors.onPrimaryContainer, background = colors.primaryContainer) else SpanStyle(Color.Unspecified)
            withStyle(next) { append(text[wrongUntil]) }
            append(text.substring(wrongUntil + 1))
        }
    }
    val content = @Composable {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
            if (!cramped) {
                Text(
                    stringResource(R.string.unlock_text),
                    Modifier.padding(bottom = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            Text(
                shown,
                Modifier.onPlaced { top = it.positionInParent().y.toInt() },
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = if (monospace) FontFamily.Monospace else null,
                onTextLayout = { layout = it },
            )
        }
    }
    if (cramped) Box(modifier) { content() } else Card(modifier) { content() }
}

/** Refuses whatever puts in more than one character at once: pasting, dictating, a keyboard's suggestions. */
private class OnlyTyping(private val onEdit: (refused: Boolean) -> Unit) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val refused = insertedCharacters(originalText, asCharSequence()) > 1
        if (refused || '\n' in asCharSequence()) revertAllChanges()
        onEdit(refused)
    }
}

private fun createText(blocker: Blocker, list: BlockList, block: Block, language: String, name: String): String {
    val now = System.currentTimeMillis()
    // A block without an end: the sentences talk about the rest of today.
    val end = block.endsAt ?: endOfDay(now)
    // Not in the phone's own format, which can contain characters that no keyboard has.
    val until = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).format(Instant.ofEpochMilli(end).atZone(ZoneId.systemDefault()))
    return blocker.unlockTexts.create(list.unlockText, language, name, minutesLeft = (end - now) / 60_000, until)
}
