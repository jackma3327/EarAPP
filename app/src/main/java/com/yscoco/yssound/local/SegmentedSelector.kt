package com.yscoco.yssound.local

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 分段选择器（Segmented Control）。
 *
 * 用于「耳机侧」「按键手势」这类 2~4 项的枚举选择，比 Spinner 少一次点击、
 * 且所有选项一眼可见。样式统一：容器 #F3F4F6 圆角 12dp，选中项品牌色填充圆角 10dp。
 */
class SegmentedSelector @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val itemViews = mutableListOf<TextView>()
    private var currentIndex = 0

    /** 选中项变化回调；[notify] 为 false 时不触发（用于程序化设置）。 */
    var onSelected: ((Int) -> Unit)? = null

    val selectedIndex: Int get() = currentIndex

    init {
        orientation = HORIZONTAL
        setBackgroundResource(R.drawable.bg_segment_container)
        val pad = dp(4)
        setPadding(pad, pad, pad, pad)
    }

    fun setOptions(labels: List<String>, selected: Int = 0) {
        removeAllViews()
        itemViews.clear()
        labels.forEachIndexed { index, label ->
            val view = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                isSingleLine = true
                setPadding(dp(8), dp(9), dp(8), dp(9))
                setBackgroundResource(R.drawable.bg_segment_item)
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = if (index == 0) 0 else dp(2)
                }
                setOnClickListener {
                    if (currentIndex != index) {
                        setSelection(index, notify = true)
                    }
                }
            }
            itemViews.add(view)
            addView(view)
        }
        setSelection(selected.coerceIn(0, (labels.size - 1).coerceAtLeast(0)), notify = false)
    }

    fun setSelection(index: Int, notify: Boolean = false) {
        if (itemViews.isEmpty()) return
        val safe = index.coerceIn(0, itemViews.lastIndex)
        currentIndex = safe
        itemViews.forEachIndexed { i, view ->
            view.isSelected = i == safe
            view.setTextColor(
                if (i == safe) resources.getColor(R.color.text_on_brand)
                else resources.getColor(R.color.text_secondary)
            )
        }
        if (notify) onSelected?.invoke(safe)
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics)
            .toInt()
}
