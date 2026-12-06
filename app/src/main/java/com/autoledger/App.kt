package com.autoledger

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    // Application 级协程 scope，随 App 生命周期存在
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Notifier.init(this)
        Api.loadCachedParser()
        // v2.1：启动时从 GitHub raw 拉取最新识别规则，IO 线程拉取，结果在主线程更新 StateFlow
        appScope.launch(Dispatchers.IO) {
            Api.refreshParserFromGithub()
        }
    }
}
