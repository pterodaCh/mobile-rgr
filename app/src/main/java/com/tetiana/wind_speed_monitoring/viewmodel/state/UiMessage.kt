package com.tetiana.wind_speed_monitoring.viewmodel.state

import com.tetiana.wind_speed_monitoring.network.error.AppError
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind

// Разове повідомлення для Snackbar
// Якщо retryable увімкнено, Snackbar отримує кнопку повтору
// Передається через Channel, щоб після повороту екрана повідомлення не з'явилось удруге
data class UiMessage(
    val text: String,
    val retryable: Boolean = false,
    val isError: Boolean = false
) {
    companion object {
        fun from(error: AppError) = UiMessage(
            text = "${error.title}: ${error.message}",
            retryable = error.isRetryable || error.kind == ErrorKind.NO_INTERNET,
            isError = true
        )
    }
}
