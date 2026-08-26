# 晕车询问记录 App

按固定 5 分钟时间轴自动提醒的晕车询问记录工具。开始记录后即可把手机放在一旁，
到达每个节点手机主动提醒，完成询问后点一下"已完成"即可；打开 App 可随时看到
"距离基准时间已经过去多久"以及"下一次询问还有多久"。

---

## 一、需求与 Android 后台限制分析

本 App 的核心难点是「在后台 / 锁屏 / 进程被杀 / 重启后，仍按基准时间轴准时提醒且不漂移」。
Android 自 6.0 起持续收紧后台能力（Doze、App Standby、后台服务限制、Android 12 前台服务启动限制、
Android 13 通知权限、Android 12/14 精确闹钟权限等），单纯用 `Timer` / `while` 循环 / 前台页面计时
都不可靠。因此本 App 采用如下官方推荐方案：

| 能力 | 方案 | 说明 |
| --- | --- | --- |
| 精确时间轴 | `AlarmManager.setExactAndAllowWhileIdle` | 在 Doze 下仍可触发；所有时间由 `baseTime + N×interval` 推导，绝不漂移。 |
| 后台存活 | 前台服务 `foregroundServiceType=specialUse` | 记录期间提升进程优先级，降低被回收概率。 |
| 进程被杀 | 闹钟由 `BroadcastReceiver` 接收 | AlarmManager 不依赖进程存活，到点会拉起接收器处理。 |
| 重启恢复 | `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` | 重启后读持久化状态重排闹钟、补发错过的提醒。 |
| 状态恢复 | Room + DataStore 持久化 | 一切以 `System.currentTimeMillis()` 重算，不用累加计时。 |
| 通知 | `NotificationManager` 高优先级通道 + 全屏意图 + 操作按钮 | 锁屏可见、声音、振动，"已完成"按钮无需打开 App。 |

**可靠性边界说明**：Android 厂商 ROM 的"省电/启动管理"可能仍会限制后台唤醒。
为达到最高可靠性，请务必在系统设置中：
1. 授予「精确闹钟」权限（设置页内提供跳转）。
2. 允许「忽略电池优化」（设置页内提供跳转）。
3. 在厂商管家类应用中允许本 App 后台运行与自启动。

---

## 二、时间轴与无漂移设计（核心）

所有提醒时间 = `基准时间 baseTime + index × 间隔 intervalMs`（`index` 从 0 起，第 1 次即 baseTime）。

- **不依赖上次提醒时间累加**：即使某次通知延迟到 12:09 才收到，下一次仍固定为 12:13（而非 12:14）。
- **重算逻辑**（`RecordRepository.recomputeAndSync`，幂等，闹钟触发 / 打开 App / 开机均会调用）：
  1. 用 `now - baseTime` 计算 `latestDueIndex = floor(elapsed / interval)`（已到期的最新节点）。
  2. 对 `0..latestDueIndex` 的每个节点，若记录不存在则补建：
     - `latestDue` 节点 → `PENDING`（当前待确认，补发提醒）；
     - 早于 `latestDue` 的未确认节点 → `MISSED`（错过）。
  3. 仅 `latestDue` 可为 `PENDING`，保证「重复提醒不产生重复记录」「待确认唯一」。
  4. 下一次闹钟固定排在 `baseTime + (latestDue+1)×interval`。

详见 [TimeCalculator.kt](app/src/main/java/com/carsick/recorder/core/TimeCalculator.kt)
与 [RecordRepository.kt](app/src/main/java/com/carsick/recorder/data/RecordRepository.kt)。

---

## 三、权限说明与申请

