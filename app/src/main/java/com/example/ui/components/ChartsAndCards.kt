package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.model.Hypothesis
import com.example.model.HypothesisBelief
import com.example.model.LoopLogEntry
import com.example.model.WaveformPoint
import com.example.ui.theme.AuraTheme
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Pure White (#FFFFFF) Bento Card with 1.dp #DCDCD6 border and 18.dp rounded corners.
 */
@Composable
fun BentoCard(
    modifier: Modifier = Modifier,
    borderColor: Color = AuraTheme.colors.border,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = AuraTheme.colors.card,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

/**
 * Recessed Soft Stone (#EBEBE6) container for secondary blocks, metric tiles, and JSON panels.
 */
@Composable
fun RecessedPanel(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = AuraTheme.colors.recessed,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

/**
 * Animated 6.dp Signal Red pulsing live telemetry indicator dot.
 */
@Composable
fun PulsingLiveDot(
    isLive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = AuraTheme.colors
    val transition = rememberInfiniteTransition(label = "live_dot_pulse")
    val pulseRadius by transition.animateFloat(
        initialValue = 1f,
        targetValue = 2.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_radius"
    )
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.50f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_alpha"
    )

    val dotColor = if (isLive) colors.signalRed else colors.inkMuted
    Canvas(modifier = modifier.size(16.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val coreRadius = 3.dp.toPx() // 6.dp diameter
        if (isLive) {
            drawCircle(
                color = dotColor.copy(alpha = pulseAlpha),
                radius = coreRadius * pulseRadius,
                center = center
            )
        }
        drawCircle(
            color = dotColor,
            radius = coreRadius,
            center = center
        )
    }
}

/**
 * Sharp monochrome or accented typographic status pill.
 */
@Composable
fun StatusPill(
    text: String,
    containerColor: Color = AuraTheme.colors.recessed,
    contentColor: Color = AuraTheme.colors.inkPrimary,
    borderColor: Color? = null,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(containerColor)
            .then(
                if (borderColor != null) {
                    Modifier.border(1.dp, borderColor, RoundedCornerShape(50))
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1
        )
    }
}

/**
 * Live scrolling HR waveform rendered over a crisp 20.dp dot-grid (#D0D0C8),
 * with dashed Clinical Sage Baseline HR line, active 60s intervention shading,
 * Deep Obsidian smoothed curve, and Signal Red live head marker.
 */
@Composable
fun LiveHrWaveformCanvas(
    waveform: List<WaveformPoint>,
    baselineHrBpm: Double,
    modifier: Modifier = Modifier
) {
    val colors = AuraTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.canvas)
                .border(1.dp, colors.border, RoundedCornerShape(14.dp))
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
            ) {
                val width = size.width
                val height = size.height
                val padLeft = 10.dp.toPx()
                val padRight = 14.dp.toPx()
                val padTop = 14.dp.toPx()
                val padBottom = 14.dp.toPx()
                val plotWidth = max(1f, width - padLeft - padRight)
                val plotHeight = max(1f, height - padTop - padBottom)

                // 20.dp precision dot-grid (#D0D0C8)
                val gridStep = 20.dp.toPx()
                val dotRadius = 1.15.dp.toPx()
                var gx = gridStep / 2f
                while (gx < width) {
                    var gy = gridStep / 2f
                    while (gy < height) {
                        drawCircle(
                            color = colors.dotGrid,
                            radius = dotRadius,
                            center = Offset(gx, gy)
                        )
                        gy += gridStep
                    }
                    gx += gridStep
                }

                if (waveform.isEmpty()) return@Canvas

                val hrValues = waveform.map { it.smoothedBpm } + baselineHrBpm
                val minHr = min(hrValues.minOrNull() ?: 55.0, baselineHrBpm) - 6.0
                val maxHr = max(hrValues.maxOrNull() ?: 105.0, baselineHrBpm) + 6.0
                val span = max(12.0, maxHr - minHr)

                fun yFor(bpm: Double): Float {
                    val norm = ((bpm - minHr) / span).coerceIn(0.0, 1.0).toFloat()
                    return padTop + (1f - norm) * plotHeight
                }

                fun xFor(index: Int, count: Int): Float {
                    if (count <= 1) return padLeft + plotWidth
                    return padLeft + (index.toFloat() / (count - 1).toFloat()) * plotWidth
                }

                // Active session translucent Clinical Sage shading spans
                var spanStart: Int? = null
                for (i in waveform.indices) {
                    val active = waveform[i].duringIntervention
                    if (active && spanStart == null) {
                        spanStart = i
                    } else if (!active && spanStart != null) {
                        val x0 = xFor(spanStart, waveform.size)
                        val x1 = xFor(i - 1, waveform.size)
                        drawRect(
                            color = colors.clinicalSage.copy(alpha = 0.11f),
                            topLeft = Offset(x0, padTop),
                            size = Size(max(4f, x1 - x0), plotHeight)
                        )
                        spanStart = null
                    }
                }
                if (spanStart != null) {
                    val x0 = xFor(spanStart, waveform.size)
                    val x1 = xFor(waveform.lastIndex, waveform.size)
                    drawRect(
                        color = colors.clinicalSage.copy(alpha = 0.11f),
                        topLeft = Offset(x0, padTop),
                        size = Size(max(6f, x1 - x0), plotHeight)
                    )
                }

                // Dashed Clinical Sage Baseline HR reference line
                val baseY = yFor(baselineHrBpm)
                drawLine(
                    color = colors.clinicalSage,
                    start = Offset(padLeft, baseY),
                    end = Offset(padLeft + plotWidth, baseY),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                )

                // Smoothed HR waveform path
                val path = Path()
                waveform.forEachIndexed { idx, pt ->
                    val x = xFor(idx, waveform.size)
                    val y = yFor(pt.smoothedBpm)
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = colors.inkPrimary,
                    style = Stroke(
                        width = 2.4.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )

                // Filtered >25 BPM/s spike indicators (subtle red hollow rings)
                waveform.forEachIndexed { idx, pt ->
                    if (pt.spikeRejected) {
                        val sx = xFor(idx, waveform.size)
                        val sy = yFor(pt.smoothedBpm)
                        drawCircle(
                            color = colors.signalRed,
                            radius = 3.5.dp.toPx(),
                            center = Offset(sx, sy),
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                    }
                }

                // Live Signal Red pulse tip on most recent sample
                val lastPt = waveform.last()
                val tipX = xFor(waveform.lastIndex, waveform.size)
                val tipY = yFor(lastPt.smoothedBpm)
                drawCircle(
                    color = colors.signalRed.copy(alpha = 0.22f),
                    radius = 7.dp.toPx(),
                    center = Offset(tipX, tipY)
                )
                drawCircle(
                    color = colors.signalRed,
                    radius = 3.5.dp.toPx(),
                    center = Offset(tipX, tipY)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(width = 14.dp, height = 2.dp)
                        .background(colors.inkPrimary)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Smoothed HR",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkSecondary
                )
                Spacer(modifier = Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .size(width = 14.dp, height = 2.dp)
                        .background(colors.clinicalSage)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = String.format(Locale.US, "Baseline %.1f BPM", baselineHrBpm),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.clinicalSage
                )
            }
            Text(
                text = "${waveform.size} pts",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkMuted
            )
        }
    }
}

/**
 * Circular 60s countdown progress ring for active micro-intervention sessions.
 */
@Composable
fun CountdownSessionRing(
    remainingSeconds: Int,
    totalSeconds: Int,
    modifier: Modifier = Modifier
) {
    val colors = AuraTheme.colors
    val progressTarget = if (totalSeconds > 0) {
        ((totalSeconds - remainingSeconds).toFloat() / totalSeconds.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = progressTarget,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "session_ring"
    )

    Box(
        modifier = modifier.size(86.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(86.dp)) {
            val strokePx = 6.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            drawArc(
                color = colors.recessed,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            drawArc(
                color = colors.clinicalSage,
                startAngle = -90f,
                sweepAngle = 360f * animatedProgress,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "${remainingSeconds}s",
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary
            )
            Text(
                text = "LEFT",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkMuted
            )
        }
    }
}

/**
 * Animated horizontal probability bar for a single Bayesian root-cause hypothesis.
 */
@Composable
fun HypothesisBarRow(
    belief: HypothesisBelief,
    isDominant: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = AuraTheme.colors
    val barColor = when (belief.hypothesis) {
        Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS -> colors.signalRed
        Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION -> colors.inkPrimary
        Hypothesis.H3_REGULATED_BASELINE -> colors.clinicalSage
    }
    val animatedFraction by animateFloatAsState(
        targetValue = belief.probability.toFloat().coerceIn(0.01f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessLow),
        label = "hypothesis_bar_${belief.hypothesis.code}"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(barColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = belief.hypothesis.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isDominant) FontWeight.Bold else FontWeight.Medium,
                    color = colors.inkPrimary
                )
            }
            Text(
                text = String.format(Locale.US, "%.1f%%", belief.probability * 100.0),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (isDominant) barColor else colors.inkSecondary
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(50))
                .background(colors.recessed)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedFraction)
                    .height(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(barColor)
            )
        }
    }
}

