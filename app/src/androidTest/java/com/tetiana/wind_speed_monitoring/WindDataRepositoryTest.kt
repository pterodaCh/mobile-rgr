package com.tetiana.wind_speed_monitoring

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tetiana.wind_speed_monitoring.data.local.WindDatabase
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.data.remote.SensorDataSource
import com.tetiana.wind_speed_monitoring.data.repository.WindDataRepository
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementStatus
import com.tetiana.wind_speed_monitoring.domain.model.TurbineFilter
import com.tetiana.wind_speed_monitoring.domain.model.TurbineSort
import com.tetiana.wind_speed_monitoring.viewmodel.TurbinesViewModel
import com.tetiana.wind_speed_monitoring.viewmodel.state.UiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Інтеграційні тести шару даних на справжній Room, але в пам'яті
// Перевіряємо разом SQL-запити DAO, обмеження таблиць, транзакції і розрахунок потужності в репозиторії
@RunWith(AndroidJUnit4::class)
class WindDataRepositoryTest {

    private lateinit var database: WindDatabase
    private lateinit var repository: WindDataRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, WindDatabase::class.java).build()
        repository = WindDataRepository(database, SensorDataSource())
    }

    @After
    fun tearDown() = database.close()

    private suspend fun newFarm(): Long =
        database.farmDao().insert(WindFarmEntity(name = "Тестова ВЕС", region = "Київська обл", latitude = 50.4, longitude = 30.5))

    @Test
    fun seedIfEmpty_createsDemoDataOnlyOnce() = runBlocking {
        repository.seedIfEmpty()
        repository.seedIfEmpty()  // повторний виклик нічого не дублює

        assertEquals(2, repository.observeFarms().first().size)
        val turbines = repository.observeTurbineSummaries(TurbineFilter()).first()
        assertEquals(5, turbines.size)
        assertTrue(turbines.all { it.measurementCount == 168 })  // тиждень погодинних даних
    }

    @Test
    fun duplicateTurbineName_onSameFarm_isRejected() = runBlocking {
        val farmId = newFarm()
        assertTrue(repository.addTurbine(farmId, "ВТ-10", 40.0, 35.0, 2500.0).isSuccess)

        val duplicate = repository.addTurbine(farmId, " ВТ-10 ", 42.0, 36.0, 2500.0)

        assertTrue(duplicate.isFailure)
        assertTrue(duplicate.exceptionOrNull()!!.message!!.contains("вже існує"))
    }

    @Test
    fun addMeasurement_calculatesPowerAndStatus() = runBlocking {
        val turbineId = repository.addTurbine(newFarm(), "ВТ-11", 40.0, 40.0, 5000.0).getOrThrow()

        val normal = repository.addMeasurement(turbineId, 10.0).getOrThrow()
        val storm = repository.addMeasurement(turbineId, 30.0).getOrThrow()

        // 0.5 · 1.225 · π · 40² · 10³ · 0.4 / 1000 ≈ 1231.5 кВт
        assertEquals(1231.5, normal.powerKw, 0.1)
        assertEquals(MeasurementStatus.GENERATING, normal.status)
        assertEquals(0.0, storm.powerKw, 0.0)
        assertEquals(MeasurementStatus.STORM, storm.status)
    }

    @Test
    fun deleteTurbine_removesItsMeasurementsByCascade() = runBlocking {
        val turbineId = repository.addTurbine(newFarm(), "ВТ-12", 40.0, 40.0, 3000.0).getOrThrow()
        repository.addMeasurement(turbineId, 8.0)

        repository.deleteTurbine(turbineId)

        assertTrue(repository.observeAllMeasurements().first().none { it.turbineId == turbineId })
    }

    @Test
    fun turbineFilter_searchesAndSortsInSql() = runBlocking {
        repository.seedIfEmpty()

        val found = repository.observeTurbineSummaries(TurbineFilter(query = "ТЛ")).first()
        val byName = repository.observeTurbineSummaries(TurbineFilter(sort = TurbineSort.NAME)).first()

        assertEquals(listOf("ТЛ-01", "ТЛ-02"), found.map { it.name }.sorted())
        assertEquals(byName.map { it.name }.sorted(), byName.map { it.name })
    }

    // ViewModel поєднує три потоки Room в один UiState
    @Test
    fun turbinesViewModel_publishesSuccessAndReactsToFilter() = runBlocking {
        val viewModel = TurbinesViewModel(repository)

        suspend fun awaitTurbines(count: Int) = withTimeout(10_000) {
            viewModel.uiState.first { it is UiState.Success && it.data.turbines.size == count }
        }

        awaitTurbines(5)  // після автоматичного заповнення бази
        viewModel.onSearchChange("ТЛ")
        val filtered = awaitTurbines(2) as UiState.Success

        assertTrue(filtered.data.turbines.all { it.name.startsWith("ТЛ") })
        assertEquals(2, filtered.data.farms.size)
    }
}
