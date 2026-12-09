package com.tetiana.wind_speed_monitoring.domain.logic

import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.domain.model.EnergyObject
import com.tetiana.wind_speed_monitoring.domain.model.FleetTelemetry
import com.tetiana.wind_speed_monitoring.domain.model.GeoPoint
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementStatus
import com.tetiana.wind_speed_monitoring.domain.model.ObjectFilter
import com.tetiana.wind_speed_monitoring.domain.model.ObjectSort
import com.tetiana.wind_speed_monitoring.domain.model.ObjectSortSpec
import com.tetiana.wind_speed_monitoring.domain.model.ObjectStatus
import com.tetiana.wind_speed_monitoring.domain.model.ObjectType
import com.tetiana.wind_speed_monitoring.domain.model.SensorLink
import com.tetiana.wind_speed_monitoring.domain.model.TurbineTelemetry
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// Каталог енергетичних об'єктів для карти
// Станції й турбіни беруться з бази Room, а їхні статус і потужність оновлюються наживо з телеметрії
// До них додано кілька демо-об'єктів, щоб на карті були підстанції, метеощогли та інші станції
// Тут же лежить чиста логіка фільтрації, сортування і розрахунку відстані, яку легко перевірити тестами
object EnergyObjectCatalog {

    // Опис демо-об'єкта, linkedFarm прив'язує його до станції з бази за назвою
    private data class DemoObject(
        val key: String,
        val type: ObjectType,
        val name: String,
        val region: String,
        val latitude: Double,
        val longitude: Double,
        val ratedKw: Double,
        val status: ObjectStatus,
        val staticKw: Double,
        val description: String,
        val linkedFarm: String? = null
    )

    private val demoObjects = listOf(
        DemoObject(
            "sub-botiieve", ObjectType.SUBSTATION, "ПС 330 кВ Приморська", "Запорізька обл", 46.735, 35.37,
            400_000.0, ObjectStatus.OPERATING, 0.0,
            "Видає потужність Ботієвської ВЕС у мережу, навантаження рахується з телеметрії турбін",
            linkedFarm = "Ботієвська ВЕС"
        ),
        DemoObject(
            "mast-botiieve", ObjectType.MET_MAST, "Метеощогла Ботієве", "Запорізька обл", 46.655, 35.215,
            0.0, ObjectStatus.OPERATING, 0.0,
            "Вимірює вітер на висоті маточини для прогнозної моделі станції",
            linkedFarm = "Ботієвська ВЕС"
        ),
        DemoObject(
            "sub-tyligul", ObjectType.SUBSTATION, "ПС 150 кВ Тилігульська", "Миколаївська обл", 46.985, 31.41,
            250_000.0, ObjectStatus.OPERATING, 0.0,
            "Приймає потужність Тилігульської ВЕС",
            linkedFarm = "Тилігульська ВЕС"
        ),
        DemoObject(
            "mast-tyligul", ObjectType.MET_MAST, "Метеощогла Тилігул", "Миколаївська обл", 46.895, 31.255,
            0.0, ObjectStatus.OPERATING, 0.0,
            "Дає прогнозній моделі фактичний вітер біля лиману",
            linkedFarm = "Тилігульська ВЕС"
        ),
        DemoObject(
            "farm-prymorska", ObjectType.WIND_FARM, "Приморська ВЕС", "Запорізька обл", 46.80, 36.30,
            200_000.0, ObjectStatus.MAINTENANCE, 0.0,
            "Демо-станція на плановому обслуговуванні, генерація тимчасово зупинена"
        ),
        DemoObject(
            "farm-orlivska", ObjectType.WIND_FARM, "Орлівська ВЕС", "Запорізька обл", 46.55, 36.05,
            100_000.0, ObjectStatus.NO_LINK, 0.0,
            "Демо-станція без зв'язку з диспетчерським центром"
        ),
        DemoObject(
            "farm-syvaska", ObjectType.WIND_FARM, "Сиваська ВЕС", "Херсонська обл", 46.12, 34.42,
            250_000.0, ObjectStatus.GENERATING, 96_000.0,
            "Демо-станція з типовим рівнем генерації"
        )
    )

