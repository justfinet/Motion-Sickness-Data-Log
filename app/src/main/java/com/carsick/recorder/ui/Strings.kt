package com.carsick.recorder.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/** 便捷的字符串资源读取（支持格式化参数）。 */
@Composable
fun stringRes(id: Int, vararg args: Any): String {
    val ctx = LocalContext.current
    return if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)
}
