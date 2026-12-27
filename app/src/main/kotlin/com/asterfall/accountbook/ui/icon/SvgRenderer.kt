@file:Suppress("MagicNumber")

package com.asterfall.accountbook.ui.icon

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt

internal fun SvgDocument.render(): Bitmap {
    val width = viewBox[2]
    val height = viewBox[3]
    val w = root.lengths["width"] ?: width
    val h = root.lengths["height"] ?: height
    val factor = 768f / maxOf(w, h)
    val image =
        createBitmap(maxOf(1, (w * factor).roundToInt()), maxOf(1, (h * factor).roundToInt()))
    val canvas = Canvas(image)
    val scale = minOf(image.width / width, image.height / height)
    canvas.translate((image.width - width * scale) / 2, (image.height - height * scale) / 2)
    canvas.scale(scale, scale)
    canvas.translate(-viewBox[0], -viewBox[1])
    root.draw(canvas)
    return image
}

private fun SvgNode.draw(canvas: Canvas) {
    if (opacity == 0f) return
    val checkpoint = if (opacity < 1f) {
        canvas.saveLayerAlpha(null, (255 * opacity).roundToInt())
    } else {
        canvas.save()
    }
    if (name == "g" || name == "svg") {
        children.forEach { it.draw(canvas) }
    } else {
        drawShape(canvas)
    }
    canvas.restoreToCount(checkpoint)
}

private fun SvgNode.drawShape(canvas: Canvas) {
    val shape = shape() ?: return
    canvas.concat(Matrix().apply { setValues(matrix.values) })
    if (style["fill-rule"] == "evenodd") shape.fillType = Path.FillType.EVEN_ODD
    if (name != "line") paint("fill", "black")?.let { canvas.drawPath(shape, it) }
    stroke()?.let { canvas.drawPath(shape, it) }
}

private fun SvgNode.stroke() = paint("stroke", "none")?.also {
    it.style = Paint.Style.STROKE
    it.strokeWidth = style["stroke-width"]?.scalar() ?: 1f
    it.strokeJoin = Paint.Join.valueOf(style["stroke-linejoin"]?.uppercase() ?: "MITER")
    it.strokeCap = Paint.Cap.valueOf(style["stroke-linecap"]?.uppercase() ?: "BUTT")
}?.takeIf { it.strokeWidth > 0 }

private fun SvgNode.paint(key: String, fallback: String): Paint? {
    val argb = svgColor(style[key] ?: fallback) ?: return null
    return Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb
        alpha = (alpha * (this@paint.style["$key-opacity"]?.scalar() ?: 1f)).roundToInt()
    }
}

private fun SvgNode.shape(): Path? {
    fun n(key: String) = lengths[key] ?: 0f
    val dir = Path.Direction.CW
    val x = n("cx")
    val y = n("cy")
    val rx = n("rx")
    val ry = n("ry")
    return when (name) {
        "circle" -> Path().apply { addCircle(x, y, n("r"), dir) }

        "ellipse" -> Path().apply { addOval(x - rx, y - ry, x + rx, y + ry, dir) }

        "rect" -> Path().apply {
            addRoundRect(
                n("x"),
                n("y"),
                n("x") + n("width"),
                n("y") + n("height"),
                lengths["rx"] ?: ry,
                lengths["ry"] ?: rx,
                dir
            )
        }

        "line" -> Path().apply {
            moveTo(n("x1"), n("y1"))
            lineTo(n("x2"), n("y2"))
        }

        else -> path?.let(PathParser::createPathFromPathData)
    }
}
