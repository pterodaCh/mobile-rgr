package com.tetiana.wind_speed_monitoring.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

// Імітація збоїв для перевірки обробки помилок
// Справжній сервер рідко повертає 503 саме тоді, коли треба показати повтори,
// тому FaultInjectionInterceptor підміняє відповідь за обраним режимом
// Це може бути відсутність мережі, тайм-аут, конкретний HTTP-код, зламаний JSON
// або нестабільний сервер, що спершу кілька разів відповідає 503
// Режим вибирається на екрані діагностики, а у звичайній роботі збоїв немає

enum class FaultMode(val label: String, val httpCode: Int? = null) {
    NONE("Без збоїв"),
    OFFLINE("Немає мережі"),
    TIMEOUT("Тайм-аут"),
    FLAKY("Нестабільний сервер (3×503, потім успіх)"),
    MALFORMED_JSON("Пошкоджений JSON"),
    HTTP_400("HTTP 400", 400),
    HTTP_401("HTTP 401", 401),
    HTTP_403("HTTP 403", 403),
    HTTP_404("HTTP 404", 404),
    HTTP_429("HTTP 429", 429),
    HTTP_500("HTTP 500", 500),
    HTTP_503("HTTP 503", 503)
}

// До яких запитів застосовувати збій
enum class FaultTarget(val label: String) {
    WEATHER("Погодне API"),
    BACKEND("Backend (авторизація)"),
    ALL("Усі запити")
}

class FaultInjector {
    private val _mode = MutableStateFlow(FaultMode.NONE)
    val mode: StateFlow<FaultMode> = _mode.asStateFlow()

    private val _target = MutableStateFlow(FaultTarget.WEATHER)
    val target: StateFlow<FaultTarget> = _target.asStateFlow()

    private val flakyRemaining = AtomicInteger(0)

    fun setMode(mode: FaultMode) {
        _mode.value = mode
        if (mode == FaultMode.FLAKY) flakyRemaining.set(FLAKY_FAILURES)
    }

    fun setTarget(target: FaultTarget) {
        _target.value = target
    }

    // Interceptor питає, чи застосовувати збій до запитів його групи
    fun activeModeFor(group: FaultTarget): FaultMode {
        val current = _mode.value
        if (current == FaultMode.NONE) return FaultMode.NONE
        val t = _target.value
        return if (t == FaultTarget.ALL || t == group) current else FaultMode.NONE
    }

    // Для нестабільного режиму повертає true, якщо цей запит ще треба зламати
    fun consumeFlakyFailure(): Boolean = flakyRemaining.getAndUpdate { if (it > 0) it - 1 else 0 } > 0

    fun reset() = setMode(FaultMode.NONE)

    companion object {
        const val FLAKY_FAILURES = 3
    }
}
