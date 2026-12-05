package moe.shizuku.manager.manage

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.core.graphics.createBitmap
import java.util.concurrent.ConcurrentHashMap

/**
 * The switch's own icon, in a shape a tile and a widget can use.
 *
 * The Labs screen draws these as Compose images ([LabSwitch.image]); a tile needs a bitmap and a widget needs one too,
 * and neither can be had from a Compose image without drawing it. Drawing it from the very vector the screen uses is
 * what keeps the two identical: a copy of an icon is a copy that drifts, and these are the same marks on the same
 * screen.
 */
object SwitchIcon {

    private val cache = ConcurrentHashMap<Int, Bitmap>()

    /** [image] drawn [sizePx] square in white, or a cached copy of it. */
    fun bitmap(image: ImageVector, sizePx: Int): Bitmap {
        val key = image.name.hashCode() * 31 + sizePx
        return cache.getOrPut(key) { render(image, sizePx) }
    }

    private fun render(image: ImageVector, sizePx: Int): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)

        // The vector's own coordinate space onto the bitmap, the whole of it: the icons are built
        // for a viewport that is not always 24 by 24.
        canvas.scale(sizePx / image.viewportWidth, sizePx / image.viewportHeight)

        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                style = Paint.Style.FILL
            }

        draw(canvas, image.root, paint, Matrix())
        return bitmap
    }

    private fun draw(canvas: Canvas, group: VectorGroup, paint: Paint, parent: Matrix) {
        val matrix = Matrix(parent)
        if (group.translationX != 0f || group.translationY != 0f) {
            matrix.postTranslate(group.translationX, group.translationY)
        }
        if (group.rotation != 0f) {
            matrix.postRotate(group.rotation, group.pivotX, group.pivotY)
        }
        if (group.scaleX != 1f || group.scaleY != 1f) {
            matrix.postScale(group.scaleX, group.scaleY, group.pivotX, group.pivotY)
        }

        for (child: VectorNode in group) {
            when (child) {
                is VectorGroup -> draw(canvas, child, paint, matrix)
                is VectorPath -> draw(canvas, child, paint, matrix)
            }
        }
    }

    private fun draw(canvas: Canvas, path: VectorPath, paint: Paint, matrix: Matrix) {
        val tracer = Tracer()
        path.pathData.forEach(tracer::trace)

        val transformed = Path(tracer.outline)
        transformed.transform(matrix)
        canvas.drawPath(transformed, paint)
    }

    /** Follows a vector's path commands onto a [Path], keeping the absolute pen position the relative ones need. */
    private class Tracer {
        val outline = Path()
        private var x = 0f
        private var y = 0f
        private var startX = 0f
        private var startY = 0f

        // The last control point, kept for the reflective segments: S and T name only the end, and
        // the control they are missing is the mirror of the one before.
        private var controlX = 0f
        private var controlY = 0f
        private var hadCurve = false

        fun trace(node: PathNode) {
            when (node) {
                is PathNode.MoveTo -> moveTo(node.x, node.y)
                is PathNode.RelativeMoveTo -> moveTo(x + node.dx, y + node.dy)
                is PathNode.LineTo -> lineTo(node.x, node.y)
                is PathNode.RelativeLineTo -> lineTo(x + node.dx, y + node.dy)
                is PathNode.HorizontalTo -> lineTo(node.x, y)
                is PathNode.RelativeHorizontalTo -> lineTo(x + node.dx, y)
                is PathNode.VerticalTo -> lineTo(x, node.y)
                is PathNode.RelativeVerticalTo -> lineTo(x, y + node.dy)
                is PathNode.CurveTo -> cubicTo(node.x1, node.y1, node.x2, node.y2, node.x3, node.y3)
                is PathNode.RelativeCurveTo ->
                    cubicTo(x + node.dx1, y + node.dy1, x + node.dx2, y + node.dy2, x + node.dx3, y + node.dy3)
                is PathNode.ReflectiveCurveTo -> cubicTo(reflectedX(), reflectedY(), node.x1, node.y1, node.x2, node.y2)
                is PathNode.RelativeReflectiveCurveTo ->
                    cubicTo(reflectedX(), reflectedY(), x + node.dx1, y + node.dy1, x + node.dx2, y + node.dy2)
                is PathNode.QuadTo -> quadTo(node.x1, node.y1, node.x2, node.y2)
                is PathNode.RelativeQuadTo -> quadTo(x + node.dx1, y + node.dy1, x + node.dx2, y + node.dy2)
                is PathNode.ReflectiveQuadTo -> quadTo(reflectedX(), reflectedY(), node.x, node.y)
                is PathNode.RelativeReflectiveQuadTo -> quadTo(reflectedX(), reflectedY(), x + node.dx, y + node.dy)
                // No Material icon in this app's set uses one; a straight line to the end is the
                // least wrong thing to draw if one ever does.
                is PathNode.ArcTo -> lineTo(node.arcStartX, node.arcStartY)
                is PathNode.RelativeArcTo -> lineTo(x + node.arcStartDx, y + node.arcStartDy)
                is PathNode.Close -> close()
            }
        }

        private fun reflectedX(): Float = if (hadCurve) 2 * x - controlX else x

        private fun reflectedY(): Float = if (hadCurve) 2 * y - controlY else y

        private fun moveTo(toX: Float, toY: Float) {
            outline.moveTo(toX, toY)
            x = toX
            y = toY
            startX = toX
            startY = toY
            hadCurve = false
        }

        private fun lineTo(toX: Float, toY: Float) {
            outline.lineTo(toX, toY)
            x = toX
            y = toY
            hadCurve = false
        }

        @Suppress("LongParameterList") // a cubic is its two control points and its end
        private fun cubicTo(c1x: Float, c1y: Float, c2x: Float, c2y: Float, toX: Float, toY: Float) {
            outline.cubicTo(c1x, c1y, c2x, c2y, toX, toY)
            curveEnd(c2x, c2y, toX, toY)
        }

        private fun quadTo(cx: Float, cy: Float, toX: Float, toY: Float) {
            outline.quadTo(cx, cy, toX, toY)
            curveEnd(cx, cy, toX, toY)
        }

        private fun curveEnd(cx: Float, cy: Float, toX: Float, toY: Float) {
            controlX = cx
            controlY = cy
            x = toX
            y = toY
            hadCurve = true
        }

        private fun close() {
            outline.close()
            x = startX
            y = startY
            hadCurve = false
        }
    }
}
