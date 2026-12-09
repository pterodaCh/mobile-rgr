package com.tetiana.wind_speed_monitoring.data.telemetry

import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.domain.logic.PowerCalculator
import com.tetiana.wind_speed_monitoring.domain.logic.WindForecastCalculator
import com.tetiana.wind_speed_monitoring.domain.logic.ua
import com.tetiana.wind_speed_monitoring.domain.model.FarmWeather
import com.tetiana.wind_speed_monitoring.domain.model.FleetTelemetry
import com.tetiana.wind_speed_monitoring.domain.model.ModelPoint
import com.tetiana.wind_speed_monitoring.domain.model.ModelSource
import com.tetiana.wind_speed_monitoring.domain.model.SensorEvent
import com.tetiana.wind_speed_monitoring.domain.model.SensorLink
import com.tetiana.wind_speed_monitoring.domain.model.TurbineTelemetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.zip
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// Збій датчика, після якого потік намагається перепідключитися
class SensorFailureException(message: String) : IOException(message)

// Запис у журналі подій телеметрії
data class TelemetryLogEntry(val timestamp: Long, val text: String, val isWarning: Boolean)

// Центр живої телеметрії вітрових турбін
// Кожна турбіна має два холодні потоки, анемометр і флюгер, які об'єднуються через zip у пари показань
// Некоректні значення відсіюються оператором filter, а при збої датчика retryWhen
// сам перепідключає потік з паузою, що зростає з кожною спробою
// Окремий потік прогнозної моделі дає очікуваний вітер для кожної станції
// Потоки всіх турбін і моделі зводяться через combine в один стан парку
// Стан і журнал подій зроблені гарячими через stateIn та MutableSharedFlow,
// тому значення генеруються постійно і їх одночасно бачать екран телеметрії і карта
// Потоки працюють лише поки хтось на них підписаний, плюс 5 секунд на поворот екрана
@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryHub(
    private val scope: CoroutineScope,
    farms: Flow<List<WindFarmEntity>>,
    turbines: Flow<List<TurbineEntity>>,
    private val forecastProvider: suspend (Long) -> FarmWeather?,
    private val random: Random = Random.Default,
    private val tickMs: Long = 1_000L,
    private val modelPeriodMs: Long = 15_000L,
    private val randomFailureChance: Double = 0.008,
    private val glitchChance: Double = 0.03,
    private val maxRetries: Int = 5,
    private val baseBackoffMs: Long = 500L,
    private val maxBackoffMs: Long = 5_000L,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val paused = MutableStateFlow(false)
    private val glitches = MutableStateFlow(0)
    private val reconnects = MutableStateFlow(0)

    // Скільки збоїв ще треба імітувати для кожної турбіни
    private val forcedFailures = ConcurrentHashMap<Long, Int>()

    // Лічильник перезапусків, зміна якого заново відкриває потік турбіни після повної втрати зв'язку
    private val restarts = MutableStateFlow<Map<Long, Int>>(emptyMap())

    // Гарячий журнал подій, нові підписники одразу отримують останні 30 записів
    private val _events = MutableSharedFlow<TelemetryLogEntry>(
        replay = LOG_SIZE,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<TelemetryLogEntry> = _events.asSharedFlow()

    val isPaused: StateFlow<Boolean> = paused.asStateFlow()

    // Прогнозна модель для всіх станцій, спільна для датчиків і для інтерфейсу
    val models: StateFlow<Map<Long, ModelPoint>> = farms
        .distinctUntilChanged()
        .flatMapLatest { list ->
            if (list.isEmpty()) flowOf(emptyMap())
            else combine(list.map { modelFlow(it) }) { points -> points.associateBy { it.farmId } }
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyMap())

    // Стан усього парку, зібраний із потоків кожної турбіни, моделі та лічильників
    val fleet: StateFlow<FleetTelemetry> = turbines
        .distinctUntilChanged()
        .flatMapLatest { list ->
            if (list.isEmpty()) flowOf(emptyList())
            else combine(list.map { turbineState(it) }) { states -> states.toList() }
        }
        .combine(models) { states, modelMap ->
            states.map { it.copy(expectedWind = modelMap[it.farmId]?.expectedWind) } to modelMap
        }
        .combine(combine(paused, glitches, reconnects) { p, g, r -> Triple(p, g, r) }) { (states, modelMap), counters ->
            FleetTelemetry(
                turbines = states,
                models = modelMap,
                isPaused = counters.first,
                filteredGlitches = counters.second,
                reconnects = counters.third,
                updatedAt = clock()
            )
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), FleetTelemetry())

    // Керування з інтерфейсу

    fun setPaused(value: Boolean) {
        paused.value = value
        log(if (value) "Збір телеметрії призупинено" else "Збір телеметрії відновлено", warning = false)
    }

    // Короткий збій, після кількох перепідключень датчик повертається сам
    fun injectShortFault(turbine: TurbineTelemetry) {
        forcedFailures[turbine.turbineId] = SHORT_FAULT_FAILURES
        log("${turbine.name} імітація короткого збою датчика", warning = true)
    }

    // Обрив зв'язку, спроб не вистачить і датчик перейде в стан без зв'язку
    fun injectLinkLoss(turbine: TurbineTelemetry) {
        forcedFailures[turbine.turbineId] = maxRetries + 1
        log("${turbine.name} імітація обриву зв'язку", warning = true)
    }

    // Ручне перепідключення після повної втрати зв'язку
    fun reconnect(turbine: TurbineTelemetry) {
        forcedFailures.remove(turbine.turbineId)
        restarts.update { it + (turbine.turbineId to ((it[turbine.turbineId] ?: 0) + 1)) }
        log("${turbine.name} ручне перепідключення", warning = false)
    }

    // Потік однієї турбіни, який перезапускається при ручному перепідключенні
    private fun turbineState(turbine: TurbineEntity): Flow<TurbineTelemetry> = restarts
        .map { it[turbine.id] ?: 0 }
        .distinctUntilChanged()
        .flatMapLatest { turbineEvents(turbine) }
        .scan(initialState(turbine)) { state, event -> reduce(state, event, turbine) }

    // Пари показань анемометра й флюгера з фільтрацією, автоматичним повтором і обробкою втрати зв'язку
    private fun turbineEvents(turbine: TurbineEntity): Flow<SensorEvent> {
        // retryWhen рахує спроби за весь час, а нам потрібні лише збої поспіль
        val failuresInRow = AtomicInteger(0)
        return anemometer(turbine)
            .zip(windVane(turbine)) { speed, direction -> SensorEvent.Reading(speed, direction, clock()) }
            .filter { reading ->
                val valid = reading.windSpeed in VALID_WIND_RANGE
                if (!valid) {
                    glitches.update { it + 1 }
                    log("${turbine.name} відкинуто неможливе значення ${reading.windSpeed.ua(1)} м/с", warning = true)
                }
                valid
            }
            .onEach { failuresInRow.set(0) }
            .map<SensorEvent.Reading, SensorEvent> { it }
            .retryWhen { cause, _ ->
                val attempt = failuresInRow.incrementAndGet()
                if (cause is SensorFailureException && attempt <= maxRetries) {
                    reconnects.update { it + 1 }
                    val pause = backoffMs(attempt)
                    log("${turbine.name} ${cause.message}, спроба $attempt з $maxRetries через ${(pause / 1000.0).ua(1)} с", warning = true)
                    emit(SensorEvent.Reconnecting(attempt, cause.message.orEmpty()))
                    delay(pause)
                    true
                } else {
                    false
                }
            }
            .catch { cause ->
                log("${turbine.name} зв'язок втрачено, потрібне ручне перепідключення", warning = true)
                emit(SensorEvent.Lost(cause.message.orEmpty()))
            }
    }

    // Холодний потік анемометра, вітер коливається навколо прогнозу моделі з поривами
    private fun anemometer(turbine: TurbineEntity): Flow<Double> = flow {
        val bias = 0.9 + (turbine.id % 5) * 0.05
        var turbulence = 0.0
        while (true) {
            delay(tickMs)
            if (paused.value) continue
            if (consumeForcedFailure(turbine.id) || random.nextDouble() < randomFailureChance) {
                throw SensorFailureException("анемометр не відповідає")
            }
            val expected = models.value[turbine.farmId]?.expectedWind ?: DEFAULT_WIND
            turbulence = turbulence * 0.6 + random.nextDouble(-1.6, 1.6)
            val value = (expected * bias + turbulence).coerceAtLeast(0.0).round1()
            emit(if (random.nextDouble() < glitchChance) GLITCH_VALUE else value)
        }
    }

    // Холодний потік флюгера, напрямок вітру повільно змінюється
    private fun windVane(turbine: TurbineEntity): Flow<Int> = flow {
        var direction = ((turbine.id * 47) % 360).toInt()
        while (true) {
            delay(tickMs)
            if (paused.value) continue
            direction = (direction + random.nextInt(-10, 11) + 360) % 360
            emit(direction)
        }
    }

    // Модель бере вітер з кешованого прогнозу API, а якщо його немає, рахує власну плавну синусоїду
    private fun modelFlow(farm: WindFarmEntity): Flow<ModelPoint> = flow {
        while (true) {
            val now = clock()
            val fromForecast = loadForecast(farm.id)?.let { nearestHubWind(it, now) }
            emit(
                ModelPoint(
                    farmId = farm.id,
                    expectedWind = fromForecast ?: syntheticWind(farm.id, now),
                    source = if (fromForecast != null) ModelSource.FORECAST_CACHE else ModelSource.SYNTHETIC,
                    timestamp = now
                )
            )
            delay(modelPeriodMs)
        }
    }

    private suspend fun loadForecast(farmId: Long): FarmWeather? = try {
        forecastProvider(farmId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    // Згортання подій у стан турбіни
    private fun reduce(state: TurbineTelemetry, event: SensorEvent, turbine: TurbineEntity): TurbineTelemetry =
        when (event) {
            is SensorEvent.Reading -> {
                val history = (state.history + event.windSpeed).takeLast(HISTORY_SIZE)
                val result = PowerCalculator.calculate(
                    event.windSpeed, turbine.bladeRadius, turbine.efficiency, turbine.ratedPowerKw
                )
                state.copy(
                    windSpeed = event.windSpeed,
                    averageWind = history.takeLast(AVERAGE_WINDOW).average().round1(),
                    directionDeg = event.directionDeg,
                    powerKw = result.powerKw,
                    status = result.status,
                    link = SensorLink.ONLINE,
                    retryAttempt = 0,
                    history = history,
                    updatedAt = event.timestamp,
                    hasData = true
                )
            }
            is SensorEvent.Reconnecting -> state.copy(link = SensorLink.RECONNECTING, retryAttempt = event.attempt)
            is SensorEvent.Lost -> state.copy(link = SensorLink.OFFLINE, powerKw = 0.0)
        }

    private fun initialState(turbine: TurbineEntity) = TurbineTelemetry(
        turbineId = turbine.id,
        farmId = turbine.farmId,
        name = turbine.name,
        ratedPowerKw = turbine.ratedPowerKw,
        link = SensorLink.ONLINE
    )

    private fun consumeForcedFailure(turbineId: Long): Boolean {
        var consumed = false
        forcedFailures.computeIfPresent(turbineId) { _, left ->
            consumed = true
            if (left > 1) left - 1 else null
        }
        return consumed
    }

    private fun nearestHubWind(weather: FarmWeather, now: Long): Double? {
        val point = (weather.forecast + weather.current).minByOrNull { abs(it.timestamp - now) } ?: return null
        if (abs(point.timestamp - now) > MAX_FORECAST_AGE_MS) return null
        return WindForecastCalculator.hubWindSpeed(point.windSpeed10m, point.windSpeed100m)
    }

    private fun syntheticWind(farmId: Long, now: Long): Double {
        val phase = 2 * PI * (now % SYNTHETIC_PERIOD_MS) / SYNTHETIC_PERIOD_MS
        return (7.5 + 3.5 * sin(phase + farmId) + (farmId % 3) * 0.8).round1()
    }

    private fun backoffMs(attempt: Int): Long = min(baseBackoffMs shl (attempt - 1), maxBackoffMs)

    private fun log(text: String, warning: Boolean) {
        _events.tryEmit(TelemetryLogEntry(clock(), text, warning))
    }

    private fun Double.round1(): Double = (this * 10).roundToInt() / 10.0

    companion object {
        const val HISTORY_SIZE = 30
        private const val AVERAGE_WINDOW = 5
        private const val LOG_SIZE = 30
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val DEFAULT_WIND = 8.0
        private const val GLITCH_VALUE = 99.9
        private val VALID_WIND_RANGE = 0.0..60.0
        private const val SHORT_FAULT_FAILURES = 3
        private const val MAX_FORECAST_AGE_MS = 3 * 3_600_000L
        private const val SYNTHETIC_PERIOD_MS = 12 * 60_000L
    }
}
