package com.proshottimer

import android.app.Application
import com.proshottimer.audio.AudioEngine
import com.proshottimer.data.db.AppDatabase
import com.proshottimer.data.repo.ProgramRepository
import com.proshottimer.data.repo.SettingsRepository
import com.proshottimer.data.repo.TrainingRepository
import com.proshottimer.service.TrainingSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Manual composition root. The object graph is small enough that Hilt would be
 * more ceremony than benefit.
 */
class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = AppDatabase.build(app)
    val training = TrainingRepository(db)
    val settings = SettingsRepository(db)
    val programs = ProgramRepository(db)
    val audioEngine: AudioEngine = AudioEngine.create()
    val sessionManager = TrainingSessionManager(app, appScope, audioEngine, training, settings)
}

class App : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        val startedAt = System.currentTimeMillis()
        container.appScope.launch { container.training.closeInterruptedSessions(startedAt) }
        container.appScope.launch { container.programs.seedBuiltInsIfNeeded() }
    }
}
