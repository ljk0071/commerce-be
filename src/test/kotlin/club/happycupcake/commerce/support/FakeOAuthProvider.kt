package club.happycupcake.commerce.support

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.ECDSAVerifier
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.Curve
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.ECKeyGenerator
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.Instant
import java.util.Base64
import java.util.Date
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import org.springframework.beans.factory.DisposableBean
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.test.context.DynamicPropertyRegistrar
import tools.jackson.databind.json.JsonMapper

/**
 * Google, 네이버, Apple의 토큰과 사용자 정보 API를 흉내 내는 HTTP 서버. 동의 화면은 없다: 테스트가 [grant]로 인가 코드를 정해 두고 콜백을 직접 부른다.
 * - `POST /token`: 정해 둔 코드면 access token을, Google과 Apple에는 RS256 ID 토큰(nonce 포함)도 준다. 모르는 코드는 400 `invalid_grant`이고,
 *   Google과 네이버는 client id와 secret도 본다(Google은 401 `invalid_client`). 네이버는 토큰 오류를 200과 `error`로 준다(실제 API로 확인).
 * - `GET /jwks`: ID 토큰 서명 키.
 * - `GET /userinfo`(Google), `GET /v1/nid/me`(네이버): access token의 사용자.
 * Apple 토큰 요청의 client_secret은 [APPLE_KEY]의 공개 키로 검증해 [Recorded.appleSecret]에 남긴다.
 */
class FakeOAuthProvider : DisposableBean {

    data class Profile(val subject: String, val email: String?, val name: String?, val emailVerified: Boolean = true)

    data class Recorded(val path: String, val form: Map<String, String>, val appleSecret: JWTClaimsSet?, val appleSecretKeyId: String?)

    private data class Grant(val provider: String, val profile: Profile, val nonce: String?)

    private val json = JsonMapper.builder().build()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val signingKey: RSAKey = RSAKeyGenerator(2048).keyID("fake-oidc").generate()
    private val grants = ConcurrentHashMap<String, Grant>()
    private val tokens = ConcurrentHashMap<String, Grant>()

    val requests: MutableList<Recorded> = CopyOnWriteArrayList()

