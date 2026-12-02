package ro.upb.traveler.auth

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.headersOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ro.upb.traveler.api.createHttpClient

val TEST_CONFIG = AuthConfig(
    issuer = "https://auth.test/application/o/traveler-app/",
    apiBaseUrl = "https://api.test",
    redirectUri = "ro.upb.traveler:/oauth2redirect",
)

const val DISCOVERY_JSON = """{
  "issuer": "https://auth.test/application/o/traveler-app/",
  "authorization_endpoint": "https://auth.test/application/o/authorize/",
  "token_endpoint": "https://auth.test/application/o/token/",
  "revocation_endpoint": "https://auth.test/application/o/revoke/",
  "jwks_uri": "https://auth.test/jwks/"
}"""

class FakeClock(var now: Long = 1_000_000_000_000L) : EpochClock {
    override fun nowMillis() = now
}

class InMemoryTokenStore(var tokens: StoredTokens? = null) : TokenStore {
    override suspend fun read() = tokens

    override suspend fun write(tokens: StoredTokens) {
        this.tokens = tokens
    }

    override suspend fun clear() {
        tokens = null
    }
}

fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

fun tokenJson(access: String = "access", refresh: String? = "refresh", expiresIn: Long = 900) =
    """{"access_token":"$access",${refresh?.let { "\"refresh_token\":\"$it\"," } ?: ""}"token_type":"Bearer","expires_in":$expiresIn}"""

/** Records the requests and answers with [handler]. The discovery document is answered by default. */
class Recorder(
    /** Runs the mock engine on this dispatcher instead of a real thread, so that virtual time covers the calls. */
    dispatcher: kotlinx.coroutines.CoroutineDispatcher?,
    private val handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
) {
    constructor(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) : this(null, handler)

    /**
     * The mock engine answers on its own threads, several calls at a time (a sign-out sends the logout, the token revoke
     * and the push token deletion together). Appending to a plain list from those threads could lose a request, so each
     * request replaces an immutable copy under a lock, and the tests read the latest copy.
     */
    private val recording = Mutex()

    @kotlin.concurrent.Volatile
    private var recorded: List<HttpRequestData> = emptyList()

    val requests: List<HttpRequestData> get() = recorded

    /** Status of the discovery document. */
    var discoveryStatus = HttpStatusCode.OK
    val engine = MockEngine(
        MockEngineConfig().apply {
            if (dispatcher != null) this.dispatcher = dispatcher
            addHandler { request ->
                recording.withLock { recorded = recorded + request }
                if (request.url.encodedPath.endsWith("/.well-known/openid-configuration")) json(if (discoveryStatus == HttpStatusCode.OK) DISCOVERY_JSON else "{}", discoveryStatus) else handler(request)
            }
        },
    )
    val client = createHttpClient(engine)

    fun to(path: String) = requests.filter { it.url.encodedPath == path }
}

fun HttpRequestData.formBody(): Map<String, String> =
    (body as io.ktor.http.content.OutgoingContent.ByteArrayContent).bytes().decodeToString().split('&').associate {
        it.substringBefore('=') to it.substringAfter("=").decodeURLQueryComponent(plusIsSpace = true)
    }
