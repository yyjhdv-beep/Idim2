package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.DownloadSegmentEntity
import com.example.data.DownloadStatus
import com.example.data.FileCategory
import com.example.data.TelemetrySample
import com.example.ui.theme.PrismAmber
import com.example.ui.theme.PrismCoral
import com.example.ui.theme.PrismCyan
import com.example.ui.theme.PrismEmerald
import com.example.ui.theme.PrismViolet

@Composable
fun SegmentedProgressBar(
    segments: List<DownloadSegmentEntity>,
    overallProgress: Float,
    status: DownloadStatus,
    modifier: Modifier = Modifier,
    height: Dp = 8.dp
) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val activeBrush = when (status) {
        DownloadStatus.COMPLETED -> PrismEmerald
        DownloadStatus.PAUSED -> PrismAmber
        DownloadStatus.FAILED -> PrismCoral
        else -> null
    }
    val animatedOverall by animateFloatAsState(
        targetValue = overallProgress.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = 300f),
        label = "overall_progress"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(trackColor)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (segments.size <= 1) {
                val fillW = w * animatedOverall
                if (fillW > 0f) {
                    val brush = if (activeBrush != null) {
                        Brush.horizontalGradient(listOf(activeBrush, activeBrush))
                    } else {
                        Brush.horizontalGradient(listOf(primaryColor, secondaryColor))
                    }
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset.Zero,
                        size = Size(fillW, h),
                        cornerRadius = CornerRadius(h / 2f, h / 2f)
                    )
                }
            } else {
                val gap = 2.dp.toPx()
                val segCount = segments.size
                val segWidth = ((w - gap * (segCount - 1)) / segCount).coerceAtLeast(2f)

                segments.forEachIndexed { idx, seg ->
                    val x = idx * (segWidth + gap)
                    val segProg = seg.progressFraction.coerceIn(0f, 1f)
                    val colorStart = activeBrush ?: if (idx % 2 == 0) primaryColor else secondaryColor
                    val colorEnd = activeBrush ?: if (idx % 2 == 0) secondaryColor else primaryColor

                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.05f),
                        topLeft = Offset(x, 0f),
                        size = Size(segWidth, h),
                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                    )

                    if (segProg > 0f) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(colorStart, colorEnd),
                                startX = x,
                                endX = x + segWidth
                            ),
                            topLeft = Offset(x, 0f),
                            size = Size(segWidth * segProg, h),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ThroughputSparkline(
    samples: List<TelemetrySample>,
    modifier: Modifier = Modifier
) {
    val lineStart = MaterialTheme.colorScheme.primary
    val lineEnd = MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val padTop = 8.dp.toPx()
        val padBottom = 8.dp.toPx()
        val usableH = (h - padTop - padBottom).coerceAtLeast(1f)

        for (i in 0..3) {
            val y = padTop + (usableH / 3f) * i
            drawLine(
                color = gridColor,
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1.dp.toPx()
            )
        }

        val pts = if (samples.size >= 2) {
            samples
        } else {
            listOf(TelemetrySample(0L, 0L), TelemetrySample(1L, 0L))
        }
        val maxVal = (pts.maxOfOrNull { it.totalSpeedBytesPerSec } ?: 0L).coerceAtLeast(1024L * 256L)

        val linePath = Path()
        val fillPath = Path()
        val stepX = w / (pts.size - 1).coerceAtLeast(1)

        pts.forEachIndexed { index, sample ->
            val x = index * stepX
            val ratio = (sample.totalSpeedBytesPerSec.toDouble() / maxVal.toDouble()).toFloat().coerceIn(0f, 1f)
            val y = padTop + usableH * (1f - ratio)
            if (index == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo((pts.size - 1) * stepX, h)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    lineStart.copy(alpha = 0.28f),
                    lineEnd.copy(alpha = 0.04f),
                    Color.Transparent
                ),
                startY = padTop,
                endY = h
            )
        )

        drawPath(
            path = linePath,
            brush = Brush.horizontalGradient(listOf(lineStart, lineEnd)),
            style = Stroke(
                width = 2.5.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

@Composable
fun StatusBadge(status: DownloadStatus, modifier: Modifier = Modifier) {
    val (bg, fg) = when (status) {
        DownloadStatus.DOWNLOADING, DownloadStatus.PROBING ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        DownloadStatus.QUEUED ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        DownloadStatus.COMPLETED ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        DownloadStatus.PAUSED ->
            PrismAmber.copy(alpha = 0.16f) to PrismAmber
        DownloadStatus.FAILED ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }

    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(fg)
            )
            Text(
                text = stringResource(status.labelRes),
                style = MaterialTheme.typography.labelSmall,
                color = fg
            )
        }
    }
}

@Composable
fun CategoryIconBadge(category: FileCategory, modifier: Modifier = Modifier) {
    val (icon, tint) = when (category) {
        FileCategory.MEDIA -> Icons.Rounded.PlayCircle to PrismViolet
        FileCategory.DOCUMENTS -> Icons.Rounded.Description to PrismCyan
        FileCategory.ARCHIVES -> Icons.Rounded.Archive to PrismAmber
        FileCategory.PROGRAMS -> Icons.Rounded.Memory to PrismEmerald
        else -> Icons.Rounded.InsertDriveFile to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.25f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = stringResource(category.labelRes),
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}