| 权限 | 用途 | 申请方式 |
| --- | --- | --- |
| `POST_NOTIFICATIONS` (13+) | 发送询问提醒通知 | 首次进入主界面自动运行时申请 |
| `SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM` (12+) | 精确闹钟，保证节点准时 | 设置页"权限与可靠性"跳转系统设置授予 |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE` (14+) | 记录期间前台服务 | 安装时声明，无需用户操作 |
| `RECEIVE_BOOT_COMPLETED` | 重启后恢复闹钟 | 安装时声明 |
| `VIBRATE` | 提醒振动 | 安装时声明 |
| `USE_FULL_SCREEN_INTENT` (14+) | 锁屏直接弹出提醒 | 安装时声明（系统可能降级为横幅） |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 提升 Doze 下可靠性（可选） | 设置页跳转系统设置 |
| `WAKE_LOCK` | 闹钟唤醒时保持 CPU | 安装时声明 |

---

## 四、模块结构

```
app/src/main/java/com/carsick/recorder/
├── CarsickApp.kt            # Application + 轻量依赖容器
├── MainActivity.kt          # Compose 宿主 + 导航 + 主题
├── core/
│   └── TimeCalculator.kt    # 纯函数时间计算（无漂移核心）
├── data/
│   ├── InquiryRecordEntity.kt   # Room 实体 + 状态枚举
│   ├── InquiryRecordDao.kt      # DAO
│   ├── AppDatabase.kt           # Room 数据库
│   ├── Settings.kt              # 设置模型 + RepeatMode
│   ├── RecordState.kt           # 记录会话状态
│   ├── AppPrefs.kt              # DataStore（设置 + 状态）
│   └── RecordRepository.kt      # 仓库：状态/记录/闹钟/通知协同（大脑）
├── scheduling/
│   ├── ReminderScheduler.kt    # AlarmManager 精确闹钟
│   └── RecordingService.kt     # 前台服务
├── notification/
│   └── NotificationHelper.kt   # 通知构建（通道/按钮/全屏意图/振动）
├── receiver/
│   ├── AlarmReceiver.kt              # 闹钟触发
│   ├── NotificationActionReceiver.kt # 通知"已完成"
│   └── BootReceiver.kt               # 开机恢复
└── ui/
    ├── MainViewModel.kt     # 主界面状态（每秒 ticker + 实时推导）
    ├── SettingsViewModel.kt
    ├── MainScreen.kt        # 主界面（突出"已经过"）
    ├── SettingsScreen.kt    # 设置
    ├── HistoryScreen.kt     # 历史记录
    └── Strings.kt
```

时间计算、通知管理、记录管理、UI 严格分层，未集中在一个 Activity 中。

---

## 五、使用流程

1. 打开 App → 主界面显示「尚未开始记录」，点击「开始记录」。
   - 基准时间 = 设置中配置的时刻（若已过则用当前时刻），第 1 次询问即在基准时间触发。
2. 到达每个节点：高优先级通知（声音 + 振动 + 锁屏可见），点通知内「已完成」即确认。
   - 未确认时按设置重复提醒（默认每 1 分钟），不影响下一次理论时间。
3. 主界面实时显示：已经过 / 当前时间 / 基准时间 / 下一次询问 / 距离下一次。
4. 可「暂停」（恢复时可选继续原时间轴或重新开始）、「结束」（停止所有提醒，未确认标记为错过）。
5. 「历史」查看本次会话所有询问（次数 / 理论时间 / 确认时间 / 状态）。
6. 「设置」配置间隔、声音、振动、重复提醒、锁屏显示，并可发送「测试提醒」验证。

---

## 六、构建与运行

- 使用 Android Studio（Hedgehog 及以上，AGP 8.5，Gradle 8.9，Kotlin 2.0.20）。
- 直接用 Android Studio 打开根目录，等待 Gradle Sync（会自动下载依赖与 Gradle Wrapper）。
- `minSdk 26 / targetSdk 34 / compileSdk 34`。
- 连接 Android 设备点击 Run。首次运行请按提示授予通知权限，并在设置页授予精确闹钟 / 忽略电池优化。

> 仓库未包含 `gradle-wrapper.jar`（二进制文件）。用 Android Studio 打开后 Sync 会自动补齐；
> 若使用命令行，可先安装 Gradle 8.9 后在项目根目录执行 `gradle wrapper` 生成完整 wrapper。

---

## 七、可靠性自查清单（对应需求第 13 节）

- [x] 后台进入不停止提醒：AlarmManager + 前台服务。
- [x] 通知延迟不导致时间轴漂移：始终基于 baseTime 重算。
- [x] 不使用 while/Timer 作后台方案。
- [x] "已经过"基于真实系统时间计算。
- [x] 后台恢复后时间立即正确：进入即 `recomputeAndSync`。
- [x] 锁屏可正常提醒：高优先级通道 + 全屏意图 + WAKE_LOCK。
- [x] 通知"已完成"立即更新记录：NotificationActionReceiver → confirmDone。
- [x] 重复提醒不产生重复记录：(sessionStart,index) 唯一约束 + 仅 latestDue 为 PENDING。
- [x] 结束记录取消后续所有提醒：cancelAll + 停止服务。
- [x] 重启后恢复状态：BootReceiver 重排闹钟并补发。
