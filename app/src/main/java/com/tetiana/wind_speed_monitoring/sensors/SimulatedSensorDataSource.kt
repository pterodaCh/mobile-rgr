package com.tetiana.wind_speed_monitoring.sensors

import com.tetiana.wind_speed_monitoring.sensors.model.TurbineSimState
import com.tetiana.wind_speed_monitoring.sensors.model.TurbineSimulationModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

//
//  Імітоване джерело сенсорів ВЕС (вітер, напруга, струм, температура генератора).
//  observeState це холодний Flow. Кожен новий збирач отримує власну модель.
//  Тому SensorRepository ділить один потік між усіма сенсорами через shareIn,
//  і напруга завжди узгоджена з вітром.
//  strongWind читається на кожному кроці, тому перемикач на екрані діє одразу
//
class SimulatedSensorDataSource {

    fun observeState(strongWind: () -> Boolean): Flow<TurbineSimState> = flow {
        val model = TurbineSimulationModel()
        while (currentCoroutineContext().isActive) {
            emit(model.step(strongWind()))
            delay(STEP_MS)
        }
    }

    //
    //  Знімок для фонової перевірки WorkManager.
    //  Модель проганяємо кілька кроків, щоб вітер і температура встигли "розігрітися"
    //
    fun snapshot(strongWind: Boolean): TurbineSimState {
        val model = TurbineSimulationModel()
        var state = model.step(strongWind)
        repeat(WARMUP_STEPS) { state = model.step(strongWind) }
        return state
    }

    companion object {
        const val STEP_MS = 1_000L
        private const val WARMUP_STEPS = 60
    }
}
