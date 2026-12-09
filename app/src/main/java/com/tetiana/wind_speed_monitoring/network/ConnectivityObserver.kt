package com.tetiana.wind_speed_monitoring.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// ErrorHandler залежить від цього інтерфейсу, тому в тестах
// перевірку мережі легко замінити простою лямбдою
fun interface ConnectivityChecker {
    fun isOnline(): Boolean
}

// Перевірка інтернет-з'єднання
// isOnline миттєво перевіряє мережу перед запитом
// onlineState оновлюється сам, тож банер про відсутність мережі
// з'являється і зникає автоматично
// Для роботи потрібен дозвіл ACCESS_NETWORK_STATE у маніфесті
class ConnectivityObserver(context: Context) : ConnectivityChecker {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _onlineState = MutableStateFlow(isOnline())
    val onlineState: StateFlow<Boolean> = _onlineState.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _onlineState.value = isOnline()
        }

        override fun onLost(network: Network) {
            _onlineState.value = isOnline()
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            _onlineState.value = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    init {
        // Спостерігач живе стільки ж, скільки процес, бо створюється в AppContainer
        runCatching { connectivityManager.registerDefaultNetworkCallback(callback) }
    }

    override fun isOnline(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
