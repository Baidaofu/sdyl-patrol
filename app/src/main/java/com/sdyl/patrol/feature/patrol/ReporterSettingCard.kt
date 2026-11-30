package com.sdyl.patrol.feature.patrol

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sdyl.patrol.Graph
import com.sdyl.patrol.core.network.dto.PersonItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「上报人员」设置卡片。
 *
 * 简化巡检页和「我的」页用的是同一套 [com.sdyl.patrol.core.data.SessionStore] 设置：
 *  - 默认跟随登录账号；
 *  - 关闭后可以按工号/姓名指定另一个人（代做场景）；
 *  - 工号 → 服务端内部 ID 由 [com.sdyl.patrol.core.data.PersonDirectory] 换算。
 *
 * 抽成独立 Composable，避免简化巡检和「我的」各写一份查询/重名选择逻辑。
 */
@Composable
fun ReporterSettingCard(modifier: Modifier = Modifier) {
    val session = Graph.session
    val scope = rememberCoroutineScope()

    var follow by remember(session.accountKey) { mutableStateOf(session.reporterFollowAccount) }
    var code by remember(session.accountKey) { mutableStateOf(session.reporterStaffCode) }
    var msg by remember(session.accountKey) { mutableStateOf("") }
    var looking by remember(session.accountKey) { mutableStateOf(false) }
    var candidates by remember(session.accountKey) { mutableStateOf<List<PersonItem>?>(null) }

    fun apply(person: PersonItem) {
        val personCode = person.code.orEmpty()
        val personName = person.name.orEmpty()
        session.reporterStaffCode = personCode
        session.reporterName = personName
        session.reporterStaffId = person.id.toString()
        code = personCode
        msg = "已识别：$personName（工号 ${personCode.ifBlank { "无" }}）"
    }

    fun lookUp(input: String) {
        val key = input.trim()
        if (key.isEmpty() || looking) return
        looking = true
        msg = ""
        scope.launch {
            val selfCode = session.staffCode.ifBlank { session.userName }
            val selfName = session.staffName.ifBlank { session.userName }
            if (key == selfCode || key == selfName) {
                session.reporterStaffCode = selfCode
                session.reporterName = selfName
                session.reporterStaffId = session.staffId.toString()
                code = selfCode
                msg = "已识别：$selfName（工号 $selfCode）"
                looking = false
                return@launch
            }

            var hits = withContext(Dispatchers.IO) {
                runCatching { Graph.personDirectory.candidates(key) }.getOrDefault(emptyList())
            }
            if (hits.isEmpty()) {
                val refreshed = withContext(Dispatchers.IO) { Graph.personDirectory.refresh() }
                if (refreshed.isFailure) {
                    msg = "人员名录获取失败：${refreshed.exceptionOrNull()?.message ?: "未知错误"}"
                    looking = false
                    return@launch
                }
                hits = withContext(Dispatchers.IO) {
                    runCatching { Graph.personDirectory.candidates(key) }.getOrDefault(emptyList())
                }
            }
            when {
                hits.isEmpty() ->
                    msg = "名录里没有「$key」，请确认工号或姓名。"
                hits.size == 1 -> apply(hits.first())
                else -> {
                    candidates = hits
                    msg = ""
                }
            }
            looking = false
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("上报人员", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "上传任务时的执行人、完成人和签到人默认取这里的人；关闭「自动跟随登录账号」后可指定另一个人。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("自动跟随登录账号", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "关闭后可按工号/姓名指定上报人",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = follow,
                    onCheckedChange = {
                        follow = it
                        session.reporterFollowAccount = it
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "当前上报：${if (follow) session.staffName.ifBlank { session.userName } else session.reporterName.ifBlank { session.staffName.ifBlank { session.userName } }}" +
                    "（工号 ${if (follow) session.staffCode.ifBlank { session.userName } else session.reporterStaffCode.ifBlank { session.staffCode.ifBlank { session.userName } }}）",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )

            if (!follow) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it
                        msg = ""
                    },
                    label = { Text("工号或姓名") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { lookUp(code) },
                    enabled = !looking && code.isNotBlank(),
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    if (looking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (looking) "正在查询…" else "查询并保存")
                }
            }

            if (msg.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }

    candidates?.let { list ->
        AlertDialog(
            onDismissRequest = { candidates = null },
            title = { Text("查询到 ${list.size} 个") },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    list.forEachIndexed { index, person ->
                        if (index > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    apply(person)
                                    candidates = null
                                }
                                .padding(vertical = 10.dp),
                        ) {
                            Text(
                                person.name.orEmpty().ifBlank { "（无名）" },
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            if (!person.code.isNullOrBlank()) {
                                Text(
                                    "工号 ${person.code}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            person.phone?.takeIf { it.isNotBlank() }?.let {
                                Text(
                                    "手机 $it",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            person.deptPosition?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!person.onWork) {
                                Text(
                                    "非在职",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { candidates = null }) { Text("取消") }
            },
        )
    }
}
