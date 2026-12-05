package com.orbit.productivity.ui.notes

import android.content.Context
import android.content.ClipboardManager
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.Spannable
import android.text.TextUtils
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.AbsoluteSizeSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import com.orbit.productivity.domain.model.BlockKind
import com.orbit.productivity.domain.model.InlineFormat
import com.orbit.productivity.domain.model.NoteBlock
import com.orbit.productivity.domain.model.TextSelection
import com.orbit.productivity.domain.usecase.NoteDocumentEditor
import kotlin.math.roundToInt

/** Android owns selection, clipboard, IME composition and text entry; the domain owns the document. */
class RichBlockEditText(context: Context) : EditText(context) {
    var blockId: String = ""
    var replace: ((TextSelection, String) -> Unit)? = null
    var richPaste: ((TextSelection, String, List<InlineFormat>) -> Unit)? = null
    var selectionChanged: ((TextSelection) -> Unit)? = null
    var enter: (() -> Unit)? = null
    var backspaceAtStart: (() -> Unit)? = null
    private var rendering = false
    private var rendered: NoteBlock? = null
    private var focusToken = -1L
    private val watcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            if (!rendering && s != null) replace?.invoke(TextSelection(blockId, start, start + before), s.subSequence(start, start + count).toString())
        }
        override fun afterTextChanged(s: Editable?) = Unit
    }
    init {
        setTextColor(Color.WHITE)
        setHintTextColor(Color.rgb(184, 184, 184))
        setBackgroundColor(Color.TRANSPARENT)
        setPadding(0, 8, 0, 8)
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        minHeight = (48 * resources.displayMetrics.density).toInt()
        setSelectAllOnFocus(false)
        addTextChangedListener(watcher)
        onFocusChangeListener = android.view.View.OnFocusChangeListener { _, focused ->
            if (focused && !rendering) notifySelection()
        }
    }
    private fun notifySelection() {
        if (blockId.isNotEmpty() && selectionStart >= 0) selectionChanged?.invoke(TextSelection(blockId, selectionStart, selectionEnd))
    }
    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (!rendering && hasFocus() && selStart >= 0 && blockId.isNotEmpty()) {
            selectionChanged?.invoke(TextSelection(blockId, selStart, selEnd))
        }
    }
    private fun consumeBackspace(): Boolean {
        if (selectionStart == 0 && selectionEnd == 0 && backspaceAtStart != null) { backspaceAtStart?.invoke(); return true }
        return false
    }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) { enter?.invoke(); return true }
        if (keyCode == KeyEvent.KEYCODE_DEL && consumeBackspace()) return true
        return super.onKeyDown(keyCode, event)
    }
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) return true
        return super.onKeyUp(keyCode, event)
    }
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val target = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(target, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (text?.toString() == "\n") { enter?.invoke(); return true }
                return super.commitText(text, newCursorPosition)
            }
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0 && afterLength == 0 && consumeBackspace()) return true
                return super.deleteSurroundingText(beforeLength, afterLength)
            }
            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0 && afterLength == 0 && consumeBackspace()) return true
                return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
            }
            override fun performEditorAction(editorAction: Int): Boolean {
                if (editorAction == EditorInfo.IME_ACTION_NONE) { enter?.invoke(); return true }
                return super.performEditorAction(editorAction)
            }
        }
    }
    override fun onTextContextMenuItem(id: Int): Boolean {
        if ((id == android.R.id.paste || id == android.R.id.pasteAsPlainText) && richPaste != null) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = clipboard.primaryClip ?: return false
            if (clip.itemCount == 0) return false
            val pasted = clip.getItemAt(0).coerceToStyledText(context) ?: return false
            val formats = if (id == android.R.id.pasteAsPlainText || pasted !is Spanned) emptyList() else supportedFormats(pasted)
            richPaste?.invoke(TextSelection(blockId, selectionStart.coerceAtLeast(0), selectionEnd.coerceAtLeast(0)), pasted.toString(), formats)
            return true
        }
        return super.onTextContextMenuItem(id)
    }

    private fun supportedFormats(value: Spanned): List<InlineFormat> {
        val formats = mutableListOf<InlineFormat>()
        value.getSpans(0, value.length, StyleSpan::class.java).forEach { span ->
            formats += InlineFormat(value.getSpanStart(span), value.getSpanEnd(span),
                bold = span.style and Typeface.BOLD != 0, italic = span.style and Typeface.ITALIC != 0)
        }
        value.getSpans(0, value.length, UnderlineSpan::class.java).forEach { span ->
            formats += InlineFormat(value.getSpanStart(span), value.getSpanEnd(span), underline = true)
        }
        val spPixels = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)
        value.getSpans(0, value.length, AbsoluteSizeSpan::class.java).forEach { span ->
            val pixels = if (span.dip) span.size * resources.displayMetrics.density else span.size.toFloat()
            formats += InlineFormat(value.getSpanStart(span), value.getSpanEnd(span), sizeSp = (pixels / spPixels).roundToInt().coerceIn(10, 40))
        }
        return NoteDocumentEditor.normalize(NoteBlock(text = value.toString(), formats = formats)).formats
    }

    fun render(block: NoteBlock, selection: TextSelection?, requestFocusToken: Long) {
        rendering = true
        try {
            blockId = block.id
            val externalTextChange = !TextUtils.equals(text, block.text)
            if (externalTextChange) {
                val oldStart = selectionStart.coerceAtLeast(0)
                val oldEnd = selectionEnd.coerceAtLeast(0)
                setText(block.text)
                setSelection(oldStart.coerceAtMost(length()), oldEnd.coerceAtMost(length()))
            }
            val previous = rendered
            if (previous?.kind != block.kind || previous?.baseSizeSp != block.baseSizeSp) {
                val base = block.baseSizeSp ?: when (block.kind) { BlockKind.HEADING1 -> 28; BlockKind.HEADING2 -> 22; else -> 16 }
                setTextSize(TypedValue.COMPLEX_UNIT_SP, base.toFloat())
                setTypeface(Typeface.DEFAULT, if (block.kind == BlockKind.HEADING1 || block.kind == BlockKind.HEADING2) Typeface.BOLD else Typeface.NORMAL)
                hint = if (block.kind == BlockKind.HEADING1 || block.kind == BlockKind.HEADING2) "Heading" else "Write something…"
            }
            if (externalTextChange || previous?.formats != block.formats ||
                (previous?.text != block.text && block.formats.isNotEmpty())) {
                val editable = text
                editable.getSpans(0, editable.length, StyleSpan::class.java).forEach(editable::removeSpan)
                editable.getSpans(0, editable.length, UnderlineSpan::class.java).forEach(editable::removeSpan)
                editable.getSpans(0, editable.length, AbsoluteSizeSpan::class.java).forEach(editable::removeSpan)
                for (format in block.formats) {
                    val start = format.start.coerceIn(0, editable.length)
                    val end = format.endExclusive.coerceIn(start, editable.length)
                    if (start == end) continue
                    val flags = Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    val style = when { format.bold && format.italic -> Typeface.BOLD_ITALIC; format.bold -> Typeface.BOLD; format.italic -> Typeface.ITALIC; else -> Typeface.NORMAL }
                    if (style != Typeface.NORMAL) editable.setSpan(StyleSpan(style), start, end, flags)
                    if (format.underline) editable.setSpan(UnderlineSpan(), start, end, flags)
                    format.sizeSp?.let { size ->
                        val pixels = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size.toFloat(), resources.displayMetrics).toInt()
                        editable.setSpan(AbsoluteSizeSpan(pixels, false), start, end, flags)
                    }
                }
            }
            rendered = block
            if (selection?.blockId == block.id && focusToken != requestFocusToken) {
                focusToken = requestFocusToken
                requestFocus()
                setSelection(selection.start.coerceIn(0, length()), selection.end.coerceIn(0, length()))
            }
        } finally { rendering = false }
    }
    fun release() {
        replace = null; richPaste = null; selectionChanged = null; enter = null; backspaceAtStart = null
        onFocusChangeListener = null
        clearFocus()
        removeTextChangedListener(watcher)
    }
}
