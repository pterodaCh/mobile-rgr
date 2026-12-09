package com.tetiana.wind_speed_monitoring.domain.model

// Незмінний стан екрана моніторингу
// ViewModel створює новий екземпляр при кожній зміні даних,
// а Compose перемальовує лише ті частини, що читають змінені поля
data class WindTurbineUiState(
    // Поля введення
    val windSpeedInput: String = "",
    val bladeRadiusInput: String = "",
    val efficiencyInput: String = "",

    // Результати
    val windSpeed: Int = 0,
    val power: Int = 0,  // кВт
    val status: SystemStatus = SystemStatus.Idle,

    // Помилки перевірки
    val windSpeedError: String? = null,
    val bladeRadiusError: String? = null,
    val efficiencyError: String? = null
)