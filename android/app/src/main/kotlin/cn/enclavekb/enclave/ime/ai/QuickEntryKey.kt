package cn.enclavekb.enclave.ime.ai

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ime.keyboard.KeyboardModel
import cn.enclavekb.enclave.ime.keyboard.KeysPanel
import cn.enclavekb.enclave.ime.keyboard.LocalKeyboardColors
import cn.enclavekb.enclave.ime.keyboard.dpSp

/** 工具栏和联想栏共用，按下到抬起期间换输入框或开始过组字时丢弃旧点击。 */
@Composable
internal fun QuickEntryKey(model: KeyboardModel) {
    val colors = LocalKeyboardColors.current
    val ai = aiColors()
    val open = model.panel == KeysPanel.QUICK
    val generation = model.quickGeneration
    val shape = RoundedCornerShape(50)
    val size = dpSp(if (model.landscape) 11.5f else 12f)
    val fill = if (!open) colors.key else if (colors.dark) Color(0xFFECEAFD) else ai.toggleOpenFill
    val ink = if (!open) colors.text else if (colors.dark) Color(0xFF3D3666) else ai.toggleOpenIcon
    val fade = remember { Animatable(if (model.consumeQuickFade() && systemAnimationsOn()) 0f else 1f) }
    LaunchedEffect(fade) { if (fade.value < 1f) fade.animateTo(1f, tween(120)) }
    key(generation, open) {
        val click = { model.toggleQuickEntry(generation, open) }
        Box(
            Modifier.width(58.dp).fillMaxHeight().graphicsLayer { this.alpha = fade.value }
                .clearAndSetSemantics {
                    contentDescription = L("常用语和剪贴板", "Phrases and clipboard", "定型文とクリップボード")
                    selected = open
                    role = Role.Button
                    onClick { click(); true }
                }.dimClick(onClick = click),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(58.dp, chipHeight(model.landscape).dp).background(fill, shape)
                .border(1.5.dp, if (open) ai.toggleOpenStroke else Color.Transparent, shape),
                contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("常用语", fontSize = size, lineHeight = size, color = ink, maxLines = 1)
                    Text("剪贴板", fontSize = size, lineHeight = size, color = ink, maxLines = 1)
                }
            }
        }
    }
}
