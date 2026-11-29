package ro.upb.traveler.auth

import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class OidcClientTest {
    private fun client(handler: io.ktor.client.engine.mock.MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> io.ktor.client.request.HttpResponseData = { json("{}", HttpStatusCode.NotFound) }): Pair<Recorder, OidcClient> {
        val recorder = Recorder(handler)
        return recorder to OidcClient(recorder.client, TEST_CONFIG)
    }

    @Test
    fun discoveryReadsTheWellKnownDocumentOnce() = runTest {
        val (rec, oidc) = client()
        val metadata = oidc.discover()
        oidc.discover()
        assertEquals("https://auth.test/application/o/token/", metadata.tokenEndpoint)
        assertEquals(1, rec.requests.size)
        assertEquals("/application/o/traveler-app/.well-known/openid-configuration", rec.requests[0].url.encodedPath)
    }

    @Test
    fun discoveryOfAnotherIssuerIsRefused() = runTest {
        val rec = Recorder { json("{}") }
        val other = OidcClient(rec.client, TEST_CONFIG.copy(issuer = "https://other.test/o/"))
        assertFailsWith<OidcException> { other.discover() }
    }

    @Test
    fun authorizationUrlCarriesTheParameters() = runTest {
        val (_, oidc) = client()
        val request = oidc.createAuthorizationRequest(oidc.discover())
        val url = Url(request.url)
        assertEquals("auth.test", url.host)
        assertEquals("/application/o/authorize/", url.encodedPath)
        val p = url.parameters
        assertEquals("code", p["response_type"])
        assertEquals("traveler-app", p["client_id"])
        assertEquals("ro.upb.traveler:/oauth2redirect", p["redirect_uri"])
        assertEquals("openid profile email offline_access", p["scope"])
        assertEquals(request.state, p["state"])
        assertEquals("S256", p["code_challenge_method"])
        assertEquals(Pkce.challenge(request.codeVerifier), p["code_challenge"])
    }

    @Test
    fun redirectWithCode() {
        val (_, oidc) = client()
        assertEquals(
            RedirectResult.Code("abc 1"),
            oidc.parseRedirect("ro.upb.traveler:/oauth2redirect?code=abc+1&state=s1", "s1"),
        )
    }

    @Test
    fun redirectWithError() {
        val (_, oidc) = client()
        val result = oidc.parseRedirect("ro.upb.traveler:/oauth2redirect?error=access_denied&error_description=No&state=s1", "s1")
        assertEquals(RedirectResult.Denied("access_denied", "No"), result)
    }

    @Test
    fun redirectWithWrongOrMissingStateIsRefused() {
        val (_, oidc) = client()
        assertEquals(RedirectResult.StateMismatch, oidc.parseRedirect("ro.upb.traveler:/oauth2redirect?code=c&state=other", "s1"))
        assertEquals(RedirectResult.StateMismatch, oidc.parseRedirect("ro.upb.traveler:/oauth2redirect?code=c", "s1"))
        assertEquals(RedirectResult.StateMismatch, oidc.parseRedirect("ro.upb.traveler:/oauth2redirect?error=x", "s1"))
    }

    @Test
    fun redirectToAnotherUriOrWithoutCodeIsInvalid() {
        val (_, oidc) = client()
        assertEquals(RedirectResult.Invalid, oidc.parseRedirect("evil.app:/oauth2redirect?code=c&state=s1", "s1"))
        assertEquals(RedirectResult.Invalid, oidc.parseRedirect("ro.upb.traveler:/oauth2redirectx?code=c&state=s1", "s1"))
        assertEquals(RedirectResult.Invalid, oidc.parseRedirect("ro.upb.traveler:/oauth2redirect?state=s1", "s1"))
    }

    @Test
    fun codeExchangeSendsTheVerifierAndReadsTheTokens() = runTest {
        val (rec, oidc) = client { json(tokenJson("a1", "r1", 900)) }
        val grant = oidc.exchangeCode(oidc.discover(), "the-code", "the-verifier")
        assertEquals(TokenGrant("a1", "r1", 900), grant)
        val form = rec.to("/application/o/token/").single().formBody()
        assertEquals("authorization_code", form["grant_type"])
        assertEquals("the-code", form["code"])
        assertEquals("the-verifier", form["code_verifier"])
        assertEquals("traveler-app", form["client_id"])
        assertEquals("ro.upb.traveler:/oauth2redirect", form["redirect_uri"])
        assertNull(form["client_secret"])
    }

    @Test
    fun refreshSendsTheRefreshToken() = runTest {
        val (rec, oidc) = client { json(tokenJson("a2", null)) }
        val grant = oidc.refresh("r1")
        assertEquals(TokenGrant("a2", null, 900), grant)
        val form = rec.to("/application/o/token/").single().formBody()
        assertEquals("refresh_token", form["grant_type"])
        assertEquals("r1", form["refresh_token"])
    }

    @Test
    fun invalidGrantIsTold() = runTest {
        val (_, oidc) = client { json("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest) }
        val e = assertFailsWith<OidcException> { oidc.refresh("r1") }
        assertEquals(OidcException.Kind.InvalidGrant, e.kind)
    }

    @Test
    fun serverErrorIsUnavailable() = runTest {
        val (_, oidc) = client { json("{}", HttpStatusCode.BadGateway) }
        assertEquals(OidcException.Kind.Unavailable, assertFailsWith<OidcException> { oidc.refresh("r1") }.kind)
    }

    @Test
    fun noConnectionIsANetworkError() = runTest {
        val engine = io.ktor.client.engine.mock.MockEngine { throw RuntimeException("down") }
        val oidc = OidcClient(ro.upb.traveler.api.createHttpClient(engine), TEST_CONFIG)
        assertEquals(OidcException.Kind.Network, assertFailsWith<OidcException> { oidc.discover() }.kind)
    }

    @Test
    fun revocationPostsTheRefreshToken() = runTest {
        val (rec, oidc) = client { json("{}") }
        oidc.revoke("r1")
        val form = rec.to("/application/o/revoke/").single().formBody()
        assertEquals("r1", form["token"])
        assertEquals("refresh_token", form["token_type_hint"])
    }
}
