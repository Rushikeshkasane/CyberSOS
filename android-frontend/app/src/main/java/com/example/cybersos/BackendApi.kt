package com.example.cybersos

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object BackendApi {
    const val CONNECT_TIMEOUT_MILLIS = 10_000
    const val READ_TIMEOUT_MILLIS = 10_000

    val baseUrl: String = BuildConfig.API_BASE_URL.trim().let { configuredUrl ->
        if (configuredUrl.endsWith('/')) configuredUrl else "$configuredUrl/"
    }

    val analysis: AnalysisApi by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AnalysisApi(baseUrl)
    }

    fun endpoint(path: String): String =
        "${baseUrl.trimEnd('/')}/${path.trimStart('/')}"

    suspend fun checkHealth() = withContext(Dispatchers.IO) {
        analysis.checkHealth()
    }
}

internal fun Context.backendFailureMessage(endpoint: String, error: Exception): String {
    if (error is java.net.SocketTimeoutException) {
        return networkFailureMessage(endpoint, error)
    }
    if (error is java.io.IOException && !hasInternetConnection()) {
        return "Internet is unavailable. Connect this device to a network, then retry."
    }
    return networkFailureMessage(endpoint, error)
}

internal fun authFailureMessage(endpoint: String, error: AuthApiException): String =
    error.statusCode?.let { statusCode ->
        networkFailureMessage(
            endpoint,
            BackendApiException(statusCode, error.message ?: "Authentication request failed.")
        )
    } ?: error.message ?: "Authentication request failed."

private fun Context.hasInternetConnection(): Boolean {
    val connectivityManager =
        getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
    val network = connectivityManager.activeNetwork ?: return false
    val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
