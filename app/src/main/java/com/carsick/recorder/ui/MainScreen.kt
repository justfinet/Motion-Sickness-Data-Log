package com.carsick.recorder.ui

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carsick.recorder.R
import com.carsick.recorder.data.RecordStatus

/**
 * 主界面：突出显示"已经过"时间，并展示基准/当前/下一次/距离下一次，以及状态与操作按钮。
 *
 * 界面刻意保持简单，适合在记录工作中快速查看。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onOpenSettings: () -> Unit
) {
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    // 权限处理：通知（13+）、精确闹钟（12+）、电池优化（可选）。
    PermissionGuard(snackbarHostState = snackbarHostState)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("晕车询问记录") },
                actions = {
                    TextButton(onClick = onOpenSettings) { Text("设置", color = Color.White) }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = Color.White,
                    actionIconContentColor = Color.White
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 顶部状态
            StatusHeader(ui)

            Spacer(Modifier.height(12.dp))

            // 醒目的"已经过"
            ElapsedCard(ui)

            Spacer(Modifier.height(12.dp))

            // 基准/当前/下一次/距离下一次
            InfoGrid(ui)

            Spacer(Modifier.height(12.dp))

            // 操作按钮
            ActionButtons(ui, viewModel)

            Spacer(Modifier.height(12.dp))

            // 最近询问历史已移除（用户不需要）。
        }
    }
}

@Composable
private fun StatusHeader(ui: MainUiState) {
    val resId = when (ui.state.status) {
        RecordStatus.NOT_STARTED -> R.string.status_not_started
        RecordStatus.RECORDING -> R.string.status_recording
        RecordStatus.PAUSED -> R.string.status_paused
        RecordStatus.ENDED -> R.string.status_ended
    }
    Text(text = stringRes(resId), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun ElapsedCard(ui: MainUiState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B1B1F)),
        elevation = CardDefaults.cardElevation(4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("已经过", color = Color(0xFFB0B0B0), fontSize = 14.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                text = ui.elapsedText,
                color = Color.White,
                fontSize = 48.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun InfoGrid(ui: MainUiState) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoRow(R.string.label_base_time, ui.baseTimeText)
        InfoRow(R.string.label_current_time, ui.currentTimeText)
        InfoRow(R.string.label_next_inquiry, ui.nextInquiryText)
        InfoRow(R.string.label_distance_next, ui.distanceToNextText)
    }
}

@Composable
private fun InfoRow(labelRes: Int, value: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringRes(labelRes), fontSize = 15.sp)
            Text(value, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun ActionButtons(ui: MainUiState, viewModel: MainViewModel) {
    var showStartDialog by remember { mutableStateOf(false) }
    var showResumeDialog by remember { mutableStateOf(false) }
    var showEndDialog by remember { mutableStateOf(false) }

    when (ui.state.status) {
        RecordStatus.NOT_STARTED, RecordStatus.ENDED -> {
            Button(
                onClick = { showStartDialog = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text(stringRes(R.string.btn_start), color = Color.White, fontSize = 16.sp)
            }
        }
        RecordStatus.RECORDING -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = { viewModel.pause() },
                    modifier = Modifier.weight(1f)
                ) { Text(stringRes(R.string.btn_pause)) }
                Button(
                    onClick = { showEndDialog = true },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB00020))
                ) { Text(stringRes(R.string.btn_end), color = Color.White) }
            }
        }
        RecordStatus.PAUSED -> {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { showResumeDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("恢复记录") }
                OutlinedButton(
                    onClick = { showEndDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringRes(R.string.btn_end)) }
            }
        }
    }

    if (showStartDialog) {
        // 手动设定基准时间对话框：默认用设置中的值；可一键改用当前时刻。
        StartRecordingDialog(
            defaultHour = ui.settings.baseHour,
            defaultMinute = ui.settings.baseMinute,
            onDismiss = { showStartDialog = false },
            onUseNow = {
                showStartDialog = false
                viewModel.startRecording(useNow = true, hour = 0, minute = 0)
            },
            onStart = { h, m ->
                showStartDialog = false
                viewModel.startRecording(useNow = false, hour = h, minute = m)
            }
        )
    }

    if (showResumeDialog) {
        AlertDialog(
            onDismissRequest = { showResumeDialog = false },
            title = { Text("恢复记录") },
            text = { Text("请选择恢复方式：\n\n• 继续原时间轴：基准时间不变，提醒仍按原节点。\n• 重新开始：以当前时刻为新基准，旧未确认记录标记为错过。") },
            confirmButton = {
                TextButton(onClick = {
                    showResumeDialog = false
                    viewModel.resume(continueTimeline = true)
                }) { Text(stringRes(R.string.btn_resume_continue)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showResumeDialog = false
                        viewModel.resume(continueTimeline = false)
                    }) { Text(stringRes(R.string.btn_resume_restart)) }
                    TextButton(onClick = { showResumeDialog = false }) {
                        Text(stringRes(R.string.btn_cancel))
                    }
                }
            }
        )
    }

    if (showEndDialog) {
        AlertDialog(
            onDismissRequest = { showEndDialog = false },
            title = { Text("结束记录") },
            text = { Text("结束后将停止所有后续提醒。未确认的询问将标记为已错过。") },
            confirmButton = {
                TextButton(onClick = {
                    showEndDialog = false
                    viewModel.end()
                }) { Text(stringRes(R.string.btn_end)) }
            },
            dismissButton = {
                TextButton(onClick = { showEndDialog = false }) {
                    Text(stringRes(R.string.btn_cancel))
                }
            }
        )
    }
}

/**
 * 开始记录对话框：手动设定基准时间。
 * - 默认填入设置中的基准时间（若为 0:0 则用当前时:分）。
 * - 提供"用当前时刻"按钮：以当前时刻为基准，第 1 次询问立即触发。
 * - "开始"按钮：以输入的时:分作为今天的基准时间，允许早于当前时刻
 *   （用于补录已过去的节点：更早的到期节点会标记为已错过，最新到期节点待确认）。
 */
