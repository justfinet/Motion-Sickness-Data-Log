package com.carsick.recorder.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carsick.recorder.R
import com.carsick.recorder.data.Settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 系统铃声选择器：用户自选提醒铃声，复制到私有目录后写入 DataStore。
    val ringtonePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
                ?.let { picked ->
                    // 趁选择器授予的临时读权限仍有效，立即读取显示名并触发私有目录复制。
                    val title = runCatching {
                        RingtoneManager.getRingtone(context, picked)?.getTitle(context)
                    }.getOrNull() ?: ""
                    viewModel.setRingtone(picked, title)
                }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringRes(R.string.settings_title)) },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 提醒间隔
            SectionCard("提醒间隔") {
                var interval by remember(settings.intervalMinutes) { mutableStateOf(settings.intervalMinutes.toString()) }
                OutlinedTextField(
                    value = interval,
                    onValueChange = { v ->
                        interval = v.filter { it.isDigit() }.take(3)
                        interval.toIntOrNull()?.let { m -> if (m in 1..240) viewModel.update { it.copy(intervalMinutes = m) } }
                    },
                    label = { Text("间隔（分钟，默认 5）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }

            // 声音 / 锁屏 / 响铃时长
            SectionCard("提醒方式") {
                ToggleRow(R.string.settings_sound, settings.sound) {
                    viewModel.update { s -> s.copy(sound = it) }
                }
                Spacer(Modifier.height(4.dp))
                val ringtoneName = remember(settings.ringtoneUri, settings.ringtoneTitle) {
                    settings.ringtoneTitle.ifBlank {
                        // 兼容旧版本保存的 content URI（此时仍可读出标题）。
                        if (settings.ringtoneUri.isBlank()) "系统默认"
                        else ringtoneTitle(context, settings.ringtoneUri)
                    }
                }
                OutlinedButton(
                    onClick = {
                        val pickerIntent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "选择提醒铃声")
                            // 现在保存的是私有文件副本（file://），选择器无法匹配预选，
                            // 只有旧版遗留的 content URI 才传给选择器做预选。
                            val existing = if (settings.ringtoneUri.startsWith("content://")) {
                                Uri.parse(settings.ringtoneUri)
                            } else {
                                RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_NOTIFICATION)
                            }
                            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existing)
                        }
                        ringtonePicker.launch(pickerIntent)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("选择铃声：$ringtoneName")
                }
                Spacer(Modifier.height(4.dp))
                ToggleRow(R.string.settings_lock_screen, settings.lockScreen) {
                    viewModel.update { s -> s.copy(lockScreen = it) }
                }
                Spacer(Modifier.height(4.dp))
                var ringDuration by remember(settings.ringDurationSeconds) {
                    mutableStateOf(settings.ringDurationSeconds.toString())
                }
                OutlinedTextField(
                    value = ringDuration,
                    onValueChange = { v ->
                        ringDuration = v.filter { it.isDigit() }.take(2)
                        ringDuration.toIntOrNull()?.let { n ->
                            if (n in 1..Settings.RING_DURATION_MAX) {
                                viewModel.update { it.copy(ringDurationSeconds = n) }
                            }
                        }
                    },
                    label = { Text("响铃时长（秒，1-${Settings.RING_DURATION_MAX}，默认 6）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }

            // 悬浮窗透明度
            SectionCard("悬浮窗倒计时") {
                Text("透明度：${(settings.overlayAlpha * 100).toInt()}%", fontSize = 13.sp)
                Slider(
                    value = settings.overlayAlpha,
                    onValueChange = { v -> viewModel.update { it.copy(overlayAlpha = v) } },
                    valueRange = 0.1f..1f,
                    steps = 17
                )
            }

            // 权限
            SectionCard("权限与可靠性") {
                Button(onClick = { requestExactAlarmPermission(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringRes(R.string.perm_exact_alarm_title))
                }
                Spacer(Modifier.height(4.dp))
                OutlinedButton(onClick = { requestIgnoreBatteryOptimizations(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("允许忽略电池优化")
                }
                Spacer(Modifier.height(4.dp))
                OutlinedButton(onClick = { requestOverlayPermission(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("允许显示悬浮窗")
                }
            }

            // 测试提醒
            SectionCard("测试") {
                Button(
                    onClick = { viewModel.sendTestReminder() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringRes(R.string.settings_test_reminder))
                }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(labelRes: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringRes(labelRes))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** 读取铃声显示名：用户自选优先，否则系统默认通知音标题。 */
private fun ringtoneTitle(context: Context, uriString: String): String {
    val uri = if (uriString.isNotBlank()) {
        Uri.parse(uriString)
    } else {
        RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_NOTIFICATION)
    }
    val ringtone = uri?.let { RingtoneManager.getRingtone(context, it) }
    return ringtone?.getTitle(context) ?: "系统默认"
}
