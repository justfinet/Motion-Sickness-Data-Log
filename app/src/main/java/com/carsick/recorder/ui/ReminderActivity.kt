package com.carsick.recorder.ui

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.addCallback
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carsick.recorder.appContainer
import kotlinx.coroutines.delay

/**
 * 全屏提醒页：响铃时覆盖显示（不挑亮/灭屏、锁屏状态），提供"停止铃声"按钮。
 *
 * - 由 [com.carsick.recorder.notification.NotificationHelper] 在铃声开始后启动，
 *   依赖悬浮窗权限豁免后台启动限制；
 * - 铃声停止（到时长自动停 / 新周期重启）后页面自动关闭；
 * - 任何退出路径（停止按钮 / 返回键 / 手势导航返回）都同步停止铃声；
 * - showWhenLocked/turnScreenOn：锁屏时页面仍直接显示在锁屏之上。
 */
class ReminderActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        // 提醒页停留期间保持屏幕常亮，确保用户能看到并可操作。
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 返回键 / 手势返回退出页面时同步停止铃声：页面不再展示，铃声没有继续响的理由。
        onBackPressedDispatcher.addCallback(this) {
            appContainer.repository.stopRingingNow()
            finish()
        }
        val index = intent.getIntExtra(EXTRA_INDEX, -1)
        val timeStr = intent.getStringExtra(EXTRA_TIME).orEmpty()
        setContent {
            // 铃声停止后自动关闭页面（新周期重启铃声会重新拉起本页）。
            LaunchedEffect(Unit) {
                delay(2_000) // 启动宽限：页面可能先于铃声就绪
                while (true) {
                    if (!appContainer.notifier.isRinging()) {
                        finish()
                        break
                    }
                    delay(500)
                }
            }
            ReminderContent(
                index = index,
                timeStr = timeStr,
                onStop = {
                    appContainer.repository.stopRingingNow()
                    finish()
                }
            )
        }
    }

    companion object {
        const val EXTRA_INDEX = "index"
        const val EXTRA_TIME = "time"
    }
}

@Composable
private fun ReminderContent(index: Int, timeStr: String, onStop: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF2101013))
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            "已过 $timeStr",
            color = Color.White,
            fontSize = 40.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "晕车询问提醒 · 第 ${index + 1} 次",
            color = Color(0xFFB3B3B3),
            fontSize = 16.sp
        )
        Spacer(Modifier.height(48.dp))
        Button(
            onClick = onStop,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFFFFC107), // 琥珀色高可见
                contentColor = Color(0xFF1B1B1F)
            ),
            shape = RoundedCornerShape(28.dp)
        ) {
            Text("停止铃声", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}
