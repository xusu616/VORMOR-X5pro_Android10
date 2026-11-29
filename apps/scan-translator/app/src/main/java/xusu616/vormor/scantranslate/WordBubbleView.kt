package xusu616.vormor.scantranslate

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/** Lightweight wrapping tokens; buttons are created only when result text changes. */
class WordBubbleView @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : ViewGroup(context, attributes) {
    var onWordClick: (View, String) -> Unit = { _, _ -> }
    private var displayed = ""
    private var tokens: List<String> = emptyList()
    private var pageStart = 0

    fun setText(value: String) {
        if (value == displayed) return
        displayed = value
        tokens = Regex("""[A-Za-z]+(?:['’-][A-Za-z]+)*|[^A-Za-z\s]+|\n""").findAll(value).map { it.value }.toList()
        pageStart = 0
        renderTokens()
    }

    private fun renderTokens() {
        removeAllViews()
        val pageEnd = minOf(pageStart + PAGE_SIZE, tokens.size)
        if (pageStart > 0) addPageButton("上一段") { pageStart -= PAGE_SIZE; renderTokens() }
        for (index in pageStart until pageEnd) {
            val token = tokens[index]
            if (token == "\n") {
                addView(View(context).apply { tag = "break" }, LayoutParams(0, 0))
                continue
            }
            val word = token.first().isLetter() && token.first().code < 128
            val child = Ui.text(context, token, 17f).apply {
                if (word) {
                    background = Ui.card(Color.rgb(226, 237, 228))
                    setPadding(Ui.dp(context, 8), Ui.dp(context, 4), Ui.dp(context, 8), Ui.dp(context, 4))
                    isClickable = true; isFocusable = true; contentDescription = "单词 $token"
                    setOnClickListener { onWordClick(it, token) }
                }
            }
            addView(child, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        if (pageEnd < tokens.size) addPageButton("下一段") {
            pageStart += PAGE_SIZE
            renderTokens()
        }
        requestLayout()
    }

    private fun addPageButton(label: String, action: () -> Unit) {
        addView(Ui.button(context, label).apply { setOnClickListener { action() } }, LayoutParams(LayoutParams.WRAP_CONTENT, Ui.dp(context, 36)))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val available = width - paddingLeft - paddingRight
        val gap = Ui.dp(context, 5)
        var x = 0; var y = paddingTop; var rowHeight = 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            measureChild(child, MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST), heightMeasureSpec)
            if (child.tag == "break" || (x > 0 && x + child.measuredWidth > available)) { x = 0; y += rowHeight + gap; rowHeight = 0 }
            x += child.measuredWidth + gap; rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
        setMeasuredDimension(width, resolveSize(y + rowHeight + paddingBottom, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val available = right - left - paddingRight
        val gap = Ui.dp(context, 5)
        var x = paddingLeft; var y = paddingTop; var rowHeight = 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.tag == "break" || (x > paddingLeft && x + child.measuredWidth > available)) { x = paddingLeft; y += rowHeight + gap; rowHeight = 0 }
            child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            x += child.measuredWidth + gap; rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
    }
    companion object { private const val PAGE_SIZE = 80 }
}
