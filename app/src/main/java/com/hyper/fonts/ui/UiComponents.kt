package com.hyper.fonts.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/** Semantic tone mapped strictly onto Miuix colorScheme tokens. */
internal enum class UiTone { NEUTRAL, HIGHLIGHT, WARNING, ERROR }

@Composable
internal fun StatusPill(
    text: String,
    tone: UiTone = UiTone.NEUTRAL,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val (container, content) = when (tone) {
        UiTone.NEUTRAL -> colors.secondaryContainer to colors.onSurface
        UiTone.HIGHLIGHT -> colors.primaryContainer to colors.onPrimaryContainer
        UiTone.WARNING -> colors.tertiaryContainer to colors.onTertiaryContainer
        UiTone.ERROR -> colors.errorContainer to colors.onErrorContainer
    }
    Surface(
        modifier = modifier,
        color = container,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Rounded inner preview stage using the canvas `surface` token for clear contrast against cards. */
@Composable
internal fun GlyphStage(
    text: String,
    fontFamily: FontFamily?,
    fontSizeSp: Float = 15f,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    val colors = MiuixTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = colors.surface,
        shape = RoundedCornerShape(12.dp),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            fontFamily = fontFamily,
            fontSize = fontSizeSp.sp,
            color = colors.onSurface,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun LabelValueRow(
    label: String,
    value: String,
    valueColor: Color? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(end = 12.dp),
            fontSize = 13.sp,
            color = colors.onSurfaceVariantSummary,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            fontSize = 13.sp,
            color = valueColor ?: colors.onSurface,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun CoverageBar(
    ratio: Double,
    low: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val clamped = ratio.coerceIn(0.0, 1.0).toFloat()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(7.dp)
            .clip(RoundedCornerShape(999.dp)),
    ) {
        Surface(
            color = colors.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().height(7.dp),
        ) {}
        if (clamped > 0f) {
            Surface(
                color = if (low) colors.error else colors.primary,
                modifier = Modifier.fillMaxWidth(fraction = clamped).height(7.dp),
            ) {}
        }
    }
}

@Composable
internal fun NoticeBanner(
    title: String,
    detail: String,
    tone: UiTone,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val (container, content) = when (tone) {
        UiTone.NEUTRAL -> colors.secondaryContainer to colors.onSurface
        UiTone.HIGHLIGHT -> colors.primaryContainer to colors.onPrimaryContainer
        UiTone.WARNING -> colors.tertiaryContainer to colors.onTertiaryContainer
        UiTone.ERROR -> colors.errorContainer to colors.onErrorContainer
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = container,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = content)
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    modifier = Modifier.padding(top = 3.dp),
                    fontSize = 12.sp,
                    color = content,
                )
            }
        }
    }
}

internal fun badgeTone(badge: LibraryFontBadge): UiTone = when (badge) {
    LibraryFontBadge.ACTIVE_SCHEME -> UiTone.HIGHLIGHT
    LibraryFontBadge.SYSTEM_CURRENT_FONT -> UiTone.NEUTRAL
    LibraryFontBadge.CURRENT_DEVICE_FONT -> UiTone.WARNING
}

internal fun deployabilityTone(status: com.hyper.fonts.sfnt.DeployabilityStatus): UiTone =
    if (status == com.hyper.fonts.sfnt.DeployabilityStatus.READY) UiTone.HIGHLIGHT else UiTone.WARNING

/** Shared Miuix secondary-confirmation dialog for destructive or reboot actions. */
@Composable
internal fun MiuixConfirmDialog(
    show: Boolean,
    title: String,
    summary: String,
    confirmLabel: String,
    cancelLabel: String = "取消",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    WindowDialog(
        show = show,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                text = cancelLabel,
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = confirmLabel,
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

/** Linear power icon matching Miuix outlined icon strokes; Miuix 0.9.4 has no power glyph. */
@Composable
internal fun PowerIcon(
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = MiuixTheme.colorScheme.onSurface,
) {
    Canvas(
        modifier = modifier
            .size(24.dp)
            .semantics(mergeDescendants = true) {
                if (contentDescription != null) this.contentDescription = contentDescription
            },
    ) {
        val stroke = 2.dp.toPx()
        val radius = size.minDimension / 2f - stroke / 2f - 1.dp.toPx()
        val cx = size.width / 2f
        val cy = size.height / 2f + radius * 0.14f
        drawArc(
            color = tint,
            startAngle = -50f,
            sweepAngle = 280f,
            useCenter = false,
            topLeft = Offset(cx - radius, cy - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = tint,
            start = Offset(cx, cy - radius * 1.05f),
            end = Offset(cx, cy - radius * 0.12f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

internal fun Modifier.sectionCard() = fillMaxWidth().padding(horizontal = 12.dp)