/**
 * Multi-Loop Bayesian Convergence Line Chart (Loop 0 -> Loop 1 -> Loop 2+) over the
 * signature dot-grid, including the dashed 85% convergence threshold line.
 */
@Composable
fun MultiLoopConvergenceChart(
    history: List<LoopLogEntry>,
    modifier: Modifier = Modifier
) {
    val colors = AuraTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(188.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.canvas)
                .border(1.dp, colors.border, RoundedCornerShape(14.dp))
        ) {
            if (history.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(188.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Complete Intake or a 60s Session to plot Loop 0 -> Loop 2 convergence",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkMuted,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(188.dp)
                ) {
                    val width = size.width
                    val height = size.height
                    val padLeft = 18.dp.toPx()
                    val padRight = 18.dp.toPx()
                    val padTop = 16.dp.toPx()
                    val padBottom = 20.dp.toPx()
                    val plotW = max(1f, width - padLeft - padRight)
                    val plotH = max(1f, height - padTop - padBottom)

                    // 20.dp dot grid
                    val step = 20.dp.toPx()
                    val dotR = 1.1.dp.toPx()
                    var gx = step / 2f
                    while (gx < width) {
                        var gy = step / 2f
                        while (gy < height) {
                            drawCircle(colors.dotGrid, dotR, Offset(gx, gy))
                            gy += step
                        }
                        gx += step
                    }

                    fun yForProb(p: Double): Float {
                        val clamped = p.coerceIn(0.0, 1.0).toFloat()
                        return padTop + (1f - clamped) * plotH
                    }

                    fun xForIndex(i: Int, total: Int): Float {
                        if (total <= 1) return padLeft + plotW / 2f
                        return padLeft + (i.toFloat() / (total - 1).toFloat()) * plotW
                    }

                    // 85% convergence target dashed line
                    val targetY = yForProb(0.85)
                    drawLine(
                        color = colors.clinicalSage.copy(alpha = 0.85f),
                        start = Offset(padLeft, targetY),
                        end = Offset(padLeft + plotW, targetY),
                        strokeWidth = 1.4.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                    )

                    val series = listOf(
                        Triple(colors.signalRed, history.map { it.pH1AcuteStress }, "H1"),
                        Triple(colors.inkPrimary, history.map { it.pH2AutonomicFatigue }, "H2"),
                        Triple(colors.clinicalSage, history.map { it.pH3RegulatedBaseline }, "H3")
                    )

                    series.forEach { (seriesColor, values, _) ->
                        if (values.size >= 2) {
                            val linePath = Path()
                            values.forEachIndexed { idx, prob ->
                                val x = xForIndex(idx, values.size)
                                val y = yForProb(prob)
                                if (idx == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
                            }
                            drawPath(
                                path = linePath,
                                color = seriesColor,
                                style = Stroke(
                                    width = 2.2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )
                        }
                        values.forEachIndexed { idx, prob ->
                            val x = xForIndex(idx, values.size)
                            val y = yForProb(prob)
                            drawCircle(color = colors.card, radius = 4.5.dp.toPx(), center = Offset(x, y))
                            drawCircle(color = seriesColor, radius = 3.2.dp.toPx(), center = Offset(x, y))
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                LegendSwatch("H1 Stress", colors.signalRed)
                LegendSwatch("H2 Fatigue", colors.inkPrimary)
                LegendSwatch("H3 Baseline", colors.clinicalSage)
            }
            Text(
                text = "Target >= 85%",
                style = MaterialTheme.typography.labelSmall,
                color = colors.clinicalSage
            )
        }
    }
}

@Composable
private fun LegendSwatch(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = AuraTheme.colors.inkSecondary
        )
    }
}
