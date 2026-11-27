package com.fcaronte.aabrowser.utils

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.WbSunny
import org.junit.Assert.assertTrue
import org.junit.Test

/** Le icone del meteo di Compose diventano dati SVG per la pagina della Wide. */
class ImageVectorSvgTest {
    @Test fun cloudBecomesAPath() {
        val d = ImageVectorSvg.pathData(Icons.Default.Cloud)
        assertTrue(d, d.startsWith("M"))
        assertTrue(d.contains("C") || d.contains("c"))
        assertTrue(d.contains("Z") || d.contains("z"))
    }

    @Test fun sunHasSeveralParts() {
        val d = ImageVectorSvg.pathData(Icons.Default.WbSunny)
        assertTrue(d.length > 100)
        assertTrue(!d.contains("NaN"))
    }
}
