package com.carsick.recorder

import android.app.Application
import com.carsick.recorder.data.AppDatabase
import com.carsick.recorder.data.AppPrefs
import com.carsick.recorder.data.RecordRepository
import com.carsick.recorder.notification.NotificationHelper
import com.carsick.recorder.scheduling.ReminderScheduler

/**
 * Application 入口：集中创建依赖单例（轻量手动依赖注入）。
 *
 * 通过 [App.container] 让 Activity / Receiver / Service 共享同一套
 * Repository / Prefs / Scheduler / NotificationHelper 实例。
 */
class CarsickApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** 依赖容器：持有跨组件共享的单例。 */
class AppContainer(context: android.content.Context) {
    private val appContext = context.applicationContext

    val prefs: AppPrefs by lazy { AppPrefs(appContext) }
    private val db: com.carsick.recorder.data.AppDatabase by lazy { AppDatabase.get(appContext) }
    val scheduler: ReminderScheduler by lazy { ReminderScheduler(appContext) }
    val notifier: NotificationHelper by lazy { NotificationHelper(appContext) }

    val repository: RecordRepository by lazy {
        RecordRepository(
            context = appContext,
            prefs = prefs,
            dao = db.inquiryDao(),
            scheduler = scheduler,
            notifier = notifier
        )
    }
}

/** 从任意 Context 获取 [AppContainer] 的便捷扩展。 */
val android.content.Context.appContainer: AppContainer
    get() = (applicationContext as CarsickApp).container
