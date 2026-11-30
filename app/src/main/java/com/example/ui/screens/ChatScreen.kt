package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.llm.AuraLoopAgent
import com.example.model.ChatMessage
import com.example.model.ChatRole
import com.example.model.InterventionArm
import com.example.model.PrescriptionDecision
import com.example.ui.components.BentoCard
import com.example.ui.components.RecessedPanel
import com.example.ui.components.StatusPill
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraLoopUiState
import kotlin.math.roundToInt

@Composable
fun ChatScreen(
    state: AuraLoopUiState,
    onUpdateSliders: (stress: Int, relaxation: Int, effectiveness: Int) -> Unit,
    onApplyIntakePriors: () -> Unit,
    onSendMessage: (String) -> Unit,
    onAcceptProtocol: (messageId: String, arm: InterventionArm) -> Unit,
    onPushbackProtocol: (messageId: String, arm: InterventionArm) -> Unit,
    onRunTwoLoopDemo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = AuraTheme.colors
    var checkInExpanded by rememberSaveable { mutableStateOf(true) }
    var draftMessage by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(state.chatMessages.size) {
        if (state.chatMessages.isNotEmpty()) {
            listState.animateScrollToItem(state.chatMessages.lastIndex)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .padding(bottom = 86.dp) // Clearance for floating bottom pill bar
        ) {
            // Top Chat Header: Loop Counter + Multi-Turn Memory (N/20) + Run 2-Loop Guided Demo
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "AURALOOP AGENT · GPT-6-LUNA",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary
                        )
                        Text(
                            text = state.apiKeySourceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusPill(
                            text = "LOOP ${state.beliefState.loopCount}",
                            containerColor = colors.inkPrimary,
                            contentColor = colors.onSolid
                        )
                        StatusPill(
                            text = "${state.agentMemoryTurns}/${AuraLoopAgent.MAX_MEMORY_TURNS}",
                            containerColor = colors.recessed,
                            contentColor = colors.inkPrimary,
                            modifier = Modifier.testTag("memory_turn_counter")
                        )
                    }
                }

                // Run 2-Loop Guided Demo trigger
                Button(
                    onClick = onRunTwoLoopDemo,
                    enabled = !state.isGuidedDemoRunning,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.clinicalSage,
                        contentColor = colors.onSolid
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("run_guided_demo_button")
                ) {
                    if (state.isGuidedDemoRunning) {
                        CircularProgressIndicator(
                            color = colors.onSolid,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = state.guidedDemoStatus ?: "Running 2-Loop Guided Demo...",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.action_run_guided_demo),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                // Collapsible Subjective Check-In Card (Parameters 9, 10, 14)
                BentoCard(contentPadding = 12.dp, modifier = Modifier.testTag("subjective_checkin_card")) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { checkInExpanded = !checkInExpanded }
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "SUBJECTIVE CHECK-IN (S:${state.stressSlider} · R:${state.relaxationSlider} · E:${state.effectivenessSlider})",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkPrimary
                        )
                        Icon(
                            imageVector = if (checkInExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = "Toggle subjective check-in sliders",
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    AnimatedVisibility(visible = checkInExpanded) {
                        Column(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            SubjectiveSliderRow(
                                label = "9. Subjective Stress Rating",
                                value = state.stressSlider,
                                accent = colors.signalRed,
                                onValueChange = { onUpdateSliders(it, state.relaxationSlider, state.effectivenessSlider) },
                                tag = "slider_stress"
                            )
                            SubjectiveSliderRow(
                                label = "10. Subjective Relaxation / State",
                                value = state.relaxationSlider,
                                accent = colors.clinicalSage,
                                onValueChange = { onUpdateSliders(state.stressSlider, it, state.effectivenessSlider) },
                                tag = "slider_relaxation"
                            )
                            SubjectiveSliderRow(
                                label = "14. Perceived Intervention Effectiveness",
                                value = state.effectivenessSlider,
                                accent = colors.inkPrimary,
                                onValueChange = { onUpdateSliders(state.stressSlider, state.relaxationSlider, it) },
                                tag = "slider_effectiveness"
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedButton(
                                onClick = {
                                    onApplyIntakePriors()
                                    checkInExpanded = false
                                },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colors.inkPrimary),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("apply_intake_priors_button")
                            ) {
                                Text(
                                    text = "Calibrate Loop 0 Priors & Request Prescription",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }
            }

            // Chat Transcript
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.chatMessages, key = { it.id }) { msg ->
                    ChatBubbleItem(
                        message = msg,
                        onAcceptProtocol = onAcceptProtocol,
                        onPushbackProtocol = onPushbackProtocol
                    )
                }

                if (state.isAgentThinking) {
                    item {
                        RecessedPanel(modifier = Modifier.fillMaxWidth(0.7f), contentPadding = 12.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    color = colors.inkPrimary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Computing closed-loop response...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.inkSecondary
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Message Composer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draftMessage,
                    onValueChange = { draftMessage = it },
                    placeholder = {
                        Text(
                            text = "Share state or push back (e.g. can't do breathing)...",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkMuted
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.recessed,
                        unfocusedContainerColor = colors.recessed,
                        focusedBorderColor = colors.inkPrimary,
                        unfocusedBorderColor = colors.border,
                        focusedTextColor = colors.inkPrimary,
                        unfocusedTextColor = colors.inkPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_input_field")
                )

                IconButton(
                    onClick = {
                        if (draftMessage.isNotBlank()) {
                            onSendMessage(draftMessage)
                            draftMessage = ""
                        }
                    },
                    modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.inkPrimary)
                        .testTag("chat_send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Send,
                        contentDescription = "Send message",
                        tint = colors.onSolid,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SubjectiveSliderRow(
    label: String,
    value: Int,
    accent: androidx.compose.ui.graphics.Color,
    onValueChange: (Int) -> Unit,
    tag: String
) {
    val colors = AuraTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSecondary
            )
            Text(
                text = "$value / 10",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = accent
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt().coerceIn(1, 10)) },
            valueRange = 1f..10f,
            steps = 8,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = colors.recessed
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun ChatBubbleItem(
    message: ChatMessage,
    onAcceptProtocol: (String, InterventionArm) -> Unit,
    onPushbackProtocol: (String, InterventionArm) -> Unit
) {
    val colors = AuraTheme.colors
    val isUser = message.role == ChatRole.USER

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(if (isUser) 0.84f else 0.96f)
                .clip(
                    RoundedCornerShape(
                        topStart = 18.dp,
                        topEnd = 18.dp,
                        bottomStart = if (isUser) 18.dp else 6.dp,
                        bottomEnd = if (isUser) 6.dp else 18.dp
                    )
                )
                .background(if (isUser) colors.inkPrimary else colors.card)
                .then(
                    if (!isUser) {
                        Modifier.border(
                            1.dp,
                            colors.border,
                            RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 6.dp, bottomEnd = 18.dp)
                        )
                    } else Modifier
                )
                .padding(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isUser) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (message.isOfflineFallback) {
                                "AURALOOP CLINICAL · LOOP ${message.loopIndex}"
                            } else {
                                "GPT-6-LUNA · LOOP ${message.loopIndex}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted
                        )
                        message.responseId?.take(12)?.let { shortId ->
                            Text(
                                text = shortId,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkMuted
                            )
                        }
                    }
                }

                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isUser) colors.onSolid else colors.inkPrimary
                )

                message.entropyRationale?.takeIf { !isUser && it.isNotBlank() }?.let { rationale ->
                    Text(
                        text = rationale,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.clinicalSage
                    )
                }

                // Inline Micro-Intervention Prescription Card
                val arm = message.proposedArm
                if (!isUser && arm != null) {
                    RecessedPanel(modifier = Modifier.fillMaxWidth(), contentPadding = 12.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = arm.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.inkPrimary
                            )
                            StatusPill(
                                text = arm.modalityTag,
                                containerColor = colors.card,
                                contentColor = colors.inkSecondary,
                                borderColor = colors.border
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = arm.cadenceSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        when (message.prescriptionDecision) {
                            PrescriptionDecision.PENDING -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { onAcceptProtocol(message.id, arm) },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.inkPrimary,
                                            contentColor = colors.onSolid
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("accept_protocol_button")
                                    ) {
                                        Text(
                                            text = stringResource(R.string.action_accept_protocol),
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onPushbackProtocol(message.id, arm) },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, colors.signalRed),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.signalRed),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("pushback_protocol_button")
                                    ) {
                                        Text(
                                            text = "Pushback",
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            PrescriptionDecision.ACCEPTED -> {
                                StatusPill(
                                    text = "PROTOCOL ACCEPTED · RUNNING ON LIVE TAB",
                                    containerColor = colors.clinicalSageSoft,
                                    contentColor = colors.clinicalSage
                                )
                            }

                            PrescriptionDecision.PUSHED_BACK -> {
                                StatusPill(
                                    text = "EXCLUDED · ALTERNATIVE SELECTED",
                                    containerColor = colors.signalRedSoft,
                                    contentColor = colors.signalRed
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
