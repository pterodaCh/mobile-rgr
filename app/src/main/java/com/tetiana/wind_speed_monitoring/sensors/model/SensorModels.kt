package com.tetiana.wind_speed_monitoring.sensors.model

import kotlin.math.abs

//
//  Моделі сенсорів. Чистий Kotlin без Android, тому їх легко перевірити unit тестом.
//
//  Для варіанту "Вітрова електростанція" ми використовуємо два джерела.
//  1. Справжні сенсори телефону. Телефон лежить на гондолі турбіни
//     і вимірює вібрацію, обертання, напрям, тиск, світло і температуру.
//  2. Імітовані сенсори ВЕС. Телефон не має датчиків струму і напруги,
//     тому їх значення рахує модель турбіни з вітру
//

// Звідки беруться дані
enum class SensorSource(val label: String) {
    PHONE("Телефон"),
    SIMULATED("Імітація ВЕС")
}

// Група сенсорів для фільтра
enum class SensorCategory(val label: String) {
    MOTION("Рух"),
    ENVIRONMENT("Довкілля"),
    ELECTRICAL("Електрика")
}

//
//  Опис кожного сенсора.
//  validRange це межі фізично можливих значень. Значення поза ними вважаємо збоєм.
//  defaultThreshold це поріг для сповіщення. null означає, що поріг не має сенсу.
//  alarmAbove = true означає тривогу при перевищенні, false означає тривогу при падінні нижче
//
enum class SensorKind(
    val label: String,
    val shortLabel: String,
    val unit: String,
    val source: SensorSource,
    val category: SensorCategory,
    val validRange: ClosedFloatingPointRange<Double>,
    val defaultThreshold: Double?,
    val alarmAbove: Boolean = true,
    val description: String
) {
    VIBRATION(
        "Вібрація гондоли", "Вібрація", "м/с²", SensorSource.PHONE, SensorCategory.MOTION,
        0.0..200.0, 6.0,
        description = "Акселерометр. Прискорення без сили тяжіння"
    ),
    ROTATION(
        "Обертання гондоли", "Обертання", "рад/с", SensorSource.PHONE, SensorCategory.MOTION,
        0.0..50.0, 3.0,
        description = "Гіроскоп. Кутова швидкість"
    ),
    HEADING(
        "Напрям гондоли", "Напрям", "°", SensorSource.PHONE, SensorCategory.ENVIRONMENT,
        0.0..360.0, null,
        description = "Магнітометр і акселерометр. Азимут від півночі"
    ),
    PRESSURE(
        "Атмосферний тиск", "Тиск", "гПа", SensorSource.PHONE, SensorCategory.ENVIRONMENT,
        300.0..1100.0, 990.0, alarmAbove = false,
        description = "Барометр. Падіння тиску віщує шторм"
    ),
    LIGHT(
        "Освітленість", "Світло", "лк", SensorSource.PHONE, SensorCategory.ENVIRONMENT,
        0.0..200_000.0, 60_000.0,
        description = "Датчик світла"
    ),
    AMBIENT_TEMP(
        "Температура повітря", "Повітря", "°C", SensorSource.PHONE, SensorCategory.ENVIRONMENT,
        -60.0..85.0, 35.0,
        description = "Датчик температури. Є не в кожному телефоні"
    ),
    WIND_SPEED(
        "Швидкість вітру", "Вітер", "м/с", SensorSource.SIMULATED, SensorCategory.ENVIRONMENT,
        0.0..60.0, 25.0,
        description = "Анемометр. Понад 25 м/с турбіна гальмує"
    ),
    GEN_VOLTAGE(
        "Напруга генератора", "Напруга", "В", SensorSource.SIMULATED, SensorCategory.ELECTRICAL,
        0.0..1000.0, 730.0,
        description = "Номінал 690 В"
    ),
    GEN_CURRENT(
        "Струм генератора", "Струм", "А", SensorSource.SIMULATED, SensorCategory.ELECTRICAL,
        0.0..5000.0, 2600.0,
        description = "Залежить від потужності"
    ),
    GEN_TEMP(
        "Температура генератора", "Генератор", "°C", SensorSource.SIMULATED, SensorCategory.ELECTRICAL,
        -40.0..160.0, 85.0,
        description = "Гріється під навантаженням"
    );

    val hasThreshold: Boolean get() = defaultThreshold != null
}

//
//  Одне показання сенсора.
//  axes містить сирі осі x, y, z для векторних сенсорів (акселерометр, гіроскоп).
//  isValid = false означає, що значення не пройшло перевірку
//
data class SensorSample(
    val kind: SensorKind,
    val value: Double,
    val timestamp: Long,
    val axes: List<Float> = emptyList(),
    val isValid: Boolean = true
)

// Стан сенсора відносно порогу
enum class SensorStatus(val label: String) {
    NORMAL("У нормі"),
    ALARM("Перевищення"),
    INVALID("Некоректні дані"),
    UNAVAILABLE("Недоступний"),
    WAITING("Очікування даних")
}

//
//  Базова перевірка показань.
//  Відкидаємо NaN, нескінченність і значення поза фізичними межами
//
object SensorValidator {
    fun isValid(kind: SensorKind, value: Double): Boolean =
        !value.isNaN() && !value.isInfinite() && value in kind.validRange
}

//
//  Перевірка порогу з гістерезисом.
//  Тривога вмикається, коли значення перетнуло поріг.
//  Тривога вимикається лише тоді, коли значення повернулось на 3% нижче порогу.
//  Так ми уникаємо десятків сповіщень, коли значення "тремтить" біля порогу
//
object ThresholdEvaluator {
    const val HYSTERESIS = 0.03

    fun isBreached(kind: SensorKind, value: Double, threshold: Double, wasInAlarm: Boolean): Boolean {
        val margin = abs(threshold) * HYSTERESIS
        return if (kind.alarmAbove) {
            if (wasInAlarm) value > threshold - margin else value > threshold
        } else {
            if (wasInAlarm) value < threshold + margin else value < threshold
        }
    }

    // Наскільки значення близьке до порогу, від 0 до 1 і більше. Потрібно для сортування
    fun loadRatio(kind: SensorKind, value: Double, threshold: Double?): Double {
        if (threshold == null || threshold == 0.0) return 0.0
        return if (kind.alarmAbove) value / threshold else threshold / value.coerceAtLeast(0.001)
    }
}
