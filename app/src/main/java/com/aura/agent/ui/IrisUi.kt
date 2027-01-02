package com.aura.agent.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.agent.Iris

/** Iris in the model sheet: tap it to switch it on or off; while it is on, its two models are shown and can be changed. */
@Composable
internal fun IrisRow(on: Boolean, strong: String, quick: String, onToggle: (Boolean) -> Unit, onModels: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(14.dp)).background(if (on) A.bubble else Color.Transparent)
        .border(1.dp, if (on) A.accent.copy(alpha = 0.6f) else A.border, RoundedCornerShape(14.dp)).animateContentSize().testTag("iris"),
) {
    Row(Modifier.fillMaxWidth().clickable { onToggle(!on) }.padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp).testTag("iris-row"), verticalAlignment = Alignment.CenterVertically) {
        AIcon(R.drawable.ic_eye, tint = A.accent, size = 20.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Iris.NAME, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(Iris.BLURB, color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Spacer(Modifier.width(8.dp))
        AuraSwitch(on, "iris-toggle") { onToggle(it) }
    }
    if (on) Row(Modifier.fillMaxWidth().clickable(onClick = onModels).padding(start = 46.dp, end = 14.dp, bottom = 12.dp).testTag("iris-models"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Plans and hard steps: $strong", color = A.text, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("iris-strong"))
            Text(if (quick == strong) "Simple steps: the same model" else "Simple steps: $quick", color = A.text, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("iris-quick"))
        }
        Text("Change", color = A.accent, fontSize = 13.sp)
    }
}

/** Which model plans and does the hard steps, and which one the simple steps; Auto lets the app pick from the models the user has. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IrisSheet(vm: MainVM, onDismiss: () -> Unit) {
    val s by vm.extras.iris.collectAsState()
    var pick by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = A.bg, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f).padding(horizontal = 16.dp).testTag("iris-sheet")) {
            if (pick == "strong") {
                ModelPicker(vm, "Strong model", "Plans the work, writes code, finds faults and makes the final decision.", "Auto", "The chat's model, or your strongest one in Auto mode",
                    s.strongProviderId, s.strongModel, "iris-strong", { pick = "" }) { p, m -> vm.extras.setIris(s.copy(strongProviderId = p, strongModel = m)); pick = "" }
                return@Column
            }
            if (pick == "quick") {
                ModelPicker(vm, "Quick model", "Looks for files, reads logs, searches and runs simple commands. A step it can't do goes to the strong model.", "Auto", "A quick, cheap model you already have",
                    s.quickProviderId, s.quickModel, "iris-quick", { pick = "" }) { p, m -> vm.extras.setIris(s.copy(quickProviderId = p, quickModel = m)); pick = "" }
                return@Column
            }
            Text("${Iris.NAME} models", color = A.text, fontFamily = HeadFont, fontSize = 24.sp, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
            @Composable fun row(title: String, sub: String, model: String, auto: Boolean, tag: String) = Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, A.border, RoundedCornerShape(14.dp)).clickable { pick = tag }.padding(14.dp).testTag("iris-pick-$tag"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(sub, color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
                    Text((if (auto) "Auto: " else "") + model, color = A.accent, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                }
                AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 16.dp)
            }
            row("Strong model", "Plans, codes, debugs and decides", Iris.strongLabel(vm.store, s), s.strongModel.isBlank(), "strong")
            row("Quick model", "Searches, reads logs and runs simple commands", Iris.quickLabel(vm.store, s), s.quickModel.isBlank(), "quick")
            Text("Every step starts a fresh AI with an empty memory. It gets only its task and the notes it needs, and closes when the step is done.", color = A.dim, fontSize = 12.5.sp, lineHeight = 18.sp, modifier = Modifier.padding(4.dp))
        }
    }
}

/** Iris at work in this chat: how many steps are done and who works now. Tap it to see the whole checklist. */
@Composable
internal fun IrisStrip(chatId: String?) {
    val all by Iris.live.collectAsState()
    val l = chatId?.let { all[it] } ?: return
    var open by rememberSaveable(chatId) { mutableStateOf(false) }
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 3.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp))
            .background(A.surface).animateContentSize().testTag("iris-strip"),
    ) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            AIcon(R.drawable.ic_eye, tint = if (l.running) A.accent else A.dim, size = 16.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).padding(vertical = 3.dp)) {
                Text("${Iris.NAME} · ${l.done} of ${l.steps.size} done", color = A.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("iris-strip-text"))
                val now = l.steps.firstOrNull { it.status == "running" }
                Text(when {
                    now != null -> "${now.role}: ${now.title}"
                    l.state == "done" -> "The checklist is finished"
                    l.state == "failed" -> "A step failed: " + l.steps.firstOrNull { it.status == "failed" }?.title.orEmpty()
                    l.running -> "Starting the next step"
                    else -> "Stopped. Send \"continue\" to go on"
                }, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("iris-strip-now"))
            }
            if (!l.running) IconBtn(R.drawable.ic_close, { Iris.dismiss(chatId) }, tint = A.dim, size = 34.dp, modifier = Modifier.testTag("iris-close"))
        }
        if (open) Column(Modifier.padding(start = 14.dp, end = 12.dp, bottom = 10.dp).testTag("iris-steps"), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (t in l.steps) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(when (t.status) { "done" -> A.accent; "failed" -> A.danger; "running" -> A.text; else -> A.dim }))
                Spacer(Modifier.width(8.dp))
                Text(t.title, color = A.text, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(t.role + (if (t.model.isNotBlank()) " · ${t.model}" else ""), color = A.dim, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 190.dp))
            }
        }
    }
}
