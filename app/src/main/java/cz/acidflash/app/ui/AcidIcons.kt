package cz.acidflash.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Vlastní ikony spodní navigace (7 kusů) místo závislosti
 * material-icons-extended, která kvůli sedmi použitým ikonám nesla
 * tisíce dalších a bez minifikace výrazně nafukovala APK.
 *
 * Jednoduché vlastní vektorové tvary v rastru 24×24; barvu dodá
 * tint v Icon() stejně jako u Material ikon (cesty jsou černé).
 * Popisek sekce je vždy i textově pod ikonou, takže ikona nemusí
 * nést význam sama.
 */
object AcidIcons {

    val Home: ImageVector = acidIcon("AcidHome") {
        filled {
            moveTo(12f, 3f)
            lineTo(22f, 12f); lineTo(19f, 12f); lineTo(19f, 21f)
            lineTo(14f, 21f); lineTo(14f, 15f); lineTo(10f, 15f)
            lineTo(10f, 21f); lineTo(5f, 21f); lineTo(5f, 12f)
            lineTo(2f, 12f)
            close()
        }
    }

    /** Záloha: šipka nahoru do odkládací plochy. */
    val Backup: ImageVector = acidIcon("AcidBackup") {
        filled {
            // Šipka
            moveTo(12f, 3f)
            lineTo(17f, 9f); lineTo(14f, 9f); lineTo(14f, 15f)
            lineTo(10f, 15f); lineTo(10f, 9f); lineTo(7f, 9f)
            close()
            // Plocha s bočnicemi
            rect(4f, 15f, 6f, 21f)
            rect(18f, 15f, 20f, 21f)
            rect(4f, 19f, 20f, 21f)
        }
    }

    /** Nástroje: klíč úhlopříčně, čelist vpravo nahoře. */
    val Tools: ImageVector = acidIcon("AcidTools") {
        filled {
            moveTo(17f, 3f)
            lineTo(20.5f, 4.5f); lineTo(21f, 8f); lineTo(18.5f, 11f)
            lineTo(9f, 20.5f); lineTo(5.5f, 21f); lineTo(3.5f, 19f)
            lineTo(4f, 15.5f); lineTo(13f, 6.5f)
            lineTo(15.5f, 9f); lineTo(17.5f, 7f); lineTo(15f, 5f)
            close()
        }
    }

    /** Katalogy: kniha s hřbetem (vnitřek vyříznutý přes EvenOdd). */
    val Catalogs: ImageVector = acidIcon("AcidCatalogs") {
        filled(evenOdd = true) {
            rect(5f, 3f, 19f, 21f)
            rect(8f, 6f, 16f, 18f)
        }
        filled { rect(5f, 3f, 7f, 21f) }
    }

    /** PC: monitor se stojanem (obrazovka vyříznutá přes EvenOdd). */
    val Computer: ImageVector = acidIcon("AcidComputer") {
        filled(evenOdd = true) {
            rect(3f, 4f, 21f, 16f)
            rect(5.5f, 6.5f, 18.5f, 13.5f)
        }
        filled {
            rect(11f, 16f, 13f, 19f)
            rect(8f, 19f, 16f, 21f)
        }
    }

    /** Expert: terminálové >_ */
    val Terminal: ImageVector = acidIcon("AcidTerminal") {
        filled {
            moveTo(4f, 5f)
            lineTo(12f, 12f); lineTo(4f, 19f)
            lineTo(4f, 15.5f); lineTo(8f, 12f); lineTo(4f, 8.5f)
            close()
            rect(13f, 16f, 20f, 18.5f)
        }
    }

    /** Servis: USB trojzubec. */
    val Usb: ImageVector = acidIcon("AcidUsb") {
        filled {
            // Šipka prostřední větve a koncové body bočních větví
            moveTo(12f, 3.5f)
            lineTo(15f, 9f); lineTo(9f, 9f)
            close()
            rect(4.5f, 5.5f, 7.5f, 8.5f)
            rect(16.5f, 3.5f, 19.5f, 6.5f)
        }
        stroked {
            moveTo(12f, 9f); lineTo(12f, 21f)
            moveTo(12f, 15f); lineTo(6f, 15f); lineTo(6f, 8.5f)
            moveTo(12f, 12f); lineTo(18f, 12f); lineTo(18f, 6.5f)
        }
    }
}

private fun acidIcon(
    name: String,
    block: ImageVector.Builder.() -> Unit,
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply(block).build()

private fun ImageVector.Builder.filled(
    evenOdd: Boolean = false,
    block: PathBuilder.() -> Unit,
) {
    path(
        fill = SolidColor(Color.Black),
        pathFillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero,
        pathBuilder = block,
    )
}

private fun ImageVector.Builder.stroked(block: PathBuilder.() -> Unit) {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    )
}

private fun PathBuilder.rect(left: Float, top: Float, right: Float, bottom: Float) {
    moveTo(left, top)
    lineTo(right, top)
    lineTo(right, bottom)
    lineTo(left, bottom)
    close()
}