    val baseUrl: String
        get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.executor = Executors.newVirtualThreadPerTaskExecutor()
        server.createContext("/") { exchange -> exchange.use { handle(it) } }
        server.start()
    }

    /** 제공자가 [code]를 [profile]의 동의로 발급한 것으로 둔다. OIDC는 인가 요청의 [nonce]를 ID 토큰에 넣는다. */
    fun grant(provider: String, code: String, profile: Profile, nonce: String? = null) {
        grants[code] = Grant(provider, profile, nonce)
    }

    fun tokenRequestsFor(code: String): List<Recorded> = requests.filter { it.path == "/token" && it.form["code"] == code }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val form = parseForm(String(exchange.requestBody.readAllBytes())).toMutableMap()
        // client_secret_basic(Google 기본)이면 client id는 Authorization 헤더에 있다.
        exchange.requestHeaders.getFirst("Authorization")?.takeIf { it.startsWith("Basic ") }?.let {
            val (id, secret) = String(Base64.getDecoder().decode(it.removePrefix("Basic "))).split(':', limit = 2)
            form.putIfAbsent("client_id", URLDecoder.decode(id, Charsets.UTF_8))
            form.putIfAbsent("client_secret", URLDecoder.decode(secret, Charsets.UTF_8))
        }
        when {
            exchange.requestMethod == "POST" && path == "/token" -> token(exchange, form)
            path == "/jwks" -> respond(exchange, 200, JWKSet(signingKey.toPublicJWK()).toJSONObject())
            path == "/userinfo" -> userInfo(exchange, mapOf("error" to "invalid_token"))?.let { (_, p) ->
                respond(exchange, 200, mapOf("sub" to p.subject, "email" to p.email, "email_verified" to p.emailVerified, "name" to p.name))
            }
            path == "/v1/nid/me" -> userInfo(exchange, mapOf("resultcode" to "024", "message" to "Authentication failed"))?.let { (_, p) ->
                val response = mapOf("id" to p.subject.takeIf { it != NAVER_NO_ID }, "email" to p.email, "name" to p.name)
                when (p.subject) {
                    NAVER_SERVER_ERROR -> respond(exchange, 500, mapOf("errorCode" to "SE99", "errorMessage" to "System error"))
                    NAVER_EMPTY_BODY -> exchange.sendResponseHeaders(200, -1)
                    else ->
                        respond(exchange, 200, mapOf("resultcode" to "00", "message" to "success") + if (p.subject == NAVER_NO_RESPONSE) emptyMap() else mapOf("response" to response))
                }
            }
            else -> respond(exchange, 404, mapOf("error" to "not_found"))
        }
        if (path == "/token" || path == "/userinfo" || path == "/v1/nid/me") requests.add(recorded(path, form))
    }

    private fun token(exchange: HttpExchange, form: Map<String, String>) {
        val naver = form["client_id"] == NAVER_CLIENT_ID
        val trusted = SECRETS[form["client_id"]]?.let { it == form["client_secret"] } ?: (form["client_id"] == APPLE_CLIENT_ID)
        val grant = if (trusted) grants.remove(form["code"].orEmpty()) else null
        if (grant == null) {
            return when {
                naver -> respond(exchange, 200, mapOf("error" to "invalid_request", "error_description" to "no valid data in session"))
                trusted -> respond(exchange, 400, mapOf("error" to "invalid_grant"))
                else -> respond(exchange, 401, mapOf("error" to "invalid_client"))
            }
        }
        val accessToken = UUID.randomUUID().toString()
        tokens[accessToken] = grant
        val body = mutableMapOf<String, Any?>("access_token" to accessToken, "token_type" to "Bearer", "expires_in" to 3600)
        if (grant.provider != "naver") body["id_token"] = idToken(grant, form["client_id"].orEmpty())
        if (grant.provider == "google") body["scope"] = "openid https://www.googleapis.com/auth/userinfo.profile https://www.googleapis.com/auth/userinfo.email"
        respond(exchange, 200, body)
    }

    private fun idToken(grant: Grant, clientId: String): String {
        val now = Instant.now()
        val claims =
            JWTClaimsSet.Builder()
                .issuer(if (grant.provider == "google") "https://accounts.google.com" else "https://appleid.apple.com")
                .subject(grant.profile.subject)
                .audience(clientId)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(600)))
                .claim("nonce", grant.nonce)
                .claim("email", grant.profile.email)
                // Apple은 email_verified를 문자열로 준다.
                .claim("email_verified", if (grant.provider == "apple") grant.profile.emailVerified.toString() else grant.profile.emailVerified)
                .build()
        return SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.keyID).build(), claims).apply { sign(RSASSASigner(signingKey)) }.serialize()
    }

    private fun userInfo(exchange: HttpExchange, invalidToken: Map<String, Any?>): Pair<String, Profile>? {
        val token = exchange.requestHeaders.getFirst("Authorization")?.removePrefix("Bearer ")
        val grant = token?.let(tokens::get)
        if (grant == null) {
            respond(exchange, 401, invalidToken)
            return null
        }
        return grant.provider to grant.profile
    }

    private fun recorded(path: String, form: Map<String, String>): Recorded {
        val secret = form["client_secret"]?.takeIf { form["client_id"] == APPLE_CLIENT_ID }?.let { runCatching { SignedJWT.parse(it) }.getOrNull() }
        val verified = secret?.takeIf { it.verify(ECDSAVerifier(APPLE_KEY.toECPublicKey())) }
        return Recorded(path, form, verified?.jwtClaimsSet, verified?.header?.keyID)
    }

    private fun parseForm(body: String): Map<String, String> =
        body.split('&').filter { it.contains('=') }.associate {
            URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
        }

    private fun respond(exchange: HttpExchange, status: Int, body: Any) {
        val bytes = json.writeValueAsBytes(body)
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }

    override fun destroy() = server.stop(0)

    companion object {
        const val GOOGLE_CLIENT_ID = "google-client-id"
        const val NAVER_CLIENT_ID = "naver-client-id"
        const val GOOGLE_CLIENT_SECRET = "google-secret"
        const val NAVER_CLIENT_SECRET = "naver-secret"
        private val SECRETS = mapOf(GOOGLE_CLIENT_ID to GOOGLE_CLIENT_SECRET, NAVER_CLIENT_ID to NAVER_CLIENT_SECRET)

        /** 이 subject의 네이버 사용자 정보에는 `response`가 없다. */
        const val NAVER_NO_RESPONSE = "naver-no-response"

        /** 이 subject의 네이버 사용자 정보에는 `response.id`가 없다. */
        const val NAVER_NO_ID = "naver-no-id"

        /** 이 subject의 네이버 사용자 정보 요청은 500이다. */
        const val NAVER_SERVER_ERROR = "naver-server-error"

        /** 이 subject의 네이버 사용자 정보는 본문 없는 200이다. */
        const val NAVER_EMPTY_BODY = "naver-empty-body"
        const val APPLE_CLIENT_ID = "club.happycupcake.commerce.web"
        const val APPLE_TEAM_ID = "TEAM123456"
        const val APPLE_KEY_ID = "KEY1234567"

        /** Apple 개발자 계정의 `.p8` 키를 흉내 낸다. */
        val APPLE_KEY = ECKeyGenerator(Curve.P_256).keyID(APPLE_KEY_ID).generate()

        val APPLE_PRIVATE_KEY_PEM: String =
            "-----BEGIN PRIVATE KEY-----\n" +
                Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(APPLE_KEY.toECPrivateKey().encoded) +
                "\n-----END PRIVATE KEY-----\n"
    }
}