    // Збирає повний список об'єктів з бази, телеметрії і демо-набору
    fun build(
        farms: List<WindFarmEntity>,
        turbines: List<TurbineEntity>,
        fleet: FleetTelemetry,
        nowMs: Long = System.currentTimeMillis()
    ): List<EnergyObject> {
        val telemetry = fleet.byTurbine()
        val turbinesByFarm = turbines.groupBy { it.farmId }
        val result = mutableListOf<EnergyObject>()
        val farmObjects = mutableMapOf<String, EnergyObject>()

        farms.forEach { farm ->
            val farmTurbines = turbinesByFarm[farm.id].orEmpty()
            val turbineObjects = farmTurbines.mapIndexed { index, turbine ->
                turbineObject(turbine, farm, index, farmTurbines.size, telemetry[turbine.id], fleet, nowMs)
            }
            val farmObject = farmObject(farm, turbineObjects, fleet, nowMs)
            farmObjects[farm.name] = farmObject
            result += farmObject
            result += turbineObjects
        }

        demoObjects.forEach { demo ->
            val linked = demo.linkedFarm?.let { farmObjects[it] }
            result += EnergyObject(
                id = "demo:${demo.key}",
                type = demo.type,
                name = demo.name,
                description = demo.description,
                region = demo.region,
                latitude = demo.latitude,
                longitude = demo.longitude,
                ratedKw = demo.ratedKw,
                // Підстанція пропускає через себе всю потужність пов'язаної станції
                currentKw = if (demo.type == ObjectType.SUBSTATION) linked?.currentKw ?: 0.0 else demo.staticKw,
                // Метеощогла показує вітер прогнозної моделі пов'язаної станції
                windSpeed = if (demo.type == ObjectType.MET_MAST) linked?.expectedWind else null,
                expectedWind = linked?.expectedWind,
                status = demo.status,
                parentName = linked?.name,
                farmId = linked?.farmId,
                updatedAt = if (linked != null) nowMs else 0L,
                isDemo = true
            )
        }
        return result
    }

    // Турбіни розміщуються рівним колом навколо центру станції
    fun turbinePosition(farm: WindFarmEntity, index: Int, count: Int): Pair<Double, Double> {
        val angle = 2 * PI * index / count.coerceAtLeast(1)
        val radiusDeg = TURBINE_RING_RADIUS_DEG
        val lat = farm.latitude + radiusDeg * sin(angle)
        val lon = farm.longitude + radiusDeg * cos(angle) / cos(farm.latitude * PI / 180)
        return lat to lon
    }

    private fun turbineObject(
        turbine: TurbineEntity,
        farm: WindFarmEntity,
        index: Int,
        count: Int,
        live: TurbineTelemetry?,
        fleet: FleetTelemetry,
        nowMs: Long
    ): EnergyObject {
        val (lat, lon) = turbinePosition(farm, index, count)
        return EnergyObject(
            id = "turbine:${turbine.id}",
            type = ObjectType.TURBINE,
            name = turbine.name,
            description = "Ротор ${(turbine.bladeRadius * 2).ua(0)} м, ККД ${turbine.efficiency.ua(0)} %",
            region = farm.region,
            latitude = lat,
            longitude = lon,
            ratedKw = turbine.ratedPowerKw,
            currentKw = live?.takeIf { it.link != SensorLink.OFFLINE }?.powerKw ?: 0.0,
            windSpeed = live?.takeIf { it.hasData }?.windSpeed,
            expectedWind = fleet.models[farm.id]?.expectedWind,
            status = turbineStatus(live),
            parentName = farm.name,
            farmId = farm.id,
            turbineId = turbine.id,
            updatedAt = live?.updatedAt?.takeIf { it > 0 } ?: nowMs
        )
    }

    private fun farmObject(farm: WindFarmEntity, turbines: List<EnergyObject>, fleet: FleetTelemetry, nowMs: Long): EnergyObject {
        val winds = turbines.mapNotNull { it.windSpeed }
        return EnergyObject(
            id = "farm:${farm.id}",
            type = ObjectType.WIND_FARM,
            name = farm.name,
            description = "${turbines.size} турбін під живою телеметрією",
            region = farm.region,
            latitude = farm.latitude,
            longitude = farm.longitude,
            ratedKw = turbines.sumOf { it.ratedKw },
            currentKw = turbines.sumOf { it.currentKw },
            windSpeed = if (winds.isEmpty()) null else winds.average(),
            expectedWind = fleet.models[farm.id]?.expectedWind,
            status = farmStatus(turbines),
            farmId = farm.id,
            updatedAt = nowMs
        )
    }

