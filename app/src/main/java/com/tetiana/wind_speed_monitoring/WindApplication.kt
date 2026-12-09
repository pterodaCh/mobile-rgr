package com.tetiana.wind_speed_monitoring


import android.app.Application
import com.tetiana.wind_speed_monitoring.auth.AuthService
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.di.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// Клас застосунку, у якому створюються всі залежності
// AppContainer живе стільки ж, скільки процес, тому база і репозиторії існують в одному екземплярі
// і спільні для всіх ViewModel
// Тут же відновлюється сесія з токена, збереженого в SharedPreferences
class WindApplication : Application() {
    lateinit var container: AppContainer
        private set

    // Корутини рівня застосунку, вони не скасовуються при зміні екранів
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        SessionManager.init(container.tokenStorage)
        AuthService.init(container.authRepository)
        // Канали сповіщень треба створити до першого сповіщення
        container.notifier.createChannels()
        // Відновлюємо фонову перевірку сенсорів, якщо користувач її вмикав
        if (container.sensorSettings.current.backgroundCheck) {
            container.notificationScheduler.setBackgroundCheck(true)
        }

        // Демо-дані потрібні і списку турбін, і прогнозу, тому заповнюємо їх одразу при старті
        applicationScope.launch { container.windRepository.seedIfEmpty() }
    }
}
