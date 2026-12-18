package com.kachat.app.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Key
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

    // The settings and composer symbols below are original line drawings in the spirit of the SF Symbols iOS shows
    // in the same places (Apple's symbol artwork stays on Apple's platforms), measured against each symbol rendered on
    // a Mac at regular weight, 2026-12-08. Each is drawn in the symbol's own units, where its circle symbols are 17.1
    // across, and scaled about the centre so a circle fills 2..22 like Material's, its lines ~1.6 thick; the wider ones
    // are scaled down to stay inside the grid, their lines kept as heavy.

    /** "person.crop.circle" (iOS's Settings > Account): a ring with a solid head, and shoulders that fill the ring's
     *  bottom. */
    val PersonCropCircle: ImageVector by lazy {
        lineSymbol("PersonCropCircle", 1.1675f) {
            line("M19.83,12A7.83,7.83 0 1 1 4.17,12A7.83,7.83 0 1 1 19.83,12Z", 1.42f)
            solid("M15.0,10.33A3.0,3.0 0 1 1 9.0,10.33A3.0,3.0 0 1 1 15.0,10.33Z")
            // the shoulders: an ellipse cut off by the ring
            clipped("M20.0,12A8.0,8.0 0 1 1 4.0,12A8.0,8.0 0 1 1 20.0,12Z") {
                solid("M19.1,19.9A7.1,5.1 0 1 1 4.9,19.9A7.1,5.1 0 1 1 19.1,19.9Z")
            }
        }
    }

    /** "bell.badge" (iOS's Settings > Notifications): a bell with its clapper, and a solid dot at its top right with
     *  the bell cut back round it. */
    val BellBadge: ImageVector by lazy {
        lineSymbol("BellBadge", 1.1675f) {
            // everything but a ring round the dot (the circle runs the other way, so a hole by winding)
            clipped("M0,0H24V24H0Z M20.12,6.9A3.95,3.95 0 1 0 12.22,6.9A3.95,3.95 0 1 0 20.12,6.9Z") {
                line(
                    "M12,4.65A1.65,1.65 0 0 0 10.35,6.3C8.2,6.9 7.15,8.7 7.1,11.2L7.05,13.5C7.0,15.3 4.7,16.0 4.75,17.0" +
                        "Q4.8,17.53 5.7,17.53L18.3,17.53Q19.2,17.53 19.25,17.0C19.3,16.0 17.0,15.3 16.95,13.5" +
                        "L16.9,11.2C16.85,8.7 15.8,6.9 13.65,6.3A1.65,1.65 0 0 0 12,4.65Z",
                    1.4f,
                )
            }
            line("M9.45,17.85A2.55,2.55 0 0 0 14.55,17.85", 1.4f)
            solid("M19.02,6.9A2.85,2.85 0 1 1 13.32,6.9A2.85,2.85 0 1 1 19.02,6.9Z")
        }
    }

    /** "bubble.left.and.bubble.right" (iOS's Settings > Chats & Posts): two speech bubbles, the right one in front and
     *  lower, their tails down at opposite ends. */
    val BubbleLeftAndBubbleRight: ImageVector by lazy {
        lineSymbol("BubbleLeftAndBubbleRight", 0.97f) {
            // the back bubble stops where the front one starts
            line(
                "M9.58,15.17L4.88,19.3L4.88,15.8L3.63,15.8A2.9,2.9 0 0 1 0.73,12.9L0.73,6.12A2.9,2.9 0 0 1 3.63,3.22" +
                    "L14.75,3.22A2.9,2.9 0 0 1 17.65,6.12L17.65,7.4",
                1.6f,
            )
            line(
                "M12.28,7.4L20.55,7.4A2.7,2.7 0 0 1 23.25,10.1L23.25,15.08A2.7,2.7 0 0 1 20.55,17.78L19.49,17.78" +
                    "L19.45,20.75L15.3,17.78L12.28,17.78A2.7,2.7 0 0 1 9.58,15.08L9.58,10.1A2.7,2.7 0 0 1 12.28,7.4Z",
                1.6f,
            )
        }
    }

    /** "paintbrush.pointed" (iOS's Settings > Appearance): a brush lying up to the right, a long pointed handle, its
     *  band, and a round tuft of bristles with a curled tip. */
    val PaintbrushPointed: ImageVector by lazy {
        lineSymbol("PaintbrushPointed", 1.1675f) {
            line(
                "M10.3,11.0C13.3,8.5 16.4,6.0 18.5,4.4C19.8,3.4 21.1,4.5 20.3,5.7C18.7,8.45 16.1,11.75 13.75,13.85" +
                    "Q12.3,12.4 10.3,11.0Z",
                1.4f,
            )
            line("M10.3,11.0C9.55,11.6 8.95,12.4 8.95,13.3C9.55,14.3 10.75,15.15 11.95,15.45C12.8,15.25 13.4,14.6 13.75,13.85", 1.4f)
            line(
                "M9.15,13.95C8.35,13.45 7.15,13.85 6.55,14.75C5.95,15.65 6.05,16.95 4.85,17.55C4.15,17.85 3.5,17.95 3.6,18.45" +
                    "C3.8,19.3 5.6,19.8 7.4,19.7C9.35,19.6 10.95,18.4 10.95,16.75C10.95,16.15 10.8,15.65 10.5,15.15",
                1.4f,
            )
        }
    }

    /** "internaldrive" (iOS's Settings > Storage): a drive seen from the front, a sloped top over a rounded base with
     *  five slots at its right. */
    val InternalDrive: ImageVector by lazy {
        lineSymbol("InternalDrive", 1.1675f) {
            line(
                "M5.85,12.28L18.15,12.28A3.0,3.0 0 0 1 21.15,15.28L21.15,15.43A3.0,3.0 0 0 1 18.15,18.43L5.85,18.43" +
                    "A3.0,3.0 0 0 1 2.85,15.43L2.85,15.28A3.0,3.0 0 0 1 5.85,12.28Z",
                1.35f,
            )
            line("M3.75,12.9L6.0,7.1Q6.6,5.52 8.3,5.52L15.7,5.52Q17.4,5.52 18.0,7.1L20.25,12.9", 1.35f)
            line("M10.085,14.5V16.2M11.99,14.5V16.2M13.905,14.5V16.2M15.81,14.5V16.2M17.735,14.5V16.2", 0.93f)
        }
    }

    /** "gearshape.2" (iOS's Settings > Advanced Settings): two eight-toothed gears, a larger one up at the left and a
     *  smaller one down at the right, each with a ring at its middle. */
    val Gearshape2: ImageVector by lazy {
        lineSymbol("Gearshape2", 1f) {
            line(androidx.compose.ui.graphics.vector.PathBuilder().apply {
                gear(7.09f, 9.49f, tip = 6.0f, root = 4.5f, tipHalfDegrees = 12.5f, rootHalfDegrees = 17.5f, tipCut = 0.7f, rootCut = 0.6f)
            }.nodes, 1.45f)
            line("M8.99,9.49A1.9,1.9 0 1 1 5.19,9.49A1.9,1.9 0 1 1 8.99,9.49Z", 1.35f)
            line(androidx.compose.ui.graphics.vector.PathBuilder().apply {
                gear(17.95f, 15.55f, tip = 5.0f, root = 3.8f, tipHalfDegrees = 13f, rootHalfDegrees = 18.5f, tipCut = 0.6f, rootCut = 0.5f)
            }.nodes, 1.45f)
            line("M19.36,15.55A1.41,1.41 0 1 1 16.54,15.55A1.41,1.41 0 1 1 19.36,15.55Z", 1.25f)
        }
    }

    /** "questionmark.circle" (iOS's Settings > Help & About): a ring with a question mark, lighter and smaller than
     *  Material's HelpOutline. */
    val QuestionmarkCircle: ImageVector by lazy {
        lineSymbol("QuestionmarkCircle", 1.1675f) {
            line("M19.83,12A7.83,7.83 0 1 1 4.17,12A7.83,7.83 0 1 1 19.83,12Z", 1.42f)
            line("M10.15,9.65C10.25,8.8 11.0,8.25 12.0,8.25C13.15,8.25 14.0,9.0 14.0,9.95C14.0,11.4 11.85,11.6 11.85,13.05", 1.42f)
            solid("M12.7,15.32A0.88,0.88 0 1 1 10.94,15.32A0.88,0.88 0 1 1 12.7,15.32Z")
        }
    }

    /** "chart.bar" (iOS's Poll chip in the post composer, and Post Activity's empty list): three outlined bars,
     *  bottoms level, rising left to right. */
    val ChartBar: ImageVector by lazy {
        lineSymbol("ChartBar", 1.05f) {
            line(
                "M3.24,9.7H5.71A1.2,1.2 0 0 1 6.91,10.9V17.95A1.2,1.2 0 0 1 5.71,19.15H3.24A1.2,1.2 0 0 1 2.04,17.95V10.9A1.2,1.2 0 0 1 3.24,9.7Z" +
                    "M10.76,7.3H13.24A1.2,1.2 0 0 1 14.44,8.5V17.95A1.2,1.2 0 0 1 13.24,19.15H10.76A1.2,1.2 0 0 1 9.56,17.95V8.5A1.2,1.2 0 0 1 10.76,7.3Z" +
                    "M18.26,4.88H20.76A1.2,1.2 0 0 1 21.96,6.08V17.95A1.2,1.2 0 0 1 20.76,19.15H18.26A1.2,1.2 0 0 1 17.06,17.95V6.08A1.2,1.2 0 0 1 18.26,4.88Z",
                1.4f,
            )
        }
    }

    /** "square.and.arrow.down" (iOS's Save Draft, closing the post composer): a rounded tray open at the top, an arrow
     *  coming down into it. */
    val SquareAndArrowDown: ImageVector by lazy {
        lineSymbol("SquareAndArrowDown", 1.1f) {
            // the tray's top ends cut square, as the symbol's are
            line(
                "M9.75,9.0L7.65,9.0A2.4,2.4 0 0 0 5.25,11.4L5.25,18.58A2.4,2.4 0 0 0 7.65,20.98L16.35,20.98" +
                    "A2.4,2.4 0 0 0 18.75,18.58L18.75,11.4A2.4,2.4 0 0 0 16.35,9.0L14.25,9.0",
                1.33f,
                cap = androidx.compose.ui.graphics.StrokeCap.Butt,
            )
            line("M12,4.6L12,15.25M9.25,12.6L12,15.35L14.75,12.6", 1.33f)
        }
    }

    // The Welcome Guide's symbols (iOS 63daa3ed `WelcomeGuideView`): original drawings of the same objects iOS shows there,
    // in its bold weight (heavier lines than the settings symbols above), so they read at the guide's sizes on its teal
    // discs. Apple's symbol artwork stays on Apple's platforms.

    /** "globe" (the guide's language step): a ring with a meridian ellipse, the axis, the equator and two parallels. */
    val Globe: ImageVector by lazy {
        lineSymbol("Globe", 1f) {
            line("M21,12A9,9 0 1 1 3,12A9,9 0 1 1 21,12Z", 1.8f)
            line("M12,3C9.3,5.5 8.0,8.6 8.0,12C8.0,15.4 9.3,18.5 12,21C14.7,18.5 16.0,15.4 16.0,12C16.0,8.6 14.7,5.5 12,3Z", 1.6f)
            line("M12,3.2V20.8M3.2,12H20.8", 1.6f)
            line("M4.9,7.4Q12,9.2 19.1,7.4M4.9,16.6Q12,14.8 19.1,16.6", 1.6f)
        }
    }

    /** "network" (the guide's How K Uses Kaspa): a sphere drawn as a net, its meridians and parallels all curved. */
    val Network: ImageVector by lazy {
        lineSymbol("Network", 1f) {
            line("M21,12A9,9 0 1 1 3,12A9,9 0 1 1 21,12Z", 1.8f)
            // two meridians bowing out from the poles, and the middle one
            line("M12,3C7.6,6.6 7.6,17.4 12,21M12,3C16.4,6.6 16.4,17.4 12,21M12,3.2V20.8", 1.6f)
            // three parallels seen from a little above, so they bow down
            line("M4.2,8.2C9.0,10.6 15.0,10.6 19.8,8.2M3.1,13.2C8.8,15.6 15.2,15.6 20.9,13.2M6.4,18.6C10.0,19.8 14.0,19.8 17.6,18.6", 1.6f)
        }
    }

    /** "dollarsign.circle" (the guide's currency step): a ring with a dollar sign. */
    val DollarsignCircle: ImageVector by lazy {
        lineSymbol("DollarsignCircle", 1f) {
            line("M21,12A9,9 0 1 1 3,12A9,9 0 1 1 21,12Z", 1.8f)
            line(
                "M14.7,9.4C14.4,8.2 13.4,7.6 12.0,7.6C10.4,7.6 9.3,8.4 9.3,9.7C9.3,12.4 14.8,11.4 14.8,14.4" +
                    "C14.8,15.7 13.6,16.5 12.0,16.5C10.5,16.5 9.4,15.8 9.1,14.6",
                1.8f,
            )
            line("M12,5.6V7.6M12,16.5V18.4", 1.8f)
        }
    }

    /** "paperplane.fill" (Messages Cost a Tiny Fee): a solid paper plane flying up to the right, the crease from its tip
     *  to the fold left open. */
    val PaperplaneFill: ImageVector by lazy {
        lineSymbol("PaperplaneFill", 1f) {
            // the near wing, the crease's left side
            solid(androidx.compose.ui.graphics.vector.PathBuilder().apply {
                roundedPolygon(listOf(Triple(21.0f, 3.0f, 0.5f), Triple(2.6f, 10.6f, 1.0f), Triple(9.55f, 13.55f, 0.3f)))
            }.nodes)
            // the far wing and the keel, its right side
            solid(androidx.compose.ui.graphics.vector.PathBuilder().apply {
                roundedPolygon(listOf(Triple(21.0f, 3.0f, 0.5f), Triple(10.45f, 14.45f, 0.3f), Triple(13.4f, 21.4f, 1.0f)))
            }.nodes)
        }
    }

    /** "shield.lefthalf.filled" (Fees Secure the Network): a shield outline, its left half solid. */
    val ShieldLefthalfFilled: ImageVector by lazy {
        val shield = "M12,2.7L18.9,5.3Q19.7,5.6 19.7,6.4L19.7,11.2C19.7,16.0 16.5,19.5 12,21.3" +
            "C7.5,19.5 4.3,16.0 4.3,11.2L4.3,6.4Q4.3,5.6 5.1,5.3Z"
        lineSymbol("ShieldLefthalfFilled", 1f) {
            line(shield, 1.8f)
            clipped("M0,0H12V24H0Z") { solid(shield) }
        }
    }

    /** "person.text.rectangle.fill" (the guide's Your Chatting Address): a solid card, a person cut out at its left and
     *  lines of text at its right. */
    val PersonTextRectangleFill: ImageVector by lazy {
        lineSymbol("PersonTextRectangleFill", 1f) {
            solid(androidx.compose.ui.graphics.vector.PathBuilder().apply {
                roundRect(1.8f, 4.4f, 22.2f, 19.6f, 2.8f, clockwise = true)
                personOnCard()
                textLinesOnCard()
            }.nodes, evenOdd = true)
        }
    }

    /** "person.text.rectangle" (Change Chatting Address): the card's outline, the person and the lines solid inside it. */
    val PersonTextRectangle: ImageVector by lazy {
        lineSymbol("PersonTextRectangle", 1f) {
            line(androidx.compose.ui.graphics.vector.PathBuilder().apply {
                roundRect(2.6f, 5.2f, 21.4f, 18.8f, 2.4f, clockwise = true)
            }.nodes, 1.6f)
            solid(androidx.compose.ui.graphics.vector.PathBuilder().apply {
                personOnCard()
                textLinesOnCard()
            }.nodes)
        }
    }

    /** The person on [PersonTextRectangleFill]'s card: a round head and the shoulders under it. */
    private fun androidx.compose.ui.graphics.vector.PathBuilder.personOnCard() {
        circle(7.9f, 9.9f, 2.05f)
        moveTo(4.4f, 15.9f)
        curveTo(4.6f, 13.9f, 6.0f, 12.9f, 7.9f, 12.9f)
        curveTo(9.8f, 12.9f, 11.2f, 13.9f, 11.4f, 15.9f)
        quadTo(11.45f, 16.5f, 10.85f, 16.5f)
        lineTo(4.95f, 16.5f)
        quadTo(4.35f, 16.5f, 4.4f, 15.9f)
        close()
    }

    /** Its three lines of text, the last shorter. */
    private fun androidx.compose.ui.graphics.vector.PathBuilder.textLinesOnCard() {
        roundRect(13.4f, 8.6f, 19.4f, 10.2f, 0.8f, clockwise = true)
        roundRect(13.4f, 11.2f, 19.4f, 12.8f, 0.8f, clockwise = true)
        roundRect(13.4f, 13.8f, 17.2f, 15.4f, 0.8f, clockwise = true)
    }

    /** "bubble.left.and.bubble.right.fill" (How People Reach You): [BubbleLeftAndBubbleRight] solid, the back bubble cut
     *  back from the front one so the two stay apart. */
    val BubbleLeftAndBubbleRightFill: ImageVector by lazy {
        lineSymbol("BubbleLeftAndBubbleRightFill", 0.97f) {
            // the back bubble, up to a gap round the front one's corner
            solid(
                "M3.63,3.22L14.75,3.22A2.9,2.9 0 0 1 17.65,6.12L12.28,6.12A3.98,3.98 0 0 0 8.3,10.1L8.3,15.8" +
                    "L4.88,19.3L4.88,15.8L3.63,15.8A2.9,2.9 0 0 1 0.73,12.9L0.73,6.12A2.9,2.9 0 0 1 3.63,3.22Z",
            )
            solid(
                "M12.28,7.4L20.55,7.4A2.7,2.7 0 0 1 23.25,10.1L23.25,15.08A2.7,2.7 0 0 1 20.55,17.78L19.49,17.78" +
                    "L19.45,20.75L15.3,17.78L12.28,17.78A2.7,2.7 0 0 1 9.58,15.08L9.58,10.1A2.7,2.7 0 0 1 12.28,7.4Z",
            )
        }
    }

    /** "square.and.arrow.up" (the guide's Share): [SquareAndArrowDown]'s tray, an arrow rising out of it. */
    val SquareAndArrowUp: ImageVector by lazy {
        lineSymbol("SquareAndArrowUp", 1.1f) {
            line(
                "M9.75,9.0L7.65,9.0A2.4,2.4 0 0 0 5.25,11.4L5.25,18.58A2.4,2.4 0 0 0 7.65,20.98L16.35,20.98" +
                    "A2.4,2.4 0 0 0 18.75,18.58L18.75,11.4A2.4,2.4 0 0 0 16.35,9.0L14.25,9.0",
                1.5f,
                cap = androidx.compose.ui.graphics.StrokeCap.Butt,
            )
            line("M12,14.6L12,3.4M9.25,6.15L12,3.4L14.75,6.15", 1.5f)
        }
    }

    /** "link" (Copy Share Link): two chain links lying up to the right, each running through the other. */
    val Link: ImageVector by lazy {
        lineSymbol("Link", 1f) {
            line(androidx.compose.ui.graphics.vector.PathBuilder().apply { capsule(8.75f, 15.25f, 3.1f, 3.2f) }.nodes, 1.9f)
            line(androidx.compose.ui.graphics.vector.PathBuilder().apply { capsule(15.25f, 8.75f, 3.1f, 3.2f) }.nodes, 1.9f)
        }
    }

    /** A capsule about ([cx], [cy]) lying up to the right at 45 degrees: its end circles [half] from the middle, [r] round. */
    private fun androidx.compose.ui.graphics.vector.PathBuilder.capsule(cx: Float, cy: Float, half: Float, r: Float) {
        val d = 0.70710677f
        // along it (up to the right) and across it
        val ax = d; val ay = -d
        val nx = d; val ny = d
        val p1x = cx - ax * half; val p1y = cy - ay * half
        val p2x = cx + ax * half; val p2y = cy + ay * half
        moveTo(p1x + nx * r, p1y + ny * r)
        lineTo(p2x + nx * r, p2y + ny * r)
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = p2x + ax * r, y1 = p2y + ay * r)
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = p2x - nx * r, y1 = p2y - ny * r)
        lineTo(p1x - nx * r, p1y - ny * r)
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = p1x - ax * r, y1 = p1y - ay * r)
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = p1x + nx * r, y1 = p1y + ny * r)
        close()
    }

    /** What a [lineSymbol] is drawn with: round-ended lines, solid shapes and clipped parts, all in black (the icon's
     *  tint colours them). */
    private class SymbolDrawing(private val builder: ImageVector.Builder) {
        private val black = SolidColor(Color.Black)

        fun line(
            pathData: String,
            width: Float,
            cap: androidx.compose.ui.graphics.StrokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
        ) {
            line(addPathNodes(pathData), width, cap)
        }

        fun line(
            nodes: List<androidx.compose.ui.graphics.vector.PathNode>,
            width: Float,
            cap: androidx.compose.ui.graphics.StrokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
        ) {
            builder.addPath(
                pathData = nodes, stroke = black, strokeLineWidth = width,
                strokeLineCap = cap, strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
            )
        }

        fun solid(pathData: String) {
            builder.addPath(pathData = addPathNodes(pathData), fill = black)
        }

        /** A filled shape; [evenOdd]: where its contours overlap is a hole (cut-outs drawn inside it). */
        fun solid(nodes: List<androidx.compose.ui.graphics.vector.PathNode>, evenOdd: Boolean = false) {
            builder.addPath(
                pathData = nodes, fill = black,
                pathFillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero,
            )
        }

        fun clipped(clipPathData: String, draw: SymbolDrawing.() -> Unit) {
            builder.addGroup(clipPathData = addPathNodes(clipPathData))
            draw()
            builder.clearGroup()
        }
    }

    /** A 24 grid icon drawn in the symbol's own units and scaled by [scale] about the centre. */
    private fun lineSymbol(name: String, scale: Float, draw: SymbolDrawing.() -> Unit): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        builder.addGroup(scaleX = scale, scaleY = scale, pivotX = 12f, pivotY = 12f)
        SymbolDrawing(builder).draw()
        builder.clearGroup()
        return builder.build()
    }

    /** An eight-toothed gear's outline about ([cx], [cy]): each tooth runs from the root circle [root] out to the tip
     *  circle [tip], [rootHalfDegrees] either side of its middle at the root and [tipHalfDegrees] at the tip, the first
     *  pointing straight up; corners rounded by [tipCut] and [rootCut]. */
    private fun androidx.compose.ui.graphics.vector.PathBuilder.gear(
        cx: Float, cy: Float, tip: Float, root: Float,
        tipHalfDegrees: Float, rootHalfDegrees: Float, tipCut: Float, rootCut: Float,
    ) {
        val points = mutableListOf<Triple<Float, Float, Float>>()
        val tipHalf = Math.toRadians(tipHalfDegrees.toDouble())
        val rootHalf = Math.toRadians(rootHalfDegrees.toDouble())
        for (i in 0 until 8) {
            val middle = -Math.PI / 2 + i * Math.PI / 4
            for ((angle, radius, cut) in listOf(
                Triple(middle - rootHalf, root, rootCut), Triple(middle - tipHalf, tip, tipCut),
                Triple(middle + tipHalf, tip, tipCut), Triple(middle + rootHalf, root, rootCut),
            )) {
                points += Triple(cx + radius * kotlin.math.cos(angle).toFloat(), cy + radius * kotlin.math.sin(angle).toFloat(), cut)
            }
        }
        roundedPolygon(points)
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

    /**
     * "wallet.pass" / "wallet.pass.fill" (iOS: a wallet-only account, Send's Your Addresses, an own address in a list, a
     * vault plan's own address): a pass, standing, with a notch at the top and a line across under it. Drawn here (Apple's
     * symbol artwork stays on Apple's platforms) to the same idea, in place of Material's AccountBalanceWallet.
     */
    val WalletPass: ImageVector by lazy { walletPass(filled = false) }
    val WalletPassFill: ImageVector by lazy { walletPass(filled = true) }

    private fun walletPass(filled: Boolean): ImageVector {
        val stroke = 1.5f
        val inset = if (filled) 0f else stroke / 2
        val left = 4.75f + inset
        val top = 2.5f + inset
        val right = 19.25f - inset
        val bottom = 21.5f - inset
        val r = 2.75f - inset
        val notch = 1.75f + inset
        val card = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            moveTo(left + r, top)
            lineTo(12f - notch, top)
            // the notch, dipping into the pass
            arcTo(notch, notch, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 12f + notch, y1 = top)
            lineTo(right - r, top)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = right, y1 = top + r)
            lineTo(right, bottom - r)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = right - r, y1 = bottom)
            lineTo(left + r, bottom)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = left, y1 = bottom - r)
            lineTo(left, top + r)
            arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = left + r, y1 = top)
            close()
            if (filled) {
                // the line across, a slit through the pass
                moveTo(4.75f, 8.1f); lineTo(4.75f, 9.4f); lineTo(19.25f, 9.4f); lineTo(19.25f, 8.1f); close()
            }
        }.nodes
        val builder = ImageVector.Builder(
            name = if (filled) "WalletPassFill" else "WalletPass",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        val black = SolidColor(Color.Black)
        if (filled) {
            builder.addPath(pathData = card, pathFillType = PathFillType.EvenOdd, fill = black)
        } else {
            builder.addPath(
                pathData = card, stroke = black, strokeLineWidth = stroke,
                strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
            )
            val line = androidx.compose.ui.graphics.vector.PathBuilder().apply { moveTo(left, 8.75f); lineTo(right, 8.75f) }.nodes
            builder.addPath(pathData = line, stroke = black, strokeLineWidth = stroke)
        }
        return builder.build()
    }

    /**
     * "shield.slash" (iOS: a quantum-resistant address whose key a send has put on chain): a shield's outline crossed by a
     * slash, with a little room round the slash. Drawn here to the same idea, in place of Material's RemoveModerator.
     */
    val ShieldSlash: ImageVector by lazy {
        val stroke = 1.5f
        val start = floatArrayOf(4f, 3.25f)
        val end = floatArrayOf(20f, 20.75f)
        val dx = end[0] - start[0]
        val dy = end[1] - start[1]
        val length = kotlin.math.sqrt(dx * dx + dy * dy)
        // across the slash, its half width and the room round it
        val nx = -dy / length * (stroke / 2 + 0.9f)
        val ny = dx / length * (stroke / 2 + 0.9f)
        // everything but a band round the slash: the shield is drawn inside this (a hole by winding)
        val clip = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            moveTo(0f, 0f); lineTo(24f, 0f); lineTo(24f, 24f); lineTo(0f, 24f); close()
            moveTo(start[0] + nx - dx, start[1] + ny - dy)
            lineTo(end[0] + nx + dx, end[1] + ny + dy)
            lineTo(end[0] - nx + dx, end[1] - ny + dy)
            lineTo(start[0] - nx - dx, start[1] - ny - dy)
            close()
        }.nodes
        val builder = ImageVector.Builder(
            name = "ShieldSlash",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        val black = SolidColor(Color.Black)
        val shield = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            moveTo(12f, 2.75f)
            lineTo(19.25f, 5.5f)
            lineTo(19.25f, 11f)
            curveTo(19.25f, 15.6f, 16.2f, 19.6f, 12f, 21.25f)
            curveTo(7.8f, 19.6f, 4.75f, 15.6f, 4.75f, 11f)
            lineTo(4.75f, 5.5f)
            close()
        }.nodes
        builder.addGroup(clipPathData = clip)
        builder.addPath(
            pathData = shield, stroke = black, strokeLineWidth = stroke,
            strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
        builder.clearGroup()
        val slash = androidx.compose.ui.graphics.vector.PathBuilder().apply { moveTo(start[0], start[1]); lineTo(end[0], end[1]) }.nodes
        builder.addPath(
            pathData = slash, stroke = black, strokeLineWidth = stroke,
            strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
        builder.build()
    }

    /**
     * "lock.shield.fill" (iOS: Covenants' Timed Vaults row): a solid shield with a padlock cut out of it, the shackle and the
     * body as holes (even-odd). Drawn here to the same idea; the shield is the outline [ShieldSlash] uses, filled.
     */
    val LockShieldFill: ImageVector by lazy {
        val shape = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            // the shield
            moveTo(12f, 2f)
            lineTo(20f, 5f)
            lineTo(20f, 11f)
            curveTo(20f, 16f, 16.6f, 20.3f, 12f, 22f)
            curveTo(7.4f, 20.3f, 4f, 16f, 4f, 11f)
            lineTo(4f, 5f)
            close()
            // the padlock's body
            moveTo(9.6f, 11f)
            lineTo(14.4f, 11f)
            curveTo(14.85f, 11f, 15.2f, 11.35f, 15.2f, 11.8f)
            lineTo(15.2f, 15.2f)
            curveTo(15.2f, 15.65f, 14.85f, 16f, 14.4f, 16f)
            lineTo(9.6f, 16f)
            curveTo(9.15f, 16f, 8.8f, 15.65f, 8.8f, 15.2f)
            lineTo(8.8f, 11.8f)
            curveTo(8.8f, 11.35f, 9.15f, 11f, 9.6f, 11f)
            close()
            // its shackle, a ring standing on the body
            moveTo(10.1f, 10.6f)
            lineTo(10.1f, 9.4f)
            curveTo(10.1f, 8.35f, 10.95f, 7.5f, 12f, 7.5f)
            curveTo(13.05f, 7.5f, 13.9f, 8.35f, 13.9f, 9.4f)
            lineTo(13.9f, 10.6f)
            lineTo(12.9f, 10.6f)
            lineTo(12.9f, 9.4f)
            curveTo(12.9f, 8.9f, 12.5f, 8.5f, 12f, 8.5f)
            curveTo(11.5f, 8.5f, 11.1f, 8.9f, 11.1f, 9.4f)
            lineTo(11.1f, 10.6f)
            close()
        }.nodes
        ImageVector.Builder(
            name = "LockShieldFill",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = shape,
            fill = SolidColor(Color.Black),
            pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd,
        ).build()
    }

    /** Material [icon]'s paths, filled, into [builder] (for the symbols put together from Material's own below). */
    private fun addFilledPaths(builder: ImageVector.Builder, group: VectorGroup) {
        for (node in group) {
            when (node) {
                is VectorPath -> builder.addPath(pathData = node.pathData, pathFillType = node.pathFillType, fill = SolidColor(Color.Black))
                is VectorGroup -> addFilledPaths(builder, node)
            }
        }
    }

    /** "key.fill" (iOS: the Recovery Phrase points): Material's Key stood up as iOS's is, the bow on top and the teeth to
     *  the right (mirrored, then turned a quarter left). */
    val KeyFill: ImageVector by lazy {
        val builder = ImageVector.Builder(name = "KeyFill", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        builder.addGroup(rotate = -90f, scaleX = -1f, pivotX = 12f, pivotY = 12f)
        addFilledPaths(builder, Icons.Filled.Key.root)
        builder.clearGroup()
        builder.build()
    }

    /** "key" (iOS: View 12 or 24 Words, Create with a Passphrase): Material's outlined Key stood up as iOS's is, the
     *  bow on top and the teeth to the right. */
    val KeyOutline: ImageVector by lazy {
        val builder = ImageVector.Builder(name = "KeyOutline", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        builder.addGroup(rotate = -90f, scaleX = -1f, pivotX = 12f, pivotY = 12f)
        addFilledPaths(builder, Icons.Outlined.Key.root)
        builder.clearGroup()
        builder.build()
    }

    /** "person.badge.shield.checkmark.fill" (iOS: the Trusted Address points): a person, a little shield with a check at
     *  its lower right (Material's Person and VerifiedUser). */
    val PersonBadgeShieldCheckmarkFill: ImageVector by lazy {
        val builder = ImageVector.Builder(name = "PersonBadgeShieldCheckmarkFill", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        builder.addGroup(scaleX = 0.82f, scaleY = 0.82f, pivotX = 2f, pivotY = 3f)
        addFilledPaths(builder, Icons.Filled.Person.root)
        builder.clearGroup()
        builder.addGroup(scaleX = 0.5f, scaleY = 0.5f, pivotX = 23f, pivotY = 23f)
        addFilledPaths(builder, Icons.Filled.VerifiedUser.root)
        builder.clearGroup()
        builder.build()
    }

    /** Lines [d] stroked 1.5 wide with round ends and joins, as an outline symbol. */
    private fun strokedSymbol(name: String, vararg d: String): ImageVector {
        val builder = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        for (path in d) {
            builder.addPath(
                pathData = addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.5f,
                strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
                strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
            )
        }
        return builder.build()
    }

    /** "stethoscope" (iOS: Settings > Advanced > Diagnostics): two earpieces down to a bowl, its tube out to a round
     *  chestpiece. Drawn here to the same idea. */
    val Stethoscope: ImageVector by lazy {
        strokedSymbol(
            "Stethoscope",
            // the two earpiece tubes, meeting in the bowl
            "M5,3.5 L5,8.5 C5,11.8 7.2,13.5 9,13.5 C10.8,13.5 13,11.8 13,8.5 L13,3.5",
            // the tube from the bowl to the chestpiece
            "M9,13.5 L9,15.5 C9,18.6 11,20.5 13.8,20.5 C16.6,20.5 18.5,18.6 18.5,16.2 L18.5,14.6",
            // the chestpiece
            "M18.5,10.6 m-2,0 a2,2 0 1,0 4,0 a2,2 0 1,0 -4,0",
            // the earpiece tips
            "M3.8,3.5 L6.2,3.5", "M11.8,3.5 L14.2,3.5",
        )
    }

    /** "testtube.2" (iOS: Settings > Advanced > Testnet): two test tubes side by side, each with a lip and a fill line.
     *  Drawn here to the same idea. */
    val TestTube2: ImageVector by lazy {
        strokedSymbol(
            "TestTube2",
            // left tube: the lip, the walls and the rounded bottom
            "M4,3.5 L10,3.5", "M5,3.5 L5,17.5 C5,19.4 6.3,20.5 7,20.5 C7.7,20.5 9,19.4 9,17.5 L9,3.5",
            // right tube
            "M14,3.5 L20,3.5", "M15,3.5 L15,17.5 C15,19.4 16.3,20.5 17,20.5 C17.7,20.5 19,19.4 19,17.5 L19,3.5",
            // fill lines and marks
            "M5,12 L9,12", "M15,12 L19,12", "M6.6,7.5 L7.6,7.5", "M16.6,7.5 L17.6,7.5",
        )
    }

    /** A circle as one contour. */
    private fun androidx.compose.ui.graphics.vector.PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx + r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = cx - r, y1 = cy)
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = cx + r, y1 = cy)
        close()
    }
}
