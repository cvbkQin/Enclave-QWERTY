package cn.enclavekb.enclave.ime.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.logic.engine.CharacterPartsTable

@Composable
internal fun PartEntry(model: KeyboardModel, frame: PartsSession) {
    val epoch = model.partsGeneration
    val colors = LocalKeyboardColors.current
    Text(PartsCopy.title, Modifier.background(colors.returnSoft, RoundedCornerShape(10.dp))
        .clickable { model.enterParts(epoch, frame) }.padding(horizontal = 9.dp, vertical = 5.dp),
        fontSize = dpSp(14f), color = colors.deepPurple, fontWeight = FontWeight.SemiBold)
}

/** 选部件面板有自己的分段按钮，拼写行在面板打开时只做视觉提示。 */
internal fun Modifier.partSpellingStatus(model: KeyboardModel): Modifier {
    if (model.partsPanel) return clearAndSetSemantics {}
    val undone = model.deselectedPart ?: return this
    return semantics {
        liveRegion = LiveRegionMode.Polite
        stateDescription = PartsCopy.deselected(undone)
    }
}

@Composable
internal fun PartSpelling(model: KeyboardModel, frame: PartsSession, modifier: Modifier) {
    val colors = LocalKeyboardColors.current
    val first = frame.hits.firstOrNull()
    Row(modifier.fillMaxWidth().padding(horizontal = 6.dp).partSpellingStatus(model), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(PartsCopy.title, Modifier.background(colors.returnSoft, RoundedCornerShape(9.dp))
            .clickable { model.showPartsPanel(frame, 0) }.padding(horizontal = 8.dp, vertical = 3.dp),
            color = colors.deepPurple, fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold)
        if (frame.query.raw.isEmpty()) {
            Text(PartsCopy.hint, Modifier.weight(1f).horizontalScroll(rememberScrollState()), color = colors.secondary,
                fontSize = dpSp(14f), maxLines = 1)
        } else {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                frame.query.displayKeys.forEachIndexed { i, code ->
                    Text(code, Modifier.semantics {
                        contentDescription = PartsCopy.chooseN(i + 1) + " · " + code
                        selected = frame.query.editing == i
                    }.clickable(enabled = first != null) { model.showPartsPanel(frame, i) }
                        .padding(horizontal = 4.dp), color = colors.text, fontSize = dpSp(16f))
                }
            }
            first?.let {
                Text(it.sounds.joinToString(" · "), Modifier.widthIn(max = 116.dp).horizontalScroll(rememberScrollState()),
                    color = colors.secondary, fontSize = dpSp(13f), maxLines = 1)
            }
        }
    }
}

