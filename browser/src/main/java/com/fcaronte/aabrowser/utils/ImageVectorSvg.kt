// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.utils

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath

/**
 * I percorsi di un'icona di Compose (Material) come dati di un `<path d="…">` SVG: così la home della Wide, che è una pagina,
 * disegna la stessa icona della Main (non un'emoji, diversa su ogni telefono). Le icone sono su una griglia di 24 unità.
 */
object ImageVectorSvg {
    fun pathData(icon: ImageVector): String {
        val out = StringBuilder()
        fun walk(node: VectorNode) {
            when (node) {
                is VectorGroup -> node.forEach { walk(it) }
                is VectorPath -> out.append(toSvg(node.pathData)).append(' ')
            }
        }
        walk(icon.root)
        return out.toString().trim()
    }

    internal fun toSvg(nodes: List<PathNode>): String {
        val s = StringBuilder()
        fun n(vararg v: Float) = v.joinToString(" ") { "%.3f".format(java.util.Locale.ROOT, it) }
        for (node in nodes) {
            when (node) {
                is PathNode.Close -> s.append("Z")
                is PathNode.MoveTo -> s.append("M").append(n(node.x, node.y))
                is PathNode.RelativeMoveTo -> s.append("m").append(n(node.dx, node.dy))
                is PathNode.LineTo -> s.append("L").append(n(node.x, node.y))
                is PathNode.RelativeLineTo -> s.append("l").append(n(node.dx, node.dy))
                is PathNode.HorizontalTo -> s.append("H").append(n(node.x))
                is PathNode.RelativeHorizontalTo -> s.append("h").append(n(node.dx))
                is PathNode.VerticalTo -> s.append("V").append(n(node.y))
                is PathNode.RelativeVerticalTo -> s.append("v").append(n(node.dy))
                is PathNode.CurveTo -> s.append("C").append(n(node.x1, node.y1, node.x2, node.y2, node.x3, node.y3))
                is PathNode.RelativeCurveTo -> s.append("c").append(n(node.dx1, node.dy1, node.dx2, node.dy2, node.dx3, node.dy3))
                is PathNode.ReflectiveCurveTo -> s.append("S").append(n(node.x1, node.y1, node.x2, node.y2))
                is PathNode.RelativeReflectiveCurveTo -> s.append("s").append(n(node.dx1, node.dy1, node.dx2, node.dy2))
                is PathNode.QuadTo -> s.append("Q").append(n(node.x1, node.y1, node.x2, node.y2))
                is PathNode.RelativeQuadTo -> s.append("q").append(n(node.dx1, node.dy1, node.dx2, node.dy2))
                is PathNode.ReflectiveQuadTo -> s.append("T").append(n(node.x, node.y))
                is PathNode.RelativeReflectiveQuadTo -> s.append("t").append(n(node.dx, node.dy))
                is PathNode.ArcTo -> s.append("A").append(n(node.horizontalEllipseRadius, node.verticalEllipseRadius, node.theta))
                    .append(if (node.isMoreThanHalf) " 1" else " 0").append(if (node.isPositiveArc) " 1 " else " 0 ").append(n(node.arcStartX, node.arcStartY))
                is PathNode.RelativeArcTo -> s.append("a").append(n(node.horizontalEllipseRadius, node.verticalEllipseRadius, node.theta))
                    .append(if (node.isMoreThanHalf) " 1" else " 0").append(if (node.isPositiveArc) " 1 " else " 0 ").append(n(node.arcStartDx, node.arcStartDy))
            }
            s.append(' ')
        }
        return s.toString().trim()
    }
}
