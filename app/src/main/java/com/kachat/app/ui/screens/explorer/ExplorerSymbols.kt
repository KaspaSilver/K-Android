package com.kachat.app.ui.screens.explorer

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * SF Symbols the Explorer draws that Material has no icon for, as stroked or filled vectors so
 * they tint and size like any other icon.
 */
object ExplorerSymbols {
    private fun stroked(name: String, width: Float = 1.6f, build: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = build,
        ).build()

    /** "cube.transparent": a cube with its inner edges drawn part of the way, the Explorer's tab icon (iOS `AppTab.explorer`). */
    val CubeTransparent: ImageVector by lazy {
        stroked("CubeTransparent") {
            // the outline
            moveTo(12f, 2.5f); lineTo(20.5f, 7.2f); lineTo(20.5f, 16.8f); lineTo(12f, 21.5f)
            lineTo(3.5f, 16.8f); lineTo(3.5f, 7.2f); close()
            // the front corner's three edges, stopping short of the outline
            moveTo(12f, 12f); lineTo(7.4f, 9.4f)
            moveTo(12f, 12f); lineTo(16.6f, 9.4f)
            moveTo(12f, 12f); lineTo(12f, 17.2f)
            // and the back corner's, seen through it: only their outer ends
            moveTo(12f, 2.5f); lineTo(12f, 6.3f)
            moveTo(3.5f, 16.8f); lineTo(6.8f, 14.9f)
            moveTo(20.5f, 16.8f); lineTo(17.2f, 14.9f)
        }
    }

    /** "cube.transparent.fill": a solid cube, its front edges cut through and the back ones in dashes (block rows, a
     *  block's page). */
    val CubeTransparentFill: ImageVector by lazy {
        ImageVector.Builder(name = "CubeTransparentFill", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                androidx.compose.ui.graphics.vector.addPathNodes("M12,2.4L20.5,7.2V16.8L12,21.6L3.5,16.8V7.2ZM11.53,13.00L11.53,22.20L12.47,22.20L12.47,13.00ZM11.37,11.09L3.23,6.39L2.76,7.21L10.90,11.91ZM13.10,11.91L21.24,7.21L20.77,6.39L12.63,11.09ZM12.47,10.40L12.47,8.20L11.53,8.20L11.53,10.40ZM12.47,6.60L12.47,4.40L11.52,4.40L11.52,6.60ZM13.15,13.21L15.05,14.31L15.53,13.49L13.62,12.39ZM16.44,15.11L18.34,16.21L18.82,15.39L16.91,14.29ZM10.38,12.39L8.47,13.49L8.95,14.31L10.85,13.21ZM7.09,14.29L5.18,15.39L5.66,16.21L7.56,15.11Z"),
                pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd,
                fill = SolidColor(Color.Black),
            ).build()
    }

    /** "hammer.fill": its handle toward the lower left (a block's mining reward). */
    val HammerFill: ImageVector by lazy {
        ImageVector.Builder(name = "HammerFill", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                androidx.compose.ui.graphics.vector.addPathNodes("M11.1,9.3L14.2,12.4L5.9,21.2C5.1,22 3.9,22 3.1,21.2C2.2,20.4 2.2,19.1 3,18.3ZM8.6,5.3C11,3 14.4,2.9 16.8,5L20,8.1L21.4,7.9L22.8,9.3L19.4,13L18,11.6L18.1,10.2L17,9.2L14.9,11.4L12.1,8.6L13.4,7.1C12.2,5.8 10.3,5.3 8.6,5.3Z"),
                fill = SolidColor(Color.Black),
            ).build()
    }

    /** "cube.fill": a solid cube, its three faces a hair apart. */
    val CubeFill: ImageVector by lazy {
        ImageVector.Builder(
            name = "CubeFill",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).path(fill = SolidColor(Color.Black)) {
            // three faces, a hair apart, so the edges read
            moveTo(12f, 2.6f); lineTo(20.2f, 7.1f); lineTo(12f, 11.6f); lineTo(3.8f, 7.1f); close()
            moveTo(3.4f, 7.9f); lineTo(11.5f, 12.4f); lineTo(11.5f, 21.4f); lineTo(3.4f, 16.9f); close()
            moveTo(20.6f, 7.9f); lineTo(12.5f, 12.4f); lineTo(12.5f, 21.4f); lineTo(20.6f, 16.9f); close()
        }.build()
    }

    /** "cube": an outlined cube (a block's parents and children). */
    val Cube: ImageVector by lazy {
        stroked("Cube") {
            moveTo(12f, 2.5f); lineTo(20.5f, 7.2f); lineTo(20.5f, 16.8f); lineTo(12f, 21.5f)
            lineTo(3.5f, 16.8f); lineTo(3.5f, 7.2f); close()
            moveTo(3.5f, 7.2f); lineTo(12f, 12f); lineTo(20.5f, 7.2f)
            moveTo(12f, 12f); lineTo(12f, 21.5f)
        }
    }
}
