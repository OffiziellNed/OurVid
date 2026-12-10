package com.offiziellned.ourvid.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.offiziellned.ourvid.R

/** Warna diambil dari logo OurVid. */
object OV {
    val Bg = Color(0xFF3F4126)
    val Surface = Color(0xFF50532F)
    val Line = Color(0xFF6E7145)
    val Divider = Color(0xFF62653C)
    val ButtonLine = Color(0xFF7C7F50)
    val Yellow = Color(0xFFF7D876)
    val Cream = Color(0xFFFBF3DA)
    val Muted = Color(0xFFD6CFAA)
    val Faint = Color(0xFF8C8A66)
    val Selected = Color(0xFF5E5A2E)
    val KnobOff = Color(0xFFA9A57F)
    val Copyright = Color(0xFFA9A57F)
}

val Outfit = FontFamily(
    Font(R.font.outfit_regular, FontWeight.Normal),
    Font(R.font.outfit_medium, FontWeight.Medium),
    Font(R.font.outfit_semibold, FontWeight.SemiBold),
    Font(R.font.outfit_bold, FontWeight.Bold)
)

/** Garis tepi putus-putus untuk kualitas yang tidak tersedia. */
fun Modifier.dashedBorder(color: Color, radius: Dp, width: Dp = 1.5.dp) = drawBehind {
    val w = width.toPx()
    drawRoundRect(
        color = color,
        topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
        size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
        cornerRadius = CornerRadius(radius.toPx()),
        style = Stroke(width = w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
    )
}
