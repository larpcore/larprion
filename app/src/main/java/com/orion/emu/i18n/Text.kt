package com.orion.emu.i18n

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.times
import androidx.compose.material3.Text as MaterialText

/**
 * Material's Text, with the words put into the chosen language first ([Tr]). Every screen imports this one in place of Material's,
 * so a text written in English in the code arrives on the screen in the user's language, and one that is not in the catalog
 * (a game's name, a path, a number) arrives as it is.
 */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
) {
    val shown = Tr.t(text)
    // a translation is often longer than the English the screen was drawn for: when it does not fit, it gets a smaller size and then
    // another line, so that nothing is cut off. English, and what is not translated (a game's name), keeps its size.
    val fit = shown != text && maxLines != Int.MAX_VALUE
    var step by remember(shown, maxLines) { mutableIntStateOf(0) }
    val (scale, extra) = if (fit) FIT[step] else FIT[0]
    MaterialText(
        text = shown,
        modifier = modifier,
        color = color,
        fontSize = if (fontSize.isSpecified) fontSize * scale else fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = if (lineHeight.isSpecified) lineHeight * scale else lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = if (fit) maxLines + extra else maxLines,
        minLines = minLines,
        onTextLayout = { result ->
            onTextLayout?.invoke(result)
            if (fit && result.hasVisualOverflow && step < FIT.lastIndex) step++
        },
        style = if (scale == 1f) style else style.copy(
            fontSize = if (style.fontSize.isSpecified) style.fontSize * scale else style.fontSize,
            lineHeight = if (style.lineHeight.isSpecified) style.lineHeight * scale else style.lineHeight,
        ),
    )
}

/** The size (as a share of the drawn one) and the lines added, tried in this order while the text still overflows. */
private val FIT = listOf(
    1f to 0, 0.93f to 0, 0.86f to 0, 0.8f to 0, 0.8f to 1, 0.76f to 1, 0.76f to 2,
)

/** Styled text is passed on as it is: its words are not in the catalog as one piece. */
@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    inlineContent: Map<String, InlineTextContent> = mapOf(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
) {
    MaterialText(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        inlineContent = inlineContent,
        onTextLayout = onTextLayout,
        style = style,
    )
}