@Composable
private fun PartCell(model: KeyboardModel, frame: PartsSession, hit: CharacterPartsTable.Hit,
                     modifier: Modifier = Modifier, first: Boolean = false, announce: Boolean = true) {
    val colors = LocalKeyboardColors.current
    val reading = hit.reading()
    val forms = hit.forms.joinToString(" + ")
    val label = hit.spoken()
    key(frame.revision) {
        Row(modifier.heightIn(min = 40.dp).background(if (first) colors.key else colors.board, RoundedCornerShape(9.dp))
            .clearAndSetSemantics {
                if (announce) {
                    contentDescription = label
                    onClick { model.commitPart(frame, hit) }
                }
            }.clickable { model.commitPart(frame, hit) }.padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(hit.word, color = colors.text, fontSize = dpSp(23f))
            Column {
                if (reading.isNotEmpty()) Text(reading, color = colors.deepPurple, fontSize = dpSp(12f), maxLines = 1)
                Text(forms, color = colors.secondary, fontSize = dpSp(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

internal fun LazyListScope.inlineParts(model: KeyboardModel, frame: PartsSession, expanded: Boolean) {
    if (!frame.inline || frame.hits.isEmpty()) return
    item(key = "parts-" + frame.revision) {
        Text(PartsCopy.mark, Modifier.padding(6.dp), fontSize = dpSp(14f), color = LocalKeyboardColors.current.deepPurple)
    }
    items(frame.hits, key = { "part-" + frame.revision + it.word }) { hit ->
        PartCell(model, frame, hit, announce = expanded || !model.candidatesExpanded)
    }
}

@Composable
internal fun PartsBar(model: KeyboardModel, frame: PartsSession, modifier: Modifier = Modifier) {
    val colors = LocalKeyboardColors.current
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (frame.hits.isEmpty()) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val noResults = frame.query.raw.isNotEmpty()
                val full = if (noResults) PartsCopy.noResult else if (frame.query.nine) PartsCopy.example else PartsCopy.hint
                Text(if (noResults && maxWidth < 300.dp) PartsCopy.empty else full,
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)
                        .clearAndSetSemantics { contentDescription = full },
                    color = colors.secondary, fontSize = dpSp(14f), maxLines = 1)
            }
        } else {
            LazyRow(Modifier.weight(1f)) {
                items(frame.hits, key = { frame.revision.toString() + it.word }) { hit ->
                    PartCell(model, frame, hit, first = hit == frame.hits.first(), announce = !model.candidatesExpanded)
                }
            }
            Text(if (model.candidatesExpanded) "⌃" else "⌄", Modifier.width(48.dp).fillMaxHeight()
                .clickable { if (model.partsCurrent(frame)) model.toggleCandidates() }.wrapContentSize(),
                color = colors.deepPurple, fontSize = dpSp(22f))
        }
    }
}

@Composable
internal fun PartsGrid(model: KeyboardModel, frame: PartsSession, modifier: Modifier = Modifier) {
    if (frame.hits.isEmpty()) {
        PartsBar(model, frame, modifier)
        return
    }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 5.dp)) {
        items(frame.hits, key = { frame.revision.toString() + it.word }) { hit ->
            PartCell(model, frame, hit, Modifier.fillMaxWidth().padding(vertical = 2.dp), first = hit == frame.hits.first())
        }
    }
}

@Composable
internal fun PartsPanel(model: KeyboardModel, frame: PartsSession) {
    val colors = LocalKeyboardColors.current
    val q = frame.query
    val index = q.editing ?: 0
    val selected = q.choice(index)?.sound
    @Composable fun partButton(label: String, active: Boolean = false, option: String? = null, tap: () -> Unit) {
        Text(label, Modifier.background(if (active) colors.returnSoft else colors.key, RoundedCornerShape(8.dp))
            .semantics { if (option != null) { contentDescription = option; this.selected = active } }
            .clickable { if (model.partsCurrent(frame)) tap() }.padding(horizontal = 10.dp, vertical = 7.dp),
            color = if (active) colors.deepPurple else colors.text, fontSize = dpSp(15f))
    }
    key(frame.revision) {
        Column(Modifier.fillMaxSize().background(colors.board).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(PartsCopy.chooseN(index + 1), Modifier.weight(1f), color = colors.text, fontSize = dpSp(15f))
                partButton(PartsCopy.exit) { model.leaveParts() }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        q.displayKeys.forEachIndexed { i, code ->
                            partButton(code, i == index, PartsCopy.chooseN(i + 1) + " · " + code) { model.showPartsPanel(frame, i) }
                        }
                    }
                }
                items(q.options(index)) { sound ->
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(PartsCopy.sound, color = colors.secondary, fontSize = dpSp(12f))
                        partButton(sound, selected == sound, PartsCopy.sound + " · " + sound) { model.choosePart(frame, sound, null) }
                        q.options(index, sound).forEach { form ->
                            partButton(form, q.choice(index)?.form == form, "$sound · $form") { model.choosePart(frame, sound, form) }
                        }
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                partButton(PartsCopy.clear) { model.updateParts(frame) { clearChoices(); edit(0) } }
                partButton(PartsCopy.back, true) { model.showPartsPanel(frame, null) }
            }
        }
    }
}
