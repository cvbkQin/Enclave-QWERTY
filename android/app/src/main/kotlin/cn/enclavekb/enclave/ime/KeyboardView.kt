package cn.enclavekb.enclave.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

/** 占位键盘（P0 骨架）：样式不定稿，UI 由 02 出图后再做。 */
@Composable
fun KeyboardView(
    onText: (String) -> Unit,
    onDelete: () -> Unit,
    onEnter: () -> Unit,
    voiceStatus: String? = null,
    onMicPress: () -> Unit = {},
    onMicRelease: () -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFFD1D3D9))
            .navigationBarsPadding()
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 语音状态（正在听、识别中、提示）。P0 占位，样式等 02。
        if (voiceStatus != null) {
            Text(voiceStatus, Modifier.fillMaxWidth().padding(vertical = 4.dp), fontSize = 14.sp, color = Color.DarkGray)
        }
        rows.forEachIndexed { i, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { c -> Key(c.toString(), Modifier.weight(1f)) { onText(c.toString()) } }
                if (i == rows.lastIndex) Key("⌫", Modifier.weight(1.5f), onDelete)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Key("，", Modifier.weight(1f)) { onText("，") }
            MicKey(Modifier.weight(1f), onMicPress, onMicRelease)
            Key("空格", Modifier.weight(4f)) { onText(" ") }
            Key("。", Modifier.weight(1f)) { onText("。") }
            Key("换行", Modifier.weight(1.5f), onEnter)
        }
    }
}

@Composable
private fun Key(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(44.dp)
            .background(Color.White, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 18.sp, color = Color.Black)
    }
}

/** 麦克风键：按住录音，松开识别（07-3）。 */
@Composable
private fun MicKey(modifier: Modifier, onPress: () -> Unit, onRelease: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(44.dp)
            .background(if (pressed) Color(0xFFAEB3BE) else Color.White, RoundedCornerShape(6.dp))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    pressed = true
                    onPress()
                    try {
                        tryAwaitRelease()
                    } finally {
                        pressed = false
                        onRelease()
                    }
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text("🎤", fontSize = 18.sp)
    }
}
