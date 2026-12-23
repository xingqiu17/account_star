package com.asterfall.accountbook.feature.entry

internal data class KeyboardMetrics(
    val columns: Int,
    val keyHeightDp: Int,
    val fontSp: Int,
    val rowGapDp: Int,
    val colGapDp: Int
)

private val regularKeyboard = KeyboardMetrics(3, 54, 22, 5, 6)
private val shortKeyboard = KeyboardMetrics(6, 44, 18, 3, 5)
private val narrowKeyboard = KeyboardMetrics(3, 44, 19, 3, 4)
private const val REGULAR_HEIGHT_DP = 560f
private const val SIX_COLUMN_WIDTH_DP = 317f
private const val FULL_GAP_WIDTH_DP = 342f

internal fun amountKeyboardMetrics(
    availableHeightDp: Float,
    availableWidthDp: Float
): KeyboardMetrics = when {
    availableHeightDp >= REGULAR_HEIGHT_DP -> regularKeyboard
    availableWidthDp < SIX_COLUMN_WIDTH_DP -> narrowKeyboard
    availableWidthDp < FULL_GAP_WIDTH_DP -> shortKeyboard.copy(colGapDp = 2)
    else -> shortKeyboard
}
