package com.tetiana.wind_speed_monitoring.sensors

import com.tetiana.wind_speed_monitoring.network.error.AppError
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.network.error.ErrorLogger
import com.tetiana.wind_speed_monitoring.network.error.LogLevel
import com.tetiana.wind_speed_monitoring.sensors.alerts.ThresholdMonitor
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import com.tetiana.wind_speed_monitoring.sensors.model.SensorSample
import com.tetiana.wind_speed_monitoring.sensors.model.SensorSource
import com.tetiana.wind_speed_monitoring.sensors.model.SensorValidator
import com.tetiana.wind_speed_monitoring.sensors.model.TurbineSimState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn

//
//  Repository сенсорів. Єдина точка доступу до всіх сенсорів для ViewModel.
//
//  Ланцюжок потоків.
//  1. observe(kind) це холодний Flow одного сенсора (телефон або імітація).
//     retryWhen перезапускає потік після збою, catch перетворює остаточну помилку
//     на показання з isValid = false.
//  2. liveSamples об'єднує всі сенсори через merge і робить один гарячий SharedFlow.
//     onEach передає кожне показання в ThresholdMonitor. Тому пороги перевіряються
//     один раз, скільки б екранів не слухали потік.
//  3. latest і history це StateFlow, зібрані через scan з liveSamples.
//     latest містить останнє значення кожного сенсора, history містить
//     останні HISTORY_SIZE значень для графіків.
//  WhileSubscribed(5000) зупиняє сенсори через 5 с після закриття останнього екрана.
//  Це економить батарею і переживає поворот екрана без перезапуску
//
class SensorRepository(
    private val phone: PhoneSensorDataSource,
    private val simulated: SimulatedSensorDataSource,
    private val settingsStore: SensorSettingsStore,
    private val monitor: ThresholdMonitor,
    appScope: CoroutineScope,
    private val logger: ErrorLogger? = null
) {

    // Список сенсорів, які реально працюють на цьому телефоні, плюс усі імітовані
    val availableKinds: List<SensorKind> by lazy {
        SensorKind.values().filter { it.source == SensorSource.SIMULATED || phone.isAvailable(it) }
    }

    fun isAvailable(kind: SensorKind): Boolean = kind in availableKinds

    // Один спільний потік моделі турбіни для всіх імітованих сенсорів
    private val simulationState: SharedFlow<TurbineSimState> =
        simulated.observeState { settingsStore.current.strongWindSimulation }
            .shareIn(appScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), replay = 1)

    fun observe(kind: SensorKind): Flow<SensorSample> {
        val source: Flow<SensorSample> = if (kind.source == SensorSource.SIMULATED) {
            simulationState.map { state ->
                val value = state.valueOf(kind) ?: Double.NaN
                SensorSample(kind, value, System.currentTimeMillis(), isValid = SensorValidator.isValid(kind, value))
            }
        } else {
            phone.observe(kind)
        }
        return source
            .retryWhen { cause, attempt ->
                logSensorError(kind, cause, LogLevel.WARN, attempt.toInt() + 1)
                if (attempt < MAX_RETRIES) {
                    delay(RETRY_DELAY_MS * (attempt + 1))
                    true
                } else false
            }
            .catch { e ->
                logSensorError(kind, e, LogLevel.ERROR, MAX_RETRIES.toInt() + 1)
                emit(SensorSample(kind, Double.NaN, System.currentTimeMillis(), isValid = false))
            }
    }

    val liveSamples: SharedFlow<SensorSample> =
        availableKinds.map { observe(it) }.merge()
            .onEach { monitor.process(it) }
            .shareIn(appScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS))

    val latest: StateFlow<Map<SensorKind, SensorSample>> =
        liveSamples
            .scan(emptyMap<SensorKind, SensorSample>()) { acc, sample -> acc + (sample.kind to sample) }
            .stateIn(appScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyMap())

    val history: StateFlow<Map<SensorKind, List<Double>>> =
        liveSamples
            .filter { it.isValid }
            .scan(emptyMap<SensorKind, List<Double>>()) { acc, sample ->
                val list = (acc[sample.kind].orEmpty() + sample.value).takeLast(HISTORY_SIZE)
                acc + (sample.kind to list)
            }
            .stateIn(appScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyMap())

    //
    //  Збої сенсорів пишемо в той самий журнал ErrorLogger, що й мережеві помилки.
    //  Тому їх видно на екрані діагностики і у файлі журналу.
    //  Спроби перед повтором мають рівень WARN, остаточний збій має рівень ERROR
    //
    private fun logSensorError(kind: SensorKind, cause: Throwable, level: LogLevel, attempt: Int) {
        logger?.log(
            AppError(
                kind = ErrorKind.INVALID_DATA,
                title = "Збій сенсора",
                message = "${kind.label} не відповідає",
                source = "Сенсор ${kind.shortLabel}",
                technical = cause.message ?: cause::class.java.simpleName
            ),
            operation = "SENSOR ${kind.name}",
            level = level,
            attempt = attempt
        )
    }

    // Після зміни порогу монітор забуває старий стан, щоб перевірити значення заново
    fun onThresholdChanged(kind: SensorKind) = monitor.resetKind(kind)

    // Знімок імітованих сенсорів для фонової задачі WorkManager
    fun backgroundSnapshot(): List<SensorSample> {
        val state = simulated.snapshot(settingsStore.current.strongWindSimulation)
        val now = System.currentTimeMillis()
        return SensorKind.values()
            .filter { it.source == SensorSource.SIMULATED }
            .mapNotNull { kind -> state.valueOf(kind)?.let { SensorSample(kind, it, now) } }
    }

    companion object {
        const val HISTORY_SIZE = 120
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val MAX_RETRIES = 3
        private const val RETRY_DELAY_MS = 1_000L
    }
}
