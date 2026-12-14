package dev.starfish.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Where a phone camera lands to set up the servers: the README's one-command Docker setup. */
internal const val SetupGuideUrl = "https://github.com/prdpx7/starfish#set-up-the-servers-with-one-command"

/** The dark modules of a QR code for [text], row by row; square, without the quiet zone. */
internal fun qrModules(text: String): List<BooleanArray> {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
    return List(matrix.height) { y -> BooleanArray(matrix.width) { x -> matrix[x, y] } }
}

/**
 * A QR code a phone can scan from the sofa: dark on white with its quiet zone, since phone cameras
 * read inverted codes poorly. Drawn as rectangles, so it stays sharp at any size.
 */
@Composable
internal fun QrCode(text: String, label: String, modifier: Modifier = Modifier, size: Dp = 180.dp) {
    val modules = remember(text) { qrModules(text) }
    Canvas(modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(12.dp).size(size)
        .semantics { contentDescription = label }) {
        val cell = this.size.width / modules.size
        modules.forEachIndexed { y, row ->
            row.forEachIndexed { x, dark ->
                // A hair of overlap hides seams between neighbouring modules.
                if (dark) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + .5f, cell + .5f))
            }
        }
    }
}
