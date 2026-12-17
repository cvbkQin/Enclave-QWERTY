package cn.enclavekb.enclave.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 常用词、常用语的左滑删除（07-11，02 12-09 定稿，design/android-对齐/左滑删除/）：Material 3 的 SwipeToDismissBox，
 * 只能从右往左滑，后面红底、右边白色垃圾桶和「删除」；松手时滑过 40% 或快速甩过去就删，不到就弹回。
 * 删的时候这一行收起（约 200ms）再从数据里删；TalkBack 有一个自定义操作「删除」。
 * 行的内容要自己画不透明的底（卡片色），不然看得见后面的红底。
 */
@Composable
fun SwipeToDelete(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val delete by rememberUpdatedState(onDelete)
    var visible by remember { mutableStateOf(true) }
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { it * 0.4f })
    LaunchedEffect(state.currentValue) {
        if (state.currentValue == SwipeToDismissBoxValue.EndToStart) visible = false
    }
    LaunchedEffect(visible) {
        if (!visible) {
            delay(COLLAPSE_MS.toLong())
            delete()
        }
    }
    val label = stringResource(R.string.action_delete)
    AnimatedVisibility(visible, exit = shrinkVertically(tween(COLLAPSE_MS)) + fadeOut(tween(COLLAPSE_MS))) {
        SwipeToDismissBox(
            state,
            // 只在往左拖时画红底：平时也画的话，卡片圆角裁切的半透明边缘会透出一圈淡红（02 复查 r6）。
            backgroundContent = { if (state.dismissDirection == SwipeToDismissBoxValue.EndToStart) DeleteBackground(label) },
            modifier = Modifier.semantics {
                customActions = listOf(CustomAccessibilityAction(label) { visible = false; true })
            },
            enableDismissFromStartToEnd = false,
        ) {
            Box(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) { content() }
        }
    }
}

private const val COLLAPSE_MS = 200

@Composable
private fun DeleteBackground(label: String) {
    val red = if (DashColors.dark()) Color(0xFFFF453A) else EnclaveColors.red
    Row(
        Modifier.fillMaxSize().background(red).padding(end = 20.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_delete), null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(label, Modifier.padding(start = 4.dp), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 删掉后底部的「已删除「…」」和「撤销」（约 4 秒）；新的提示顶掉旧的，旧的那条就不能再撤销。 */
fun CoroutineScope.offerUndo(snackbar: SnackbarHostState, message: String, undoLabel: String, undo: () -> Unit) {
    snackbar.currentSnackbarData?.dismiss()
    launch {
        if (snackbar.showSnackbar(message, undoLabel, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
    }
}

/** 提示里的词、标题或内容：换行写成空格，太长时末尾省略。 */
fun deletedName(text: String, limit: Int = 16): String {
    val flat = text.replace(Regex("\\s+"), " ").trim()
    return if (flat.codePointCount(0, flat.length) <= limit) flat else flat.substring(0, flat.offsetByCodePoints(0, limit)) + "…"
}
