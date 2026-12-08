package com.kachat.app.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * SF Symbols that Material has no single icon for, put together from Material's own paths so
 * they tint and size like any other icon.
 */
object IosSymbols {
    /** "lock.shield": a shield outline with a solid lock inside. */
    val LockShield: ImageVector by lazy {
        val builder = ImageVector.Builder(
            name = "LockShield",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        fun addPaths(group: VectorGroup) {
            for (node in group) {
                when (node) {
                    is VectorPath -> builder.addPath(
                        pathData = node.pathData,
                        pathFillType = node.pathFillType,
                        fill = SolidColor(Color.Black),
                    )
                    is VectorGroup -> addPaths(node)
                }
            }
        }
        addPaths(Icons.Outlined.Shield.root)
        builder.addGroup(scaleX = 0.4f, scaleY = 0.4f, pivotX = 12f, pivotY = 11.5f)
        addPaths(Icons.Filled.Lock.root)
        builder.clearGroup()
        builder.build()
    }

    /**
     * "quote.bubble": the speech bubble as an outline (Material ChatBubbleOutline) with the
     * same two quote marks as [QuoteBubbleFill], solid inside it - one even-odd path, so the
     * ring and the marks fill and the space between them stays clear.
     */
    val QuoteBubble: ImageVector by lazy {
        ImageVector.Builder(
            name = "QuoteBubble",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = addPathNodes(
                "M20,2H4c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2z" +
                    "M20,16H5.17L4,17.17V4h16v12z" +
                    "M8.4,13h1.8l1.2,-2.4V7H7.8v3.6h1.8z" +
                    "M13.2,13H15l1.2,-2.4V7h-3.6v3.6h1.8z"
            ),
            pathFillType = PathFillType.EvenOdd,
            fill = SolidColor(Color.Black),
        ).build()
    }

    /**
     * "quote.bubble.fill": a solid speech bubble (Material ChatBubble) with two quote marks
     * (Material FormatQuote at 0.6x about the bubble's centre) cut out of it - one even-odd
     * path, so the marks are holes that show what is behind.
     */
    val QuoteBubbleFill: ImageVector by lazy {
        ImageVector.Builder(
            name = "QuoteBubbleFill",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = addPathNodes(
                "M20,2H4c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2z" +
                    "M8.4,13h1.8l1.2,-2.4V7H7.8v3.6h1.8z" +
                    "M13.2,13H15l1.2,-2.4V7h-3.6v3.6h1.8z"
            ),
            pathFillType = PathFillType.EvenOdd,
            fill = SolidColor(Color.Black),
        ).build()
    }

    /**
     * "wallet.bifold.fill" (iOS's Wallet tab, `AppTab.wallet`): a solid wallet, wider than tall, with a card folded out
     * of its top behind it, and a rounded flap over its right edge set apart by a gap, its snap cut out. Drawn here
     * (Apple's symbol artwork stays on Apple's platforms) to the same shape and proportions, measured off the symbol on
     * a Mac (owner, 2026-12-07: "matches exactly what iPhone has"). The body is clipped around the flap, so the gap is
     * clear whatever is behind.
     */
    val WalletBifoldFill: ImageVector by lazy { walletBifold(filled = true) }

    /** "wallet.bifold": the same wallet as lines, for Kaspa Hub (as iOS draws a tab's symbol unfilled there). */
    val WalletBifold: ImageVector by lazy { walletBifold(filled = false) }

    private fun walletBifold(filled: Boolean): ImageVector {
        // on a 24 grid: the body, the flap over its right edge (and the gap round it), the snap
        val body = floatArrayOf(3.5f, 7.5f, 19.5f, 19.5f, 2.0f)
        // the outline's flap is larger and sits right on the body's edge, as the symbol's does
        val flap = if (filled) floatArrayOf(14.9f, 11.85f, 20.5f, 15.25f, 1.3f) else floatArrayOf(14.15f, 11.4f, 20.6f, 15.75f, 2.0f)
        val gap = if (filled) 0.9f else 0f
        val snapX = 16.75f
        val snapY = 13.55f
        val snapR = if (filled) 0.75f else 0.8f
        val stroke = 1.1f
        // everything but the flap and its gap: the body is drawn inside this (a hole by winding)
        val clip = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            moveTo(0f, 0f); lineTo(24f, 0f); lineTo(24f, 24f); lineTo(0f, 24f); close()
            roundRect(flap[0] - gap, flap[1] - gap, flap[2] + gap, flap[3] + gap, flap[4] + gap, clockwise = false)
        }.nodes
        val builder = ImageVector.Builder(
            name = if (filled) "WalletBifoldFill" else "WalletBifold",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        val black = SolidColor(Color.Black)
        // the card folded out of the top, behind the body
        if (filled) {
            val card = androidx.compose.ui.graphics.vector.PathBuilder().apply {
                moveTo(8.25f, 6.65f)
                lineTo(14.75f, 4.9f)
                quadTo(17.1f, 4.3f, 17.1f, 6.0f)
                lineTo(17.1f, 6.65f)
                close()
            }.nodes
            builder.addPath(pathData = card, fill = black)
        } else {
            val card = androidx.compose.ui.graphics.vector.PathBuilder().apply {
                moveTo(5.2f, 7.7f)
                lineTo(14.9f, 5.2f)
                quadTo(16.5f, 4.8f, 16.5f, 6.4f)
                lineTo(16.5f, 7.6f)
            }.nodes
            builder.addPath(
                pathData = card, stroke = black, strokeLineWidth = stroke,
                strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
                strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
            )
        }
        builder.addGroup(clipPathData = clip)
        val inset = if (filled) 0f else stroke / 2
        val bodyNodes = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            roundRect(body[0] + inset, body[1] + inset, body[2] - inset, body[3] - inset, body[4] - inset, clockwise = true)
        }.nodes
        if (filled) {
            builder.addPath(pathData = bodyNodes, fill = black)
        } else {
            builder.addPath(pathData = bodyNodes, stroke = black, strokeLineWidth = stroke)
        }
        builder.clearGroup()
        val flapNodes = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            roundRect(flap[0] + inset, flap[1] + inset, flap[2] - inset, flap[3] - inset, flap[4] - inset, clockwise = true)
            if (filled) circle(snapX, snapY, snapR)
        }.nodes
        if (filled) {
            // the snap a hole in the flap
            builder.addPath(pathData = flapNodes, pathFillType = PathFillType.EvenOdd, fill = black)
        } else {
            builder.addPath(pathData = flapNodes, stroke = black, strokeLineWidth = stroke)
            val snap = androidx.compose.ui.graphics.vector.PathBuilder().apply { circle(snapX, snapY, snapR) }.nodes
            builder.addPath(pathData = snap, fill = black)
        }
        return builder.build()
    }

    /**
     * "square.text.square.fill" (iOS's Posts tab, `AppTab.kaposts`): a solid rounded square with a picture and two lines
     * of text (the second shorter) cut out of it. Drawn here (Apple's symbol artwork stays on Apple's platforms) to the
     * same shape, measured off the symbol on a Mac and scaled to fill the grid as the other dock icons do (owner,
     * 2026-12-07).
     */
    val SquareTextSquareFill: ImageVector by lazy { squareTextSquare(filled = true) }

    /** "square.text.square": the square as a line, the picture and the text solid, for Kaspa Hub. */
    val SquareTextSquare: ImageVector by lazy { squareTextSquare(filled = false) }

    private fun squareTextSquare(filled: Boolean): ImageVector {
        // measured in the symbol's own units (its square spans 5.25..18.75), then scaled about the centre to 3..21
        val scale = 18f / 13.5f
        val builder = ImageVector.Builder(
            name = if (filled) "SquareTextSquareFill" else "SquareTextSquare",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        builder.addGroup(scaleX = scale, scaleY = scale, pivotX = 12f, pivotY = 12f)
        val black = SolidColor(Color.Black)
        if (filled) {
            val nodes = androidx.compose.ui.graphics.vector.PathBuilder().apply {
                roundRect(5.25f, 5.25f, 18.75f, 18.75f, 2.25f, clockwise = true)
                roundRect(7.55f, 7.25f, 10.93f, 10.63f, 0.55f, clockwise = true)
                roundRect(7.5f, 13.08f, 15.75f, 14.0f, 0.46f, clockwise = true)
                roundRect(7.5f, 15.58f, 13.88f, 16.5f, 0.46f, clockwise = true)
            }.nodes
            // the picture and the lines holes in the square
            builder.addPath(pathData = nodes, pathFillType = PathFillType.EvenOdd, fill = black)
        } else {
            val stroke = 1.175f
            val frame = androidx.compose.ui.graphics.vector.PathBuilder().apply {
                roundRect(5.25f + stroke / 2, 5.25f + stroke / 2, 18.75f - stroke / 2, 18.75f - stroke / 2, 2.25f - stroke / 2, clockwise = true)
            }.nodes
            builder.addPath(pathData = frame, stroke = black, strokeLineWidth = stroke)
            val inside = androidx.compose.ui.graphics.vector.PathBuilder().apply {
                roundRect(7.93f, 7.7f, 11.15f, 10.93f, 0.6f, clockwise = true)
                roundRect(7.9f, 12.58f, 16.0f, 13.45f, 0.44f, clockwise = true)
                roundRect(7.9f, 15.08f, 14.08f, 15.95f, 0.44f, clockwise = true)
            }.nodes
            builder.addPath(pathData = inside, fill = black)
        }
        builder.clearGroup()
        return builder.build()
    }

    /**
     * "checkmark.seal.fill" / "checkmark.seal" (iOS's Covenants, `AppTab.covenants`): an eight-pointed seal (a rounded
     * square and the same square turned 45 degrees, merged) with a check mark, cut out of the solid one or drawn in the
     * outlined one. Drawn here (Apple's symbol artwork stays on Apple's platforms) to the same shape, measured off the
     * symbol on a Mac (owner, 2026-12-07).
     */
    /** A wrapped gift, solid: lid and box with the ribbon running down through both, a bow on top (an original drawing
     *  in the spirit of "gift.fill", which the chat's + panel shows for Kaspa Gift, iOS 7d3fc478). */
    val GiftFill: ImageVector by lazy {
        val builder = ImageVector.Builder(
            name = "GiftFill",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        val black = SolidColor(Color.Black)
        // lid and box; the ribbon's band down the middle is left open (even-odd)
        val box = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            roundRect(3f, 8.2f, 21f, 12.1f, 1.1f, clockwise = true)
            roundRect(4.6f, 13.1f, 19.4f, 21f, 1.6f, clockwise = true)
            moveTo(11.15f, 8.2f); lineTo(12.85f, 8.2f); lineTo(12.85f, 21f); lineTo(11.15f, 21f); close()
        }.nodes
        builder.addPath(pathData = box, pathFillType = PathFillType.EvenOdd, fill = black)
        // the bow: two loops meeting at the knot
        val bow = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            moveTo(12f, 7.6f)
            curveTo(10.6f, 4.1f, 6.9f, 3.4f, 7.1f, 5.8f)
            curveTo(7.25f, 7.4f, 9.6f, 7.75f, 12f, 7.6f)
            moveTo(12f, 7.6f)
            curveTo(13.4f, 4.1f, 17.1f, 3.4f, 16.9f, 5.8f)
            curveTo(16.75f, 7.4f, 14.4f, 7.75f, 12f, 7.6f)
        }.nodes
        builder.addPath(pathData = bow, stroke = black, strokeLineWidth = 1.5f)
        builder.build()
    }

    val CheckmarkSealFill: ImageVector by lazy { checkmarkSeal(filled = true) }
    val CheckmarkSeal: ImageVector by lazy { checkmarkSeal(filled = false) }

    private fun checkmarkSeal(filled: Boolean): ImageVector {
        // in the symbol's own units (it spans 3.75..20.25 about 12), scaled to 3..21 like the other dock icons
        val scale = 18f / 16.5f
        val builder = ImageVector.Builder(
            name = if (filled) "CheckmarkSealFill" else "CheckmarkSeal",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        builder.addGroup(scaleX = scale, scaleY = scale, pivotX = 12f, pivotY = 12f)
        val black = SolidColor(Color.Black)
        val stroke = 1.0f
        val nodes = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            seal(halfSquare = 6.25f, halfDiamond = 8.25f, corner = 1.2f, tip = 1.9f, inner = 0.9f)
            if (filled) {
                thickCheck(9.2f, 12.43f, 11.12f, 14.8f, 14.75f, 9.3f, half = 0.62f)
            } else {
                // the line's inside edge: the same seal grown in by the line's width
                seal(halfSquare = 6.25f - stroke, halfDiamond = 8.25f - stroke * 1.4142f, corner = 0.6f, tip = 1.2f, inner = 0.6f)
            }
        }.nodes
        builder.addPath(pathData = nodes, pathFillType = PathFillType.EvenOdd, fill = black)
        if (!filled) {
            val check = androidx.compose.ui.graphics.vector.PathBuilder().apply {
                thickCheck(9.2f, 12.43f, 11.12f, 14.8f, 14.75f, 9.3f, half = 0.56f)
            }.nodes
            builder.addPath(pathData = check, fill = black)
        }
        builder.clearGroup()
        return builder.build()
    }

    /** The seal's outline about (12, 12): the square of half side [halfSquare] and the diamond of half diagonal
     *  [halfDiamond] merged, the square's corners rounded by [corner], the diamond's points by [tip] (rounder, as the
     *  symbol's are) and the 8 corners between them by [inner]. */
    private fun androidx.compose.ui.graphics.vector.PathBuilder.seal(halfSquare: Float, halfDiamond: Float, corner: Float, tip: Float, inner: Float) {
        val a = halfSquare
        val d = halfDiamond
        val e = d - a
        // clockwise from the top point: the diamond's points, the square's corners and the corners between them
        val points = listOf(
            Triple(0f, -d, tip), Triple(e, -a, inner), Triple(a, -a, corner), Triple(a, -e, inner),
            Triple(d, 0f, tip), Triple(a, e, inner), Triple(a, a, corner), Triple(e, a, inner),
            Triple(0f, d, tip), Triple(-e, a, inner), Triple(-a, a, corner), Triple(-a, e, inner),
            Triple(-d, 0f, tip), Triple(-a, -e, inner), Triple(-a, -a, corner), Triple(-e, -a, inner),
        ).map { (x, y, cut) -> Triple(12f + x, 12f + y, cut) }
        roundedPolygon(points)
    }

    /** A closed polygon with each corner (x, y, how far back along each side the curve starts) rounded. */
    private fun androidx.compose.ui.graphics.vector.PathBuilder.roundedPolygon(points: List<Triple<Float, Float, Float>>) {
        val n = points.size
        fun toward(from: Triple<Float, Float, Float>, to: Triple<Float, Float, Float>, cut: Float): Pair<Float, Float> {
            val dx = to.first - from.first
            val dy = to.second - from.second
            val len = kotlin.math.sqrt(dx * dx + dy * dy)
            val t = if (len == 0f) 0f else (cut / len).coerceAtMost(0.5f)
            return (from.first + dx * t) to (from.second + dy * t)
        }
        for (i in 0 until n) {
            val prev = points[(i - 1 + n) % n]
            val here = points[i]
            val next = points[(i + 1) % n]
            val (ax, ay) = toward(here, prev, here.third)
            val (bx, by) = toward(here, next, here.third)
            if (i == 0) moveTo(ax, ay) else lineTo(ax, ay)
            quadTo(here.first, here.second, bx, by)
        }
        close()
    }

    /** A check mark as one closed shape: the line from (x1, y1) down to (x2, y2) and up to (x3, y3), [half] its half
     *  width, round at both ends and at the bend. */
    private fun androidx.compose.ui.graphics.vector.PathBuilder.thickCheck(
        x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, half: Float,
    ) {
        fun unit(dx: Float, dy: Float): Pair<Float, Float> {
            val len = kotlin.math.sqrt(dx * dx + dy * dy)
            return (dx / len) to (dy / len)
        }
        val (d1x, d1y) = unit(x2 - x1, y2 - y1)
        val (d2x, d2y) = unit(x3 - x2, y3 - y2)
        // left of each direction of travel
        val n1x = d1y; val n1y = -d1x
        val n2x = d2y; val n2y = -d2x
        // where the two sides' offset lines meet at the bend (one side's is the inside of the bend)
        fun meet(side: Float): Pair<Float, Float> {
            val p1x = x1 + n1x * half * side; val p1y = y1 + n1y * half * side
            val p2x = x3 + n2x * half * side; val p2y = y3 + n2y * half * side
            // p1 + t*d1 = p2 + u*d2
            val det = d1x * (-d2y) - d1y * (-d2x)
            val t = ((p2x - p1x) * (-d2y) - (p2y - p1y) * (-d2x)) / det
            return (p1x + d1x * t) to (p1y + d1y * t)
        }
        val (lx, ly) = meet(1f)
        val (rx, ry) = meet(-1f)
        // left side out, round end at the far end, right side back, round end at the start
        moveTo(x1 + n1x * half, y1 + n1y * half)
        lineTo(lx, ly)
        lineTo(x3 + n2x * half, y3 + n2y * half)
        arcTo(half, half, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = x3 - n2x * half, y1 = y3 - n2y * half)
        lineTo(rx, ry)
        lineTo(x1 - n1x * half, y1 - n1y * half)
        arcTo(half, half, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = x1 + n1x * half, y1 = y1 + n1y * half)
        close()
    }

    /** A rounded rectangle as one contour, either way round (the way decides a hole by winding). */
    private fun androidx.compose.ui.graphics.vector.PathBuilder.roundRect(
        left: Float, top: Float, right: Float, bottom: Float, radius: Float, clockwise: Boolean,
    ) {
        val r = radius.coerceAtMost(minOf(right - left, bottom - top) / 2)
        if (clockwise) {
            moveTo(left + r, top)
            lineTo(right - r, top)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = right, y1 = top + r)
            lineTo(right, bottom - r)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = right - r, y1 = bottom)
            lineTo(left + r, bottom)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = left, y1 = bottom - r)
            lineTo(left, top + r)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = left + r, y1 = top)
        } else {
            moveTo(left + r, top)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = left, y1 = top + r)
            lineTo(left, bottom - r)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = left + r, y1 = bottom)
            lineTo(right - r, bottom)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = right, y1 = bottom - r)
            lineTo(right, top + r)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = right - r, y1 = top)
        }
        close()
    }

    /** A circle as one contour. */
    private fun androidx.compose.ui.graphics.vector.PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx + r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = cx - r, y1 = cy)
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = cx + r, y1 = cy)
        close()
    }
}