@Composable
private fun StartRecordingDialog(
    defaultHour: Int,
    defaultMinute: Int,
    onDismiss: () -> Unit,
    onUseNow: () -> Unit,
    onStart: (hour: Int, minute: Int) -> Unit
) {
    val now = java.util.Calendar.getInstance()
    val initHour = if (defaultHour == 0 && defaultMinute == 0)
        now.get(java.util.Calendar.HOUR_OF_DAY) else defaultHour
    val initMinute = if (defaultHour == 0 && defaultMinute == 0)
        now.get(java.util.Calendar.MINUTE) else defaultMinute

    var hourText by remember { mutableStateOf(initHour.toString()) }
    var minuteText by remember { mutableStateOf(initMinute.toString()) }

    val hour = hourText.filter { it.isDigit() }.take(2).toIntOrNull() ?: initHour
    val minute = minuteText.filter { it.isDigit() }.take(2).toIntOrNull() ?: initMinute
    val valid = hour in 0..23 && minute in 0..59

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("开始记录") },
        text = {
            Column {
                Text("设定基准时间：所有提醒按 基准时间 + N×间隔 触发。")
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("时", modifier = Modifier.padding(end = 8.dp))
                    OutlinedTextField(
                        value = hourText,
                        onValueChange = { hourText = it.filter { c -> c.isDigit() }.take(2) },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("分", modifier = Modifier.padding(end = 8.dp))
                    OutlinedTextField(
                        value = minuteText,
                        onValueChange = { minuteText = it.filter { c -> c.isDigit() }.take(2) },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (valid) "基准时间：${"%02d".format(hour)}:${"%02d".format(minute)}（可早于当前时刻，用于补录）"
                    else "请输入有效时间：时 0-23，分 0-59",
                    fontSize = 12.sp,
                    color = if (valid) MaterialTheme.colorScheme.onSurfaceVariant
                    else Color(0xFFB00020)
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (valid) onStart(hour, minute) },
                enabled = valid
            ) { Text("开始") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onUseNow) { Text("用当前时刻") }
                TextButton(onClick = onDismiss) { Text(stringRes(R.string.btn_cancel)) }
            }
        }
    )
}

/**
 * 权限守卫：首次进入时检查并引导授予 通知 / 精确闹钟 / 忽略电池优化 权限。
 */
@Composable
private fun PermissionGuard(snackbarHostState: SnackbarHostState) {
    val context = LocalContext.current

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            // 仅提示，不阻断使用
        }
    }

    // 首次申请通知权限（Android 13+）。
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // 精确闹钟缺失时弹 Snackbar 引导，点击"授予"跳转系统授权页。
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!am.canScheduleExactAlarms()) {
                val result = snackbarHostState.showSnackbar(
                    message = context.getString(R.string.perm_exact_alarm_msg),
                    actionLabel = context.getString(R.string.btn_grant),
                    withDismissAction = true
                )
                if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                    requestExactAlarmPermission(context)
                }
            }
        }
    }

    // 悬浮窗权限缺失时弹 Snackbar 引导（用于环形倒计时悬浮窗）。
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
            val result = snackbarHostState.showSnackbar(
                message = "未授予悬浮窗权限，环形倒计时悬浮窗将无法显示",
                actionLabel = context.getString(R.string.btn_grant),
                withDismissAction = true
            )
            if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                requestOverlayPermission(context)
            }
        }
    }
}

/** 供设置页调用的权限工具：跳转系统精确闹钟授权页。 */
fun requestExactAlarmPermission(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}

/** 跳转系统电池优化白名单申请页（提升 Doze 下可靠性）。 */
fun requestIgnoreBatteryOptimizations(context: Context) {
    runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(context.packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}

/** 跳转系统"显示在其他应用上层"授权页（悬浮窗所需）。 */
fun requestOverlayPermission(context: Context) {
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}

/** 是否已获得悬浮窗权限。 */
fun canDrawOverlays(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