    // Статус турбіни з її телеметрії
    fun turbineStatus(live: TurbineTelemetry?): ObjectStatus = when {
        live == null || live.link == SensorLink.OFFLINE -> ObjectStatus.NO_LINK
        !live.hasData -> ObjectStatus.CALM
        live.status == MeasurementStatus.STORM -> ObjectStatus.STORM
        live.status == MeasurementStatus.GENERATING -> ObjectStatus.GENERATING
        else -> ObjectStatus.CALM
    }

    // Статус станції складається зі статусів її турбін, найважливіший має пріоритет
    fun farmStatus(turbines: List<EnergyObject>): ObjectStatus = when {
        turbines.isEmpty() -> ObjectStatus.CALM
        turbines.all { it.status == ObjectStatus.NO_LINK } -> ObjectStatus.NO_LINK
        turbines.any { it.status == ObjectStatus.STORM } -> ObjectStatus.STORM
        turbines.any { it.status == ObjectStatus.GENERATING } -> ObjectStatus.GENERATING
        else -> ObjectStatus.CALM
    }

    // Повна обробка списку, спершу відстань, потім фільтри, потім сортування
    fun process(objects: List<EnergyObject>, filter: ObjectFilter, sort: ObjectSortSpec, user: GeoPoint?): List<EnergyObject> =
        sort(applyFilter(withDistances(objects, user), filter), sort)

    fun withDistances(objects: List<EnergyObject>, user: GeoPoint?): List<EnergyObject> =
        if (user == null) objects
        else objects.map { it.copy(distanceKm = distanceKm(user, GeoPoint(it.latitude, it.longitude))) }

    // Кожен рівень фільтра звужує список, і об'єкт лишається лише якщо проходить усі рівні
    fun applyFilter(objects: List<EnergyObject>, filter: ObjectFilter): List<EnergyObject> {
        val query = filter.query.trim().lowercase()
        return objects.filter { obj ->
            (query.isEmpty() || searchText(obj).contains(query)) &&
                (filter.types.isEmpty() || obj.type in filter.types) &&
                (filter.statuses.isEmpty() || obj.status in filter.statuses) &&
                obj.currentKw >= filter.power.minKw &&
                (filter.farmId == null || obj.farmId == filter.farmId)
        }
    }

    // Сортування за обраним полем, а при рівних значеннях за назвою
    // Об'єкти без значення, наприклад без відстані, завжди йдуть у кінці
    fun sort(objects: List<EnergyObject>, spec: ObjectSortSpec): List<EnergyObject> {
        val byName = compareBy<EnergyObject> { it.name.lowercase() }
        if (spec.field == ObjectSort.NAME) {
            return if (spec.descending) objects.sortedWith(byName.reversed()) else objects.sortedWith(byName)
        }
        val key: (EnergyObject) -> Double? = when (spec.field) {
            ObjectSort.STATUS -> { o -> o.status.severity.toDouble() }
            ObjectSort.CURRENT_POWER -> { o -> o.currentKw }
            ObjectSort.RATED_POWER -> { o -> o.ratedKw }
            ObjectSort.WIND -> { o -> o.windSpeed }
            ObjectSort.DISTANCE -> { o -> o.distanceKm }
            ObjectSort.NAME -> { _ -> null }
        }
        val withValue = objects.filter { key(it) != null }
        val withoutValue = objects.filter { key(it) == null }.sortedWith(byName)
        val primary = compareBy<EnergyObject> { key(it) }
        val comparator = (if (spec.descending) primary.reversed() else primary).then(byName)
        return withValue.sortedWith(comparator) + withoutValue
    }

    // Відстань по поверхні Землі за формулою гаверсинусів
    fun distanceKm(a: GeoPoint, b: GeoPoint): Double {
        val dLat = (b.latitude - a.latitude) * PI / 180
        val dLon = (b.longitude - a.longitude) * PI / 180
        val h = sin(dLat / 2).pow(2) +
            cos(a.latitude * PI / 180) * cos(b.latitude * PI / 180) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_KM * asin(sqrt(h))
    }

    private fun searchText(obj: EnergyObject): String =
        listOfNotNull(obj.name, obj.region, obj.parentName, obj.description, obj.type.label, obj.status.label)
            .joinToString(" ")
            .lowercase()

    private const val EARTH_RADIUS_KM = 6371.0
    private const val TURBINE_RING_RADIUS_DEG = 0.012
}
