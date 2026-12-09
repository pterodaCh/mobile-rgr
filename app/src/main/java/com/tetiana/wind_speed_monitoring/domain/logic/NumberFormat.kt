package com.tetiana.wind_speed_monitoring.domain.logic

import java.util.Locale

// Українська локаль, щоб десятковим роздільником у тексті завжди була кома
val UA_LOCALE: Locale = Locale.forLanguageTag("uk-UA")

// Число з заданою кількістю знаків після коми, наприклад 12,5
fun Double.ua(digits: Int = 1): String = String.format(UA_LOCALE, "%.${digits}f", this)
