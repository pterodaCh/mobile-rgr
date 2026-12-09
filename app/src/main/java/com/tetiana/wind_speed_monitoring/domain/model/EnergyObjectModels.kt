package com.tetiana.wind_speed_monitoring.domain.model

// Тип енергетичного об'єкта на карті
enum class ObjectType(val label: String) {
    WIND_FARM("ВЕС"),
    TURBINE("Турбіна"),
    SUBSTATION("Підстанція"),
    MET_MAST("Метеощогла")
}

// Статус роботи об'єкта, severity задає порядок при сортуванні за статусом
enum class ObjectStatus(val label: String, val severity: Int) {
    STORM("Шторм", 0),
    NO_LINK("Немає зв'язку", 1),
    MAINTENANCE("Обслуговування", 2),
    CALM("Штиль", 3),
    GENERATING("Генерація", 4),
    OPERATING("Працює", 5)
}

// Енергетичний об'єкт разом з живими параметрами
data class EnergyObject(
    val id: String,
    val type: ObjectType,
    val name: String,
    val description: String,
    val region: String,
    val latitude: Double,
    val longitude: Double,
    val ratedKw: Double,
    val currentKw: Double,
    val windSpeed: Double?,
    val expectedWind: Double?,
    val status: ObjectStatus,
    val parentName: String? = null,
    val farmId: Long? = null,
    val turbineId: Long? = null,
    val updatedAt: Long = 0L,
    val isDemo: Boolean = false,
    val distanceKm: Double? = null
) {
    val loadPercent: Double get() = if (ratedKw <= 0) 0.0 else currentKw / ratedKw * 100
}

// Пороги фільтра за поточною потужністю
enum class PowerThreshold(val label: String, val minKw: Double) {
    ANY("Будь-яка", 0.0),
    FROM_500("від 500 кВт", 500.0),
    FROM_1MW("від 1 МВт", 1_000.0),
    FROM_5MW("від 5 МВт", 5_000.0)
}

// Усі фільтри списку об'єктів, порожня множина означає без обмежень
data class ObjectFilter(
    val query: String = "",
    val types: Set<ObjectType> = emptySet(),
    val statuses: Set<ObjectStatus> = emptySet(),
    val power: PowerThreshold = PowerThreshold.ANY,
    val farmId: Long? = null
) {
    val activeCount: Int
        get() = listOf(types.isNotEmpty(), statuses.isNotEmpty(), power != PowerThreshold.ANY, farmId != null).count { it }
}

// Поле сортування
enum class ObjectSort(val label: String) {
    STATUS("За статусом"),
    CURRENT_POWER("За потужністю"),
    RATED_POWER("За встановленою"),
    WIND("За вітром"),
    DISTANCE("За відстанню"),
    NAME("За назвою")
}

data class ObjectSortSpec(val field: ObjectSort = ObjectSort.STATUS, val descending: Boolean = false)

// Координати користувача
data class GeoPoint(val latitude: Double, val longitude: Double)
