package ro.upb.traveler.api

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/** The JSON settings for the provider and the backend: unknown fields are ignored so that either side can add some. */
val AppJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

const val CONNECT_TIMEOUT_MS = 3_000L
const val REQUEST_TIMEOUT_MS = 10_000L

private fun HttpClientConfig<*>.configure() {
    // Errors are handled by the callers, which look at the status code themselves.
    expectSuccess = false
    install(ContentNegotiation) { json(AppJson) }
    // A weak network must give an error within seconds, not hang (the spec asks for 3 seconds on most calls).
    install(HttpTimeout) {
        connectTimeoutMillis = CONNECT_TIMEOUT_MS
        requestTimeoutMillis = REQUEST_TIMEOUT_MS
        socketTimeoutMillis = REQUEST_TIMEOUT_MS
    }
}

/** One client for the provider and the backend. With no [engine] the one of the platform is used (OkHttp, Darwin). */
fun createHttpClient(engine: HttpClientEngine? = null): HttpClient =
    if (engine == null) HttpClient { configure() } else HttpClient(engine) { configure() }
