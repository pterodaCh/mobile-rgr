package com.tetiana.wind_speed_monitoring

import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.data.telemetry.TelemetryHub
import com.tetiana.wind_speed_monitoring.domain.logic.EnergyObjectCatalog
import com.tetiana.wind_speed_monitoring.domain.model.FleetTelemetry
import com.tetiana.wind_speed_monitoring.domain.model.GeoPoint
import com.tetiana.wind_speed_monitoring.domain.model.ObjectFilter
import com.tetiana.wind_speed_monitoring.domain.model.ObjectSort
import com.tetiana.wind_speed_monitoring.domain.model.ObjectSortSpec
import com.tetiana.wind_speed_monitoring.domain.model.ObjectStatus
import com.tetiana.wind_speed_monitoring.domain.model.ObjectType
import com.tetiana.wind_speed_monitoring.domain.model.PowerThreshold
import com.tetiana.wind_speed_monitoring.domain.model.SensorLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

// Перевіряємо живу телеметрію та логіку карти об'єктів
class TelemetryAndMapTest {

    private val farm = WindFarmEntity(id = 1, name = "Ботієвська ВЕС", region = "Запорізька обл", latitude = 46.69, longitude = 35.28)
    private val turbine = TurbineEntity(id = 7, farmId = 1, name = "ВТ-01", bladeRadius = 45.0, efficiency = 38.0, ratedPowerKw = 3000.0)

    private fun hub(scope: CoroutineScope) = TelemetryHub(
        scope = scope,
        farms = flowOf(listOf(farm)),
        turbines = flowOf(listOf(turbine)),
        forecastProvider = { null },
        random = Random(1),
        tickMs = 5,
        modelPeriodMs = 50,
        randomFailureChance = 0.0,
        glitchChance = 0.0,
        baseBackoffMs = 5,
        maxBackoffMs = 20
    )

    @Test
    fun shortFault_recoversByItself_andLinkLoss_needsManualReconnect() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val hub = hub(scope)
        val collector = scope.launch { hub.fleet.collect { } }
        try {
            withTimeout(5_000) {
                val online = hub.fleet.first { f -> f.turbines.any { it.hasData } }.turbines.first()

                // Після короткого збою є кілька перепідключень, а потім знову приходять дані
                hub.injectShortFault(online)
                hub.fleet.first { f -> f.turbines.first().link == SensorLink.RECONNECTING }
                hub.fleet.first { f -> f.turbines.first().link == SensorLink.ONLINE && f.reconnects >= 3 }

                // Під час обриву зв'язку спроби закінчуються, і датчик лишається без зв'язку
                hub.injectLinkLoss(online)
                val lost = hub.fleet.first { f -> f.turbines.first().link == SensorLink.OFFLINE }
                assertEquals(0.0, lost.totalPowerKw, 0.001)

                // Ручне перепідключення повертає датчик
                hub.reconnect(online)
                hub.fleet.first { f -> f.turbines.first().link == SensorLink.ONLINE && f.turbines.first().hasData }
            }
        } finally {
            collector.cancel()
            scope.cancel()
        }
    }

    @Test
    fun catalog_buildsFarmTurbinesAndDemoObjects() {
        val objects = EnergyObjectCatalog.build(listOf(farm), listOf(turbine), FleetTelemetry())
        assertTrue(objects.any { it.id == "farm:1" && it.type == ObjectType.WIND_FARM })
        assertTrue(objects.any { it.id == "turbine:7" && it.parentName == "Ботієвська ВЕС" })
        // Підстанція прив'язана до станції з бази за назвою
        assertEquals(1L, objects.first { it.name == "ПС 330 кВ Приморська" }.farmId)
        // Без телеметрії турбіна вважається без зв'язку
        assertEquals(ObjectStatus.NO_LINK, objects.first { it.id == "turbine:7" }.status)
    }

    @Test
    fun filters_combineAllLevels() {
        val objects = EnergyObjectCatalog.build(listOf(farm), listOf(turbine), FleetTelemetry())
        val farmsOnly = EnergyObjectCatalog.applyFilter(objects, ObjectFilter(types = setOf(ObjectType.WIND_FARM)))
        assertTrue(farmsOnly.all { it.type == ObjectType.WIND_FARM })
        val generatingFarms = EnergyObjectCatalog.applyFilter(
            objects,
            ObjectFilter(types = setOf(ObjectType.WIND_FARM), statuses = setOf(ObjectStatus.GENERATING), power = PowerThreshold.FROM_5MW)
        )
        assertEquals(listOf("Сиваська ВЕС"), generatingFarms.map { it.name })
        val search = EnergyObjectCatalog.applyFilter(objects, ObjectFilter(query = "метеощогла"))
        assertEquals(2, search.size)
        val byFarm = EnergyObjectCatalog.applyFilter(objects, ObjectFilter(farmId = 1))
        assertTrue(byFarm.all { it.farmId == 1L })
    }

    @Test
    fun sorting_andDistances() {
        val objects = EnergyObjectCatalog.build(listOf(farm), listOf(turbine), FleetTelemetry())
        val kyiv = GeoPoint(50.45, 30.52)
        val byDistance = EnergyObjectCatalog.process(objects, ObjectFilter(), ObjectSortSpec(ObjectSort.DISTANCE), kyiv)
        val distances = byDistance.mapNotNull { it.distanceKm }
        assertEquals(distances.sorted(), distances)
        val byRated = EnergyObjectCatalog.sort(objects, ObjectSortSpec(ObjectSort.RATED_POWER, descending = true))
        assertEquals("ПС 330 кВ Приморська", byRated.first().name)
        // Від Києва до Одеси приблизно 440 км
        assertEquals(440.0, EnergyObjectCatalog.distanceKm(kyiv, GeoPoint(46.48, 30.72)), 15.0)
    }
}
