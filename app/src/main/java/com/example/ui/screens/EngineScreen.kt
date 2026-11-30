package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BanditArmStats
import com.example.model.BanditMode
import com.example.model.InterventionArm
import com.example.ui.components.BentoCard
import com.example.ui.components.HypothesisBarRow
import com.example.ui.components.MultiLoopConvergenceChart
import com.example.ui.components.RecessedPanel
import com.example.ui.components.StatusPill
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraLoopUiState
import java.util.Locale

@Composable
fun EngineScreen(
    state: AuraLoopUiState,
    onSetBanditMode: (BanditMode) -> Unit,
    onSelectArm: (InterventionArm) -> Unit,
    onClearExcludedArms: () -> Unit,
    onExportCsv: () -> Unit,
    onResetExperiment: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = AuraTheme.colors
    val belief = state.beliefState

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Bayesian Posterior Bars + Entropy H & Info Gain ΔH
            item {
                BentoCard(modifier = Modifier.testTag("bayesian_posteriors_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "BAYESIAN ROOT-CAUSE ENGINE",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Loop ${belief.loopCount} · Target >= 85% confidence",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkSecondary
                            )
                        }
                        StatusPill(
                            text = if (belief.isConverged) "CONVERGED" else "CONVERGING",
                            containerColor = if (belief.isConverged) colors.clinicalSage else colors.recessed,
                            contentColor = if (belief.isConverged) colors.onSolid else colors.inkPrimary
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        belief.beliefs.forEach { item ->
                            HypothesisBarRow(
                                belief = item,
                                isDominant = item.hypothesis == belief.dominantHypothesis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Shannon Entropy H(P) + Expected Info Gain ΔH + Dominant Confidence
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RecessedPanel(modifier = Modifier.weight(1f), contentPadding = 10.dp) {
                            Text(
                                text = "ENTROPY H(P)",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkSecondary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = String.format(Locale.US, "%.3f", belief.entropyBits),
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "bits (max 1.585)",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkMuted
                            )
                        }
                        RecessedPanel(modifier = Modifier.weight(1f), contentPadding = 10.dp) {
                            Text(
                                text = "INFO GAIN ΔH",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkSecondary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = String.format(Locale.US, "%+.3f", belief.expectedInfoGainBits),
                                style = MaterialTheme.typography.titleLarge,
                                color = if (belief.expectedInfoGainBits > 0.0) colors.clinicalSage else colors.inkPrimary
                            )
                            Text(
                                text = "bits gained",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkMuted
                            )
                        }
                        RecessedPanel(modifier = Modifier.weight(1f), contentPadding = 10.dp) {
                            Text(
                                text = "CONFIDENCE",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkSecondary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = String.format(Locale.US, "%.1f%%", belief.dominantConfidence * 100.0),
                                style = MaterialTheme.typography.titleLarge,
                                color = if (belief.isConverged) colors.clinicalSage else colors.signalRed
                            )
                            Text(
                                text = "vs 85.0% goal",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkMuted
                            )
                        }
                    }
                }
            }

            // Multi-Armed Bandit Toggle (Thompson Sampling vs UCB1) + Ranked Arms
            item {
                BentoCard(modifier = Modifier.testTag("bandit_arms_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "MULTI-ARMED BANDIT",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary
                        )
                        val hasExcluded = belief.armStats.any { it.isExcluded }
                        if (hasExcluded) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(colors.recessed)
                                    .clickable(onClick = onClearExcludedArms)
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                                    .testTag("restore_arms_button")
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = "Restore excluded arms",
                                        tint = colors.inkPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Restore Arms",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkPrimary
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Segmented Bandit Mode Toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.recessed)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        BanditMode.entries.forEach { mode ->
                            val selected = belief.banditMode == mode
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 42.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) colors.inkPrimary else colors.recessed)
                                    .clickable { onSetBanditMode(mode) }
                                    .testTag("bandit_mode_${mode.name.lowercase(Locale.US)}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = mode.displayName,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) colors.onSolid else colors.inkSecondary
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        belief.armStats.forEachIndexed { rankIndex, armStat ->
                            BanditArmRow(
                                rank = rankIndex + 1,
                                stats = armStat,
                                banditMode = belief.banditMode,
                                isRecommended = armStat.arm == belief.recommendedArm,
                                onSelect = { onSelectArm(armStat.arm) }
                            )
                        }
                    }
                }
            }

            // Multi-Loop Convergence Line Chart + Export convergence_log.csv
            item {
                BentoCard(modifier = Modifier.testTag("convergence_chart_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "MULTI-LOOP CONVERGENCE",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary
                        )
                        Text(
                            text = "${belief.history.size} logged step(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    MultiLoopConvergenceChart(history = belief.history)

                    if (belief.history.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        RecessedPanel(modifier = Modifier.fillMaxWidth(), contentPadding = 10.dp) {
                            belief.history.takeLast(4).forEach { entry ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "L${entry.loopIndex} · ${entry.dominantHypothesis.shortName}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.inkPrimary
                                    )
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%.0f%% · H=%.2f",
                                            entry.dominantConfidence * 100.0,
                                            entry.entropyBits
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (entry.isConverged) colors.clinicalSage else colors.inkSecondary
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onExportCsv,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.inkPrimary,
                                contentColor = colors.onSolid
                            ),
                            modifier = Modifier
                                .weight(1.4f)
                                .heightIn(min = 50.dp)
                                .testTag("export_csv_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_export_csv),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = onResetExperiment,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, colors.border),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary),
                            modifier = Modifier
                                .weight(0.6f)
                                .heightIn(min = 50.dp)
                                .testTag("reset_engine_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.RestartAlt,
                                contentDescription = "Reset experiment",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Reset",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BanditArmRow(
    rank: Int,
    stats: BanditArmStats,
    banditMode: BanditMode,
    isRecommended: Boolean,
    onSelect: () -> Unit
) {
    val colors = AuraTheme.colors
    val borderColor = when {
        isRecommended -> colors.clinicalSage
        stats.isExcluded -> colors.border
        else -> colors.border
    }
    val bgColor = when {
        isRecommended -> colors.clinicalSageSoft.copy(alpha = 0.45f)
        stats.isExcluded -> colors.recessed.copy(alpha = 0.6f)
        else -> colors.card
    }

    val primaryScoreLabel = when (banditMode) {
        BanditMode.THOMPSON_SAMPLING -> String.format(Locale.US, "TS %.2f", stats.lastSampledScore)
        BanditMode.UCB1 -> String.format(Locale.US, "UCB %.2f", stats.ucbScore)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(if (isRecommended) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 11.dp)
            .testTag("bandit_arm_${stats.arm.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "#$rank",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isRecommended) colors.clinicalSage else colors.inkMuted
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stats.arm.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (stats.isExcluded) colors.inkMuted else colors.inkPrimary
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = String.format(
                    Locale.US,
                    "%s · Beta(%.1f, %.1f) · %d pull(s)",
                    stats.arm.modalityTag,
                    stats.alpha,
                    stats.beta,
                    stats.pulls
                ),
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkSecondary
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Column(horizontalAlignment = Alignment.End) {
            StatusPill(
                text = when {
                    stats.isExcluded -> "EXCLUDED"
                    isRecommended -> "ACTIVE · $primaryScoreLabel"
                    else -> primaryScoreLabel
                },
                containerColor = when {
                    stats.isExcluded -> colors.signalRedSoft
                    isRecommended -> colors.clinicalSage
                    else -> colors.recessed
                },
                contentColor = when {
                    stats.isExcluded -> colors.signalRed
                    isRecommended -> colors.onSolid
                    else -> colors.inkPrimary
                }
            )
        }
    }
}
