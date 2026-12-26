package cn.enclavekb.enclave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.BuildConfig
import cn.enclavekb.enclave.R

/*
 * 设置里归 07-6 的两块（对照清单第 16、17 条）。页面文件 SettingsScreen.kt 归 07-10，那边各只放一处调用。
 */

/** 语言页下面「会改哪些」（iOS LanguageView）：App 界面和键盘里的字跟着换，拼音按键一直是中文，润色结果不受影响。 */
@Composable
fun LanguageChangesGroup() {
    Group(header = stringResource(R.string.language_changes)) {
        SettingRow(stringResource(R.string.language_changes_ui), value = stringResource(R.string.language_changes_ui_value))
        RowDivider()
        SettingRow(stringResource(R.string.language_changes_pinyin), value = stringResource(R.string.language_changes_pinyin_value))
        RowDivider()
        SettingRow(stringResource(R.string.language_changes_polish), value = stringResource(R.string.language_changes_polish_value))
    }
}

/**
 * 开发版（包名带 .dev，用户手机上装的测试包都是）才显示测试工具；去掉 .dev 的正式包不显示（iOS 只在内测版、公测版显示）。
 */
val showsTestTools: Boolean get() = BuildConfig.APPLICATION_ID.endsWith(".dev")

/** 设置页最下面「测试工具」一组（iOS：浅橙图标、标题后面橙色「测试」小标签、一行说明，脚注「只在开发版显示」）。正式包里没有这一组。 */
@Composable
fun TestToolsGroup(onOpen: () -> Unit) {
    if (!showsTestTools) return
    Group(footer = stringResource(R.string.settings_test_tools_footer)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TintIcon(R.drawable.ic_keyboard, Color(0xFFFF9F0A))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.settings_test_tools), style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.width(6.dp))
                    TestBadge()
                }
                Text(stringResource(R.string.settings_test_tools_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Icon(
                painterResource(R.drawable.ic_chevron_right), contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.padding(start = 4.dp).size(20.dp),
            )
        }
    }
}

/** 「测试」橙色小标签：高 18、圆角 6、字 11 半粗（iOS TestBadge 的颜色）。 */
@Composable
private fun TestBadge() {
    val dark = DashColors.dark()
    Text(
        stringResource(R.string.settings_test_badge),
        Modifier.height(18.dp).clip(RoundedCornerShape(6.dp)).background(if (dark) Color(0xFF3A2612) else Color(0xFFFDEBD8)).padding(horizontal = 6.dp),
        color = if (dark) Color(0xFFF2A65E) else Color(0xFF9A4D00),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp),
    )
}