@TestConfiguration(proxyBeanMethods = false)
class FakeOAuthConfiguration {

    @Bean
    fun fakeOAuthProvider() = FakeOAuthProvider()

    @Bean
    fun fakeOAuthProperties(provider: FakeOAuthProvider) =
        DynamicPropertyRegistrar { registry ->
            val client = "spring.security.oauth2.client"
            for (id in listOf("google", "naver", "apple")) {
                registry.add("$client.provider.$id.authorization-uri") { "https://$id.example/authorize" }
                registry.add("$client.provider.$id.token-uri") { "${provider.baseUrl}/token" }
            }
            registry.add("$client.registration.google.client-id") { FakeOAuthProvider.GOOGLE_CLIENT_ID }
            registry.add("$client.registration.google.client-secret") { FakeOAuthProvider.GOOGLE_CLIENT_SECRET }
            registry.add("$client.provider.google.jwk-set-uri") { "${provider.baseUrl}/jwks" }
            registry.add("$client.provider.google.user-info-uri") { "${provider.baseUrl}/userinfo" }
            registry.add("$client.registration.naver.client-id") { FakeOAuthProvider.NAVER_CLIENT_ID }
            registry.add("$client.registration.naver.client-secret") { FakeOAuthProvider.NAVER_CLIENT_SECRET }
            registry.add("$client.provider.naver.user-info-uri") { "${provider.baseUrl}/v1/nid/me" }
            registry.add("$client.registration.apple.client-id") { FakeOAuthProvider.APPLE_CLIENT_ID }
            registry.add("$client.provider.apple.jwk-set-uri") { "${provider.baseUrl}/jwks" }
            registry.add("commerce.oauth.apple.team-id") { FakeOAuthProvider.APPLE_TEAM_ID }
            registry.add("commerce.oauth.apple.key-id") { FakeOAuthProvider.APPLE_KEY_ID }
            registry.add("commerce.oauth.apple.private-key") { FakeOAuthProvider.APPLE_PRIVATE_KEY_PEM }
        }
}
