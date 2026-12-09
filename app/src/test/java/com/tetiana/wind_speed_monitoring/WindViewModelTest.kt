package com.tetiana.wind_speed_monitoring

import com.tetiana.wind_speed_monitoring.domain.model.SystemStatus
import com.tetiana.wind_speed_monitoring.viewmodel.WindViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

// Тести ViewModel екрана моніторингу
// Перевіряємо перевірку введення, розрахунок потужності P = ½ · ρ · π · r² · v³ · η і стан турбіни
class WindViewModelTest {

    private fun calculate(wind: String, radius: String, efficiency: String): WindViewModel =
        WindViewModel().apply {
            onWindSpeedChanged(wind)
            onBladeRadiusChanged(radius)
            onEfficiencyChanged(efficiency)
            calculateGeneration()
        }

    @Test
    fun validInput_calculatesPowerAndGeneratingStatus() {
        val state = calculate("10", "40", "40").uiState.value

        // 0.5 · 1.225 · π · 40² · 10³ · 0.4 = 1 231 504 Вт, тобто 1231 кВт
        assertEquals(1231, state.power)
        assertEquals(SystemStatus.Generating, state.status)
        assertNull(state.windSpeedError)
    }

    @Test
    fun calmWind_givesZeroPower() {
        val state = calculate("2", "40", "40").uiState.value
        assertEquals(0, state.power)
        assertEquals(SystemStatus.Calm, state.status)
    }

    @Test
    fun stormWind_stopsTurbine() {
        val state = calculate("30", "40", "40").uiState.value
        assertEquals(0, state.power)
        assertEquals(SystemStatus.StormWarning, state.status)
    }

    @Test
    fun invalidInput_showsErrorsUnderEachField() {
        val state = calculate("-5", "0", "150").uiState.value
        assertNotNull(state.windSpeedError)
        assertNotNull(state.bladeRadiusError)
        assertNotNull(state.efficiencyError)
        assertEquals(0, state.power)  // розрахунок не виконувався
    }

    @Test
    fun editingField_clearsItsError() {
        val viewModel = calculate("abc", "40", "40")
        assertNotNull(viewModel.uiState.value.windSpeedError)

        viewModel.onWindSpeedChanged("12")
        assertNull(viewModel.uiState.value.windSpeedError)
    }
}
