package club.happycupcake.commerce.auth

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.auth.controller.dto.response.OAuthProvider
import club.happycupcake.commerce.auth.oauth.AppleClientSecret
import club.happycupcake.commerce.auth.oauth.OAuthLoginCodes
import club.happycupcake.commerce.auth.oauth.OAuthLoginFailureHandler
import club.happycupcake.commerce.auth.oauth.OAuthLoginSuccessHandler
import club.happycupcake.commerce.auth.oauth.RedisAuthorizationRequestRepository
import club.happycupcake.commerce.auth.oauth.SocialAccounts
import club.happycupcake.commerce.auth.oauth.SocialProfile
import club.happycupcake.commerce.support.FakeOAuthConfiguration
import club.happycupcake.commerce.support.FakeOAuthProvider
import club.happycupcake.commerce.support.FakeOAuthProvider.Profile
import club.happycupcake.commerce.support.OAuthFlow
import club.happycupcake.commerce.support.OAuthFlow.Companion.FRONTEND_HOST
import club.happycupcake.commerce.support.TestUsers
import com.jayway.jsonpath.JsonPath
import jakarta.servlet.http.Cookie
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/** 소셜 로그인(BACKEND_GUIDE "소셜 로그인"). 제공자는 [FakeOAuthProvider]가 흉내 낸다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, TestUsers::class, FakeOAuthConfiguration::class, OAuthFlow::class)
class OAuthLoginTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val flow: OAuthFlow,
    @Autowired private val provider: FakeOAuthProvider,
    @Autowired private val users: TestUsers,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val redis: StringRedisTemplate,
    @Autowired private val successHandler: OAuthLoginSuccessHandler,
    @Autowired private val failureHandler: OAuthLoginFailureHandler,
    @Autowired private val accounts: SocialAccounts,
    @Autowired private val codes: OAuthLoginCodes,
    @Autowired private val transactionManager: PlatformTransactionManager,
) {

    @Test
    fun `Google 로그인을 시작하면 binding은 제공자에 보내지 않고 프론트엔드 origin의 redirect_uri와 state 쿠키를 준다`() {
        val started = flow.start("google")

        assertThat(started.result.response.getHeader("Location")).startsWith("https://google.example/authorize?")
        assertThat(started.query["redirect_uri"]).isEqualTo("http://$FRONTEND_HOST/login/oauth2/code/google")
        assertThat(started.query["scope"]).isEqualTo("openid profile email")
        assertThat(started.query).containsKeys("state", "nonce").doesNotContainKey("binding")
        assertThat(started.query.values).doesNotContain(started.binding)
        val cookie = started.result.response.getHeaders("Set-Cookie").single { it.startsWith("OAUTH2_STATE=") }
        assertThat(cookie).contains("OAUTH2_STATE=${started.state}", "Path=/login/oauth2/code", "HttpOnly", "SameSite=Lax").doesNotContain("Secure")
        assertThat(started.result.response.getCookie("SESSION")).isNull()
    }

    @Test
    fun `https 프록시 뒤에서는 redirect_uri가 https이고 state 쿠키는 cross-site POST에도 실리게 SameSite=None, Secure다`() {
        val started = flow.start("apple", https = true)

        assertThat(started.query["redirect_uri"]).isEqualTo("https://$FRONTEND_HOST/login/oauth2/code/apple")
        assertThat(started.query["response_mode"]).isEqualTo("form_post")
        assertThat(started.query["scope"]).isEqualTo("openid name email")
        assertThat(started.result.response.getHeaders("Set-Cookie").single { it.startsWith("OAUTH2_STATE=") }).contains("Secure", "SameSite=None")
    }

    @Test
    fun `Google 콜백은 세션 없이 1회용 코드를 주고, 코드 교환이 처음 로그인한 회원을 만들고 로그인시킨다`() {
        val binding = flow.newBinding()
        val started = flow.start("google", binding)
        val email = "google-${UUID.randomUUID()}@example.com"
        provider.grant("google", "google-code-1", Profile(subject = "g-${UUID.randomUUID()}", email = email.uppercase(), name = "구글 사용자"), started.nonce)

        val callback = flow.callback(started, "google-code-1")

        assertThat(callback).hasStatus(HttpStatus.FOUND)
        assertThat(callback.response.getHeader("Location")).matches("http://localhost:3000/auth/oauth/callback\\?code=[A-Za-z0-9_-]{43}")
        // 로그인 세션은 코드 교환이 만든다. XSRF-TOKEN은 실려도 된다: csrf.spa()의 요청 핸들러(SpaCsrfTokenRequestHandler)는
        // 지연 토큰을 요청마다 읽어서, 이 쿠키가 없는 요청이면 어느 응답에나 익명 CSRF 토큰을 싣는다. 로그인과는 관계없다.
        assertThat(callback.response.cookies.map { it.name }).doesNotContain("SESSION")
        assertThat(callback.response.getHeaders("Set-Cookie")).anyMatch { it.startsWith("OAUTH2_STATE=;") && it.contains("Max-Age=0") }
        assertThat(provider.tokenRequestsFor("google-code-1").single().form)
            .containsEntry("redirect_uri", "http://$FRONTEND_HOST/login/oauth2/code/google")

        val exchange = flow.exchange(callback.response.getHeader("Location")!!.substringAfter("code="), binding)

        assertThat(exchange).hasStatus(HttpStatus.OK)
        assertThat(exchange).bodyJson().extractingPath("$.user.email").isEqualTo(email)
        assertThat(exchange).bodyJson().extractingPath("$.user.name").isEqualTo("구글 사용자")
        val session = exchange.response.cookies.last { it.name == "SESSION" }
        assertThat(exchange.response.cookies.map { it.name }).contains("XSRF-TOKEN")
        assertThat(mvc.get().uri("/api/v1/me").cookie(session).exchange()).bodyJson().extractingPath("$.email").isEqualTo(email)
        assertThat(passwordHashOf(email)).isNull()
    }

    @Test
    fun `같은 제공자 계정으로 다시 로그인하면 같은 회원이고, 이름이나 이메일이 바뀌어도 새 회원을 만들지 않는다`() {
        val subject = "g-${UUID.randomUUID()}"
        val email = "again-${UUID.randomUUID()}@example.com"
        val first = signIn("google", Profile(subject, email, "처음 이름"))

        val second = signIn("google", Profile(subject, "changed-${UUID.randomUUID()}@example.com", "바뀐 이름"))

        assertThat(userIdOf(second)).isEqualTo(userIdOf(first))
        assertThat(second).bodyJson().extractingPath("$.user.email").isEqualTo(email)
    }

    @Test
    fun `네이버는 response 안의 id, 이메일, 이름으로 회원을 만든다`() {
        val email = "naver-${UUID.randomUUID()}@example.com"

        val result = signIn("naver", Profile("n-${UUID.randomUUID()}", email, "네이버 사용자"))

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.user.name").isEqualTo("네이버 사용자")
        assertThat(jdbc.queryForObject("select provider from social_accounts where user_id = ?", String::class.java, userIdOf(result))).isEqualTo("naver")
    }

    @Test
    fun `Apple은 form POST로 돌아오고, 이름은 user 필드에서 읽고, client_secret은 요청마다 만든 ES256 JWT다`() {
        val binding = flow.newBinding()
        val email = "${UUID.randomUUID()}@privaterelay.appleid.com"
        val code = flow.loginCode(
            "apple",
            Profile("a-${UUID.randomUUID()}", email, name = null),
            binding,
            extra = mapOf("user" to """{"name":{"firstName":"길동","lastName":"홍"},"email":"$email"}"""),
        )

        val result = flow.exchange(code, binding)

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.user.name").isEqualTo("홍길동")
        val token = provider.requests.last { it.path == "/token" && it.form["client_id"] == FakeOAuthProvider.APPLE_CLIENT_ID }
        assertThat(token.appleSecretKeyId).isEqualTo(FakeOAuthProvider.APPLE_KEY_ID)
        val claims = requireNotNull(token.appleSecret)
        assertThat(claims.issuer).isEqualTo(FakeOAuthProvider.APPLE_TEAM_ID)
        assertThat(claims.subject).isEqualTo(FakeOAuthProvider.APPLE_CLIENT_ID)
        assertThat(claims.audience).containsExactly(AppleClientSecret.AUDIENCE)
        assertThat(claims.expirationTime).isAfter(claims.issueTime)
    }

    @Test
    fun `Apple이 이름을 주지 않으면(두 번째 동의부터) 이메일 앞부분을 이름으로 쓴다`() {
        val binding = flow.newBinding()
        val local = "relay${UUID.randomUUID().toString().take(8)}"

        val result = flow.exchange(flow.loginCode("apple", Profile("a-${UUID.randomUUID()}", "$local@privaterelay.appleid.com", null), binding), binding)

        assertThat(result).bodyJson().extractingPath("$.user.name").isEqualTo(local)
    }

    @Test
    fun `비밀번호로 가입한 이메일이면 EMAIL_TAKEN이고 계정을 잇지 않는다`() {
        val email = "taken-${UUID.randomUUID()}@example.com"
        users.signUp(email)
        val started = flow.start("naver")
        val subject = "n-${UUID.randomUUID()}"
        provider.grant("naver", "naver-taken", Profile(subject, email, "네이버"))

        val callback = flow.callback(started, "naver-taken")

        assertThat(callback.response.getHeader("Location")).isEqualTo("http://$FRONTEND_HOST/auth/oauth/callback?error=EMAIL_TAKEN")
        assertThat(jdbc.queryForObject("select count(*) from social_accounts where subject = ?", Int::class.java, subject)).isZero()
    }

    @Test
    fun `제공자가 확인하지 않은 이메일이거나 이메일을 주지 않으면 OAUTH_FAILED이고 회원을 만들지 않는다`() {
        for ((id, profile) in listOf(
            "google" to Profile("g-${UUID.randomUUID()}", "unverified-${UUID.randomUUID()}@example.com", "확인 안 됨", emailVerified = false),
            "naver" to Profile("n-${UUID.randomUUID()}", null, "이메일 없음"),
        )) {
            val started = flow.start(id)
            val code = "code-${UUID.randomUUID()}"
            provider.grant(id, code, profile, started.nonce)

            val callback = flow.callback(started, code)

            assertThat(callback.response.getHeader("Location")).isEqualTo("http://$FRONTEND_HOST/auth/oauth/callback?error=OAUTH_FAILED")
            assertThat(jdbc.queryForObject("select count(*) from social_accounts where subject = ?", Int::class.java, profile.subject)).isZero()
        }
    }

    @Test
    fun `네이버 사용자 정보 요청이 실패하거나 본문, response, id가 없으면 OAUTH_FAILED이고 회원을 만들지 않는다`() {
        val subjects =
            listOf(FakeOAuthProvider.NAVER_SERVER_ERROR, FakeOAuthProvider.NAVER_EMPTY_BODY, FakeOAuthProvider.NAVER_NO_RESPONSE, FakeOAuthProvider.NAVER_NO_ID)
        for (subject in subjects) {
            val started = flow.start("naver")
            val code = "code-${UUID.randomUUID()}"
            provider.grant("naver", code, Profile(subject, "naver-${UUID.randomUUID()}@example.com", "네이버"), started.nonce)

            val callback = flow.callback(started, code)

            assertThat(callback.response.getHeader("Location")).isEqualTo("http://$FRONTEND_HOST/auth/oauth/callback?error=OAUTH_FAILED")
            assertThat(jdbc.queryForObject("select count(*) from social_accounts where subject = ?", Int::class.java, subject)).isZero()
        }
    }

    @Test
    fun `인가 요청 없이 끝난 소셜 로그인이나 소셜 로그인이 아닌 인증·실패는 OAUTH_FAILED다`() {
        val success = MockHttpServletResponse()
        val failure = MockHttpServletResponse()

        successHandler.onAuthenticationSuccess(MockHttpServletRequest(), success, TestingAuthenticationToken("user", null))
        failureHandler.onAuthenticationFailure(MockHttpServletRequest(), failure, BadCredentialsException("소셜 로그인이 아니다"))

        assertThat(listOf(success.redirectedUrl, failure.redirectedUrl)).containsOnly("/auth/oauth/callback?error=OAUTH_FAILED")
    }

    @Test
    fun `인가 요청은 state와 그 브라우저의 state 쿠키가 있을 때만 꺼내고, 한 번 꺼내면 없다`() {
        val repository = RedisAuthorizationRequestRepository(redis, Duration.ofMinutes(10))
        val state = "state-${UUID.randomUUID()}"
        val saved =
            OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://accounts.example.com/o/oauth2/auth")
                .clientId(FakeOAuthProvider.GOOGLE_CLIENT_ID)
                .redirectUri("http://localhost/login/oauth2/code/google")
                .state(state)
                .build()
        repository.saveAuthorizationRequest(saved, MockHttpServletRequest(), MockHttpServletResponse())
        fun callback(withState: Boolean = true) =
            MockHttpServletRequest().apply {
                if (withState) setParameter("state", state)
                setCookies(Cookie(RedisAuthorizationRequestRepository.COOKIE, state))
            }

        assertThat(repository.loadAuthorizationRequest(callback(withState = false))).isNull()
        assertThat(repository.removeAuthorizationRequest(callback(withState = false), MockHttpServletResponse())).isNull()
        assertThat(repository.loadAuthorizationRequest(callback())?.state).isEqualTo(state)
        assertThat(repository.removeAuthorizationRequest(callback(), MockHttpServletResponse())?.state).isEqualTo(state)
        assertThat(repository.loadAuthorizationRequest(callback())).isNull()
        assertThat(repository.removeAuthorizationRequest(callback(), MockHttpServletResponse())).isNull()
    }

    @Test
    fun `코드를 받은 회원이 교환 전에 탈퇴했으면 400 OAUTH_CODE_INVALID다`() {
        val binding = flow.newBinding()

        val result = flow.exchange(codes.issue(UUID.randomUUID(), binding), binding)

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("OAUTH_CODE_INVALID")
    }

    @Test
    fun `처음 로그인하는 사이 같은 계정이 먼저 연결되면 그 회원으로, 같은 이메일로 먼저 가입되면 EMAIL_TAKEN이다`() {
        for (linkedFirst in listOf(true, false)) {
            val profile = SocialProfile(OAuthProvider.google, "g-${UUID.randomUUID()}", "race-${UUID.randomUUID()}@example.com", "경합")
            val winner = UUID.randomUUID()
            val executor = Executors.newSingleThreadExecutor()
            val pending =
                TransactionTemplate(transactionManager).execute {
                    jdbc.update("insert into users (id, email, name, version, created_at, updated_at) values (?, ?, '먼저', 0, now(), now())", winner, profile.email)
                    if (linkedFirst) {
                        jdbc.update("insert into social_accounts (provider, subject, user_id, created_at) values ('google', ?, ?, now())", profile.subject, winner)
                    }
                    // 커밋하기 전에 로그인을 시작해, 회원을 넣다가 이메일 유일 인덱스에서 이 트랜잭션을 기다리게 한다.
                    executor.submit(Callable { accounts.findOrCreate(profile) }).also { awaitLockWaiter() }
                }!!

            val result = pending.get(10, TimeUnit.SECONDS)
            executor.shutdown()

            if (linkedFirst) {
                assertThat((result as SocialAccounts.Result.SignedIn).user.id).isEqualTo(winner)
            } else {
                assertThat(result).isEqualTo(SocialAccounts.Result.EmailTaken)
            }
        }
    }

    @Test
    fun `동의 화면에서 취소하면 OAUTH_CANCELLED다`() {
        val started = flow.start("google")

        val callback = flow.callback("google", mapOf("error" to "access_denied", "state" to started.state), started.stateCookie)

        assertThat(callback).hasStatus(HttpStatus.FOUND)
        assertThat(callback.response.getHeader("Location")).isEqualTo("http://$FRONTEND_HOST/auth/oauth/callback?error=OAUTH_CANCELLED")
    }

    @Test
    fun `로그인을 시작하지 않은 브라우저의 콜백, 이미 쓴 state, 제공자가 거절한 코드는 OAUTH_FAILED다`() {
        val started = flow.start("google")
        provider.grant("google", "no-cookie", Profile("g-${UUID.randomUUID()}", "x-${UUID.randomUUID()}@example.com", "x"), started.nonce)
        val failed = "http://$FRONTEND_HOST/auth/oauth/callback?error=OAUTH_FAILED"

        assertThat(flow.callback(started, "no-cookie", cookie = null).response.getHeader("Location")).isEqualTo(failed)
        assertThat(provider.tokenRequestsFor("no-cookie")).isEmpty()

        val unknownCode = flow.callback(started, "unknown-code")
        assertThat(unknownCode.response.getHeader("Location")).isEqualTo(failed)

        assertThat(flow.callback(started, "no-cookie").response.getHeader("Location")).isEqualTo(failed)
        assertThat(provider.tokenRequestsFor("no-cookie")).isEmpty()
    }

    @Test
    fun `네이버가 토큰 오류를 200으로 줘도 OAUTH_FAILED다`() {
        val result = flow.callback(flow.start("naver"), "unknown-code")

        assertThat(result.response.getHeader("Location")).isEqualTo("http://$FRONTEND_HOST/auth/oauth/callback?error=OAUTH_FAILED")
        assertThat(provider.tokenRequestsFor("unknown-code")).isNotEmpty()
    }

    @Test
    fun `Apple의 form POST 콜백은 CSRF 토큰 없이 받고, state가 틀리면 OAUTH_FAILED다`() {
        val callback = flow.callback("apple", mapOf("code" to "not-a-real-code", "state" to "not-a-real-state"), cookie = null)

        assertThat(callback).hasStatus(HttpStatus.FOUND)
        assertThat(callback.response.getHeader("Location")).isEqualTo("http://$FRONTEND_HOST/auth/oauth/callback?error=OAUTH_FAILED")
    }

    @Test
    fun `시작할 때 binding이 없거나 형식이 틀리면 400 VALIDATION_FAILED, 없는 제공자는 404다`() {
        for (uri in listOf("/oauth2/authorization/google", "/oauth2/authorization/google?binding=short", "/oauth2/authorization/google?binding=${"*".repeat(43)}")) {
            val result = mvc.get().uri(uri).exchange()

            assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
            assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("binding")
            assertThat(result.response.getHeaders("Set-Cookie")).noneMatch { it.startsWith("OAUTH2_STATE=") }
        }

        val unknown = mvc.get().uri("/oauth2/authorization/kakao?binding=${flow.newBinding()}").exchange()
        assertThat(unknown).hasStatus(HttpStatus.NOT_FOUND)
        assertThat(unknown).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND")
    }

    @Test
    fun `다른 브라우저(binding)의 코드는 400 OAUTH_CODE_INVALID이고, 그 코드는 버려져 맞는 binding으로도 쓸 수 없다`() {
        val binding = flow.newBinding()
        val code = flow.loginCode("google", Profile("g-${UUID.randomUUID()}", "csrf-${UUID.randomUUID()}@example.com", "공격자"), binding)

        val attacked = flow.exchange(code, flow.newBinding())

        assertThat(attacked).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(attacked).bodyJson().extractingPath("$.code").isEqualTo("OAUTH_CODE_INVALID")
        assertThat(attacked.response.cookies.map { it.name }).doesNotContain("SESSION")
        assertThat(flow.exchange(code, binding)).hasStatus(HttpStatus.BAD_REQUEST)
    }

    @Test
    fun `코드는 한 번만 쓸 수 있고 60초 뒤 만료되며, 모르는 코드도 같은 400이다`() {
        val binding = flow.newBinding()
        val code = flow.loginCode("google", Profile("g-${UUID.randomUUID()}", "once-${UUID.randomUUID()}@example.com", "한 번"), binding)
        assertThat(redis.getExpire(codeKey(code))).isBetween(1L, 60L)

        assertThat(flow.exchange(code, binding)).hasStatus(HttpStatus.OK)
        val reused = flow.exchange(code, binding)
        val unknown = flow.exchange("not-a-real-code", binding)

        for (result in listOf(reused, unknown)) {
            assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("OAUTH_CODE_INVALID")
        }
    }

    @Test
    fun `같은 코드로 동시에 교환해도 하나만 로그인된다`() {
        val binding = flow.newBinding()
        val code = flow.loginCode("google", Profile("g-${UUID.randomUUID()}", "race-${UUID.randomUUID()}@example.com", "동시"), binding)

        val statuses = Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            List(4) { executor.submit(Callable { flow.exchange(code, binding).response.status }) }.map { it.get() }
        }

        assertThat(statuses.count { it == 200 }).isEqualTo(1)
        assertThat(statuses.count { it == 400 }).isEqualTo(3)
    }

    @Test
    fun `코드 교환 본문의 binding이 없거나 형식이 틀리면 400 VALIDATION_FAILED다`() {
        val xsrf = requireNotNull(mvc.get().uri("/api/v1/categories").exchange().response.getCookie("XSRF-TOKEN"))
        for (body in listOf("""{"code":"abc"}""", """{"code":"abc","binding":"short"}""")) {
            val result = mvc.post().uri("/api/v1/auth/oauth/token").contentType(MediaType.APPLICATION_JSON).content(body)
                .cookie(xsrf).header("X-XSRF-TOKEN", xsrf.value).exchange()

            assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
        }
    }

    @Test
    fun `소셜로만 가입한 회원은 비밀번호 로그인을 할 수 없다`() {
        val email = "social-only-${UUID.randomUUID()}@example.com"
        signIn("naver", Profile("n-${UUID.randomUUID()}", email, "소셜"))
        val xsrf = requireNotNull(mvc.get().uri("/api/v1/categories").exchange().response.getCookie("XSRF-TOKEN"))

        val login = mvc.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""{"email":"$email","password":"anything-123"}""")
            .cookie(xsrf).header("X-XSRF-TOKEN", xsrf.value).exchange()

        assertThat(login).hasStatus(HttpStatus.UNAUTHORIZED)
    }

    private fun awaitLockWaiter() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (jdbc.queryForObject("select count(*) from pg_stat_activity where datname = current_database() and wait_event_type = 'Lock'", Int::class.java) == 0) {
            check(System.nanoTime() < deadline) { "no transaction waited for the users email index" }
            Thread.sleep(10)
        }
    }

    private fun signIn(providerId: String, profile: Profile): MvcTestResult {
        val binding = flow.newBinding()
        return flow.exchange(flow.loginCode(providerId, profile, binding), binding).also { assertThat(it).hasStatus(HttpStatus.OK) }
    }

    private fun userIdOf(result: MvcTestResult): UUID = UUID.fromString(JsonPath.read<String>(result.response.contentAsString, "$.user.id"))

    private fun passwordHashOf(email: String): String? = jdbc.queryForObject("select password_hash from users where email = ?", String::class.java, email)

    private fun codeKey(code: String): String =
        "commerce:oauth2:code:" + Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(code.toByteArray()))
}
