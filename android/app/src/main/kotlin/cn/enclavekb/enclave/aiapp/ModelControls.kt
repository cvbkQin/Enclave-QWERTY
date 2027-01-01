package cn.enclavekb.enclave.aiapp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ai.AiConfig
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.ModelOptions
import cn.enclavekb.enclave.ai.SearchProvider

@Composable
internal fun ModelResults(
    models: List<String>, current: String, recommended: String, choose: (String) -> Unit, manual: () -> Unit,
) {
    var query by remember(models) { mutableStateOf("") }
    val matches = remember(models, query) { ModelOptions.search(models, recommended, query) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth().testTag("model.search"),
            label = { Text(ModelCopy.search) }, singleLine = true, trailingIcon = {
                if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text(ModelCopy.clear) }
            })
        Text(when (matches.size) {
            0 -> ModelCopy.none
            1 -> ModelCopy.single
            else -> ModelCopy.count(matches.size)
        }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
        key(query) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 248.dp)) {
                items(matches, key = { it }) { id ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = ModelCopy.select) {
                        choose(id)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Text(id, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                        if (id == recommended) Text(L("推荐", "Recommended", "おすすめ"), style = MaterialTheme.typography.labelSmall)
                        if (id == current) Text(" ✓", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        TextButton(onClick = manual) { Text(ModelCopy.manual) }
    }
}

@Composable
internal fun GenerationControls(
    answer: Boolean, config: AiConfig, temperature: String, tokens: String,
    changeTemperature: (String) -> Unit, changeTokens: (String) -> Unit,
    tempFocus: FocusRequester, tokenFocus: FocusRequester,
    focused: (String) -> Unit = {},
) {
    val invalid = ModelOptions.validate(config, temperature, tokens).errors
    val badT = ModelOptions.Invalid.TEMPERATURE in invalid
    val badN = ModelOptions.Invalid.MAX_TOKENS in invalid
    val n = tokens.trim().toIntOrNull()
    var tempActive by remember { mutableStateOf(false) }
    var tokenActive by remember { mutableStateOf(false) }
    var refocus by remember { mutableStateOf(false) }
    LaunchedEffect(refocus) {
        if (refocus) {
            refocus = false
            if (badT) tempFocus.requestFocus() else if (badN) tokenFocus.requestFocus()
        }
    }
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(temperature, changeTemperature,
            modifier = Modifier.fillMaxWidth().testTag("model.temperature").focusRequester(tempFocus)
                .onFocusChanged {
                    if (tempActive && !it.isFocused && badT) refocus = true
                    if (it.isFocused) focused("temp")
                    tempActive = it.isFocused
                },
            enabled = !config.usesFixedTemperature, label = { Text(L("温度", "Temperature", "温度")) },
            singleLine = true, isError = badT,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        if (config.usesFixedTemperature) Text(ModelCopy.fixed, style = MaterialTheme.typography.bodySmall)
        if (badT) Text(ModelCopy.temperatureError, color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { if (n != null) changeTokens((n - 256).toString()) },
                enabled = !badN && n != null && n > 256,
                modifier = Modifier.semantics { contentDescription = ModelCopy.minus }) { Text("−") }
            OutlinedTextField(tokens, changeTokens, modifier = Modifier.weight(1f).testTag("model.tokens")
                .focusRequester(tokenFocus).onFocusChanged {
                    if (tokenActive && !it.isFocused && badN) refocus = true
                    if (it.isFocused) focused("tokens")
                    tokenActive = it.isFocused
                },
                singleLine = true, label = { Text(ModelCopy.maximum) }, isError = badN,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            TextButton(onClick = { if (n != null) changeTokens((n + 256).toString()) },
                enabled = !badN && n != null && n < 8192,
                modifier = Modifier.semantics { contentDescription = ModelCopy.plus }) { Text("+") }
        }
        if (badN) Text(ModelCopy.tokenError, color = MaterialTheme.colorScheme.error)
        else Text(ModelCopy.range, style = MaterialTheme.typography.bodySmall)
        if (answer && (config.usesFixedTemperature || config.searchProvider == SearchProvider.GLM) &&
            !badN && n != null && n < 4096) Text(ModelCopy.minimumAnswer, style = MaterialTheme.typography.bodySmall)
    }
}
