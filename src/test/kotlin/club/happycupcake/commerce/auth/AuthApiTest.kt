package club.happycupcake.commerce.auth

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.auth.service.AccountEmails
import club.happycupcake.commerce.auth.service.AuthService
import club.happycupcake.commerce.auth.service.EmailTokenPurpose
import club.happycupcake.commerce.auth.service.EmailTakenException
import com.icegreen.greenmail.util.GreenMail
import jakarta.servlet.http.Cookie
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.session.Session
import org.springframework.session.SessionRepository
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult

/** 회원가입, 로그인, 로그아웃, 내 정보와 세션 수명. 실제 PostgreSQL과 Redis로 돈다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class AuthApiTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val redis: StringRedisTemplate,
    @Autowired private val accountEmails: AccountEmails,
    @Autowired private val mailServer: GreenMail,
    @Autowired sessionRepository: SessionRepository<*>,
) {

    @Suppress("UNCHECKED_CAST")
    private val sessionRepository = sessionRepository as SessionRepository<Session>

    @Test
    fun `가입하면 201과 사용자를 주고 바로 로그인된다`() {
        val email = newEmail()
        val xsrf = xsrfToken()

        val result = post("/api/v1/auth/signup", """{"token":"${signupToken(email)}","password":"password123","name":"홍길동"}""", xsrf)

        assertThat(result).hasStatus(HttpStatus.CREATED)
        assertThat(result).bodyJson().extractingPath("$.user.email").isEqualTo(email)
        assertThat(result).bodyJson().extractingPath("$.user.name").isEqualTo("홍길동")
        assertThat(result.lastCookie("XSRF-TOKEN").value).isNotBlank().isNotEqualTo(xsrf)

        val me = mvc.get().uri("/api/v1/me").cookie(result.lastCookie("SESSION")).exchange()
        assertThat(me).hasStatus(HttpStatus.OK)
        assertThat(me).bodyJson().extractingPath("$.email").isEqualTo(email)
    }

    @Test
    fun `메일로 받은 링크의 토큰으로 가입하고, 회원의 이메일은 메일을 받은 주소다`() {
        val email = newEmail()

        val requested =
            mvc.post().uri("/api/v1/auth/signup/email")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"email":"${email.uppercase()}"}""")
                .cookie(Cookie("XSRF-TOKEN", "token"))
                .header("X-XSRF-TOKEN", "token")
                .header("X-Forwarded-Host", "evil.example.com")
                .exchange()

        assertThat(requested).hasStatus(HttpStatus.ACCEPTED)
        assertThat(userRepository.existsByEmail(email)).isFalse()
        val mail = mailsTo(email).single()
        assertThat(mail.subject).isEqualTo("가입을 계속해 주세요")
        val text = mail.content.toString()
        // 링크의 주소는 요청 헤더로 바꿀 수 없다.
        assertThat(text).contains("http://localhost:3000/signup?token=").doesNotContain("evil.example.com")
        val token = text.substringAfter("?token=").lineSequence().first().trim()

        val signup = post("/api/v1/auth/signup", """{"token":"$token","password":"password123","name":"홍길동"}""", xsrfToken())
        assertThat(signup).hasStatus(HttpStatus.CREATED)
        assertThat(signup).bodyJson().extractingPath("$.user.email").isEqualTo(email)
    }

    @Test
    fun `이미 썼거나, 만료됐거나, 비밀번호 재설정용이거나, 없는 토큰으로 가입하면 400 SIGNUP_TOKEN_INVALID다`() {
        val used = signupToken()
        val expired = accountEmails.issue(EmailTokenPurpose.SIGNUP, newEmail(), Duration.ofNanos(1))
        assertThat(post("/api/v1/auth/signup", """{"token":"$used","password":"password123","name":"홍길동"}""", xsrfToken()))
            .hasStatus(HttpStatus.CREATED)

        for (token in listOf(used, expired, resetToken(newEmail()), UUID.randomUUID().toString(), "")) {
            val result = post("/api/v1/auth/signup", """{"token":"$token","password":"password123","name":"홍길동"}""", xsrfToken())

            assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("SIGNUP_TOKEN_INVALID")
        }
    }

    @Test
    fun `메일의 토큰이 어느 이메일로 간 것인지 알려 주고, 토큰은 그대로 쓸 수 있다`() {
        val email = newEmail()
        val token = signupToken(email.uppercase())
        repeat(2) {
            val read = post("/api/v1/auth/signup/token", """{"token":"$token"}""", xsrfToken())
            assertThat(read).hasStatus(HttpStatus.OK)
            assertThat(read).bodyJson().extractingPath("$.email").isEqualTo(email)
        }
        assertThat(post("/api/v1/auth/signup", """{"token":"$token","password":"password123","name":"홍길동"}""", xsrfToken()))
            .hasStatus(HttpStatus.CREATED)

        val reset = resetToken(email)
        val read = post("/api/v1/auth/password-reset/token", """{"token":"$reset"}""", xsrfToken())
        assertThat(read).hasStatus(HttpStatus.OK)
        assertThat(read).bodyJson().extractingPath("$.email").isEqualTo(email)
        assertThat(resetPassword(reset, "new-password123")).hasStatus(HttpStatus.NO_CONTENT)
    }

    @Test
    fun `이미 썼거나, 만료됐거나, 용도가 다르거나, 없는 토큰의 이메일은 알려 주지 않는다`() {
        val email = newEmail()
        val used = signupToken(email)
        assertThat(post("/api/v1/auth/signup", """{"token":"$used","password":"password123","name":"홍길동"}""", xsrfToken()))
            .hasStatus(HttpStatus.CREATED)
        val expired = { purpose: EmailTokenPurpose -> accountEmails.issue(purpose, email, Duration.ofNanos(1)) }
        val unusable =
            mapOf(
                "signup" to listOf(used, expired(EmailTokenPurpose.SIGNUP), resetToken(email), UUID.randomUUID().toString(), ""),
                "password-reset" to listOf(expired(EmailTokenPurpose.PASSWORD_RESET), signupToken(email), UUID.randomUUID().toString(), ""),
            )

        for ((purpose, tokens) in unusable) for (token in tokens) {
            val read = post("/api/v1/auth/$purpose/token", """{"token":"$token"}""", xsrfToken())

            assertThat(read).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(read).bodyJson().extractingPath("$.code").isEqualTo(if (purpose == "signup") "SIGNUP_TOKEN_INVALID" else "PASSWORD_RESET_TOKEN_INVALID")
        }
    }

    @Test
    fun `비밀번호가 너무 길어 가입하지 못하면 토큰은 남아 다시 쓸 수 있다`() {
        val token = signupToken()
        val signup = { password: String -> post("/api/v1/auth/signup", """{"token":"$token","password":"$password","name":"홍길동"}""", xsrfToken()) }

        assertThat(signup("가".repeat(25))).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(signup("password123")).hasStatus(HttpStatus.CREATED)
    }

    @Test
    fun `같은 이메일로 확인 메일을 네 번 요청하면 429이고 메일은 세 통만 간다`() {
        val email = newEmail()
        val request = { address: String -> post("/api/v1/auth/signup/email", """{"email":"$address"}""", xsrfToken()) }
        repeat(3) { assertThat(request(email)).hasStatus(HttpStatus.ACCEPTED) }

        val limited = request(email.uppercase())

        assertThat(limited).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
        assertThat(limited).bodyJson().extractingPath("$.code").isEqualTo("TOO_MANY_REQUESTS")
        assertThat(limited.response.getHeader("Retry-After")!!.toInt()).isBetween(1, 200)
        assertThat(mailsTo(email)).hasSize(3)
        assertThat(request(newEmail())).hasStatus(HttpStatus.ACCEPTED)
    }

    @Test
    fun `가입 직후 응답에 온 XSRF-TOKEN으로 바로 상태를 바꾸는 요청을 보낼 수 있다`() {
        val signup = post("/api/v1/auth/signup", """{"token":"${signupToken()}","password":"password123","name":"홍길동"}""", xsrfToken())

        val logout = post("/api/v1/auth/logout", "", signup.lastCookie("XSRF-TOKEN").value, signup.lastCookie("SESSION"))

        assertThat(logout).hasStatus(HttpStatus.NO_CONTENT)
    }

    @Test
    fun `가입한 이메일로 확인 메일을 요청해도 응답은 새 이메일과 같고, 가입했다는 사실은 메일로만 알린다`() {
        val email = newEmail()
        saveMember(email, "password123")
        val request = { address: String -> post("/api/v1/auth/signup/email", """{"email":"$address"}""", xsrfToken()) }

        val taken = request(email.uppercase())
        val new = request(newEmail())

        for (result in listOf(taken, new)) {
            assertThat(result).hasStatus(HttpStatus.ACCEPTED)
            assertThat(result).body().isEmpty()
        }
        val mail = mailsTo(email).single()
        assertThat(mail.subject).isEqualTo("이미 가입한 이메일입니다")
        assertThat(mail.content.toString()).contains("http://localhost:3000/login").doesNotContain("token=")
    }

    @Test
    fun `확인 메일을 받은 뒤 같은 이메일로 먼저 가입했으면 409 EMAIL_TAKEN이다`() {
        val email = newEmail()
        saveMember(email, "password123")

        val result = post("/api/v1/auth/signup", """{"token":"${signupToken(email)}","password":"password123","name":"홍길동"}""", xsrfToken())

        assertThat(result).hasStatus(HttpStatus.CONFLICT)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("EMAIL_TAKEN")
    }

    @Test
    fun `재설정 메일의 링크로 비밀번호를 바꾸면 기존 세션이 끝나고 새 비밀번호로만 로그인된다`() {
        val email = newEmail()
        saveMember(email, "password123")
        val session = login(email, "password123", xsrfToken()).lastCookie("SESSION")
        assertThat(post("/api/v1/auth/password-reset/email", """{"email":"${email.uppercase()}"}""", xsrfToken())).hasStatus(HttpStatus.ACCEPTED)
        val text = mailsTo(email).single().content.toString()
        assertThat(text).contains("http://localhost:3000/password-reset?token=")
        val token = text.substringAfter("?token=").lineSequence().first().trim()

        val reset = resetPassword(token, "new-password123")

        assertThat(reset).hasStatus(HttpStatus.NO_CONTENT)
        assertThat(reset).cookies().doesNotContainCookie("SESSION")
        assertThat(mvc.get().uri("/api/v1/me").cookie(session).exchange()).hasStatus(HttpStatus.UNAUTHORIZED)
        assertThat(login(email, "password123", xsrfToken())).hasStatus(HttpStatus.UNAUTHORIZED)
        assertThat(login(email, "new-password123", xsrfToken())).hasStatus2xxSuccessful()
    }

    @Test
    fun `이미 썼거나, 만료됐거나, 가입용이거나, 없는 토큰으로는 비밀번호를 바꿀 수 없고 400 PASSWORD_RESET_TOKEN_INVALID다`() {
        val email = newEmail()
        saveMember(email, "password123")
        val used = resetToken(email)
        assertThat(resetPassword(used, "password123")).hasStatus(HttpStatus.NO_CONTENT)
        val expired = accountEmails.issue(EmailTokenPurpose.PASSWORD_RESET, email, Duration.ofNanos(1))

        for (token in listOf(used, expired, signupToken(email), UUID.randomUUID().toString(), "")) {
            val result = resetPassword(token, "new-password123")

            assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("PASSWORD_RESET_TOKEN_INVALID")
        }
        assertThat(login(email, "password123", xsrfToken())).hasStatus2xxSuccessful()
    }

    @Test
    fun `가입하지 않은 이메일과 소셜 회원에게는 응답은 같게 하고 링크 대신 안내를 메일로 보낸다`() {
        val unknown = newEmail()
        val social = newEmail()
        userRepository.saveAndFlush(User(email = social, name = "소셜"))

        for ((email, subject) in listOf(unknown to "가입하지 않은 이메일입니다", social to "소셜 로그인으로 가입한 계정입니다")) {
            val result = post("/api/v1/auth/password-reset/email", """{"email":"$email"}""", xsrfToken())

            assertThat(result).hasStatus(HttpStatus.ACCEPTED)
            assertThat(result).body().isEmpty()
            val mail = mailsTo(email).single()
            assertThat(mail.subject).isEqualTo(subject)
            assertThat(mail.content.toString()).doesNotContain("token=")
        }
    }

    @Test
    fun `재설정 메일을 받은 뒤 탈퇴했거나 소셜 로그인으로 다시 가입했으면 비밀번호를 정할 수 없다`() {
        val withdrawn = newEmail()
        val social = newEmail()
        userRepository.saveAndFlush(User(email = social, name = "소셜"))

        for (email in listOf(withdrawn, social)) {
            assertThat(resetPassword(resetToken(email), "new-password123")).hasStatus(HttpStatus.BAD_REQUEST)
        }
        assertThat(userRepository.findByEmail(social)!!.passwordHash).isNull()
    }

    @Test
    fun `새 비밀번호가 너무 길어 바꾸지 못하면 토큰은 남아 다시 쓸 수 있다`() {
        val email = newEmail()
        saveMember(email, "password123")
        val token = resetToken(email)

        val tooLong = resetPassword(token, "가".repeat(25))

        assertThat(tooLong).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(tooLong).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
        assertThat(resetPassword(token, "new-password123")).hasStatus(HttpStatus.NO_CONTENT)
    }

    @Test
    fun `재설정 메일은 가입 확인 메일과 따로 세어 네 번째에 429다`() {
        val email = newEmail()
        val request = { uri: String -> post("/api/v1/auth/$uri", """{"email":"$email"}""", xsrfToken()) }
        repeat(3) { assertThat(request("password-reset/email")).hasStatus(HttpStatus.ACCEPTED) }

        assertThat(request("password-reset/email")).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
        assertThat(request("signup/email")).hasStatus(HttpStatus.ACCEPTED)
    }

    @Test
    fun `먼저 확인한 뒤 다른 요청이 같은 이메일로 가입해도 유일 인덱스 위반이 409 EMAIL_TAKEN이 된다`() {
        val email = newEmail()
        // 중복 확인(existsByEmail)을 통과한 직후 다른 요청이 같은 이메일을 저장한 상황을 만든다.
        val raceRepository =
            object : UserRepository by userRepository {
                override fun existsByEmail(email: String): Boolean = false.also { saveMember(email, "password123") }
            }
        val authService = AuthService(raceRepository, accountEmails, passwordEncoder, Clock.systemUTC())

        assertThatThrownBy { authService.signup(token = signupToken(email), password = "password123", name = "홍길동") }
            .isInstanceOf(EmailTakenException::class.java)
    }

    @Test
    fun `72바이트를 넘는 비밀번호는 500이 아니라 400 VALIDATION_FAILED다`() {
        val password = "가".repeat(25) // 75바이트, 계약의 64자 제한 안

        val result = post("/api/v1/auth/signup", """{"token":"${signupToken()}","password":"$password","name":"홍길동"}""", xsrfToken())

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
        assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("password")
    }

    @Test
    fun `빈 이메일로는 가입도 로그인도 할 수 없다`() {
        val signup = post("/api/v1/auth/signup/email", """{"email":""}""", xsrfToken())
        val login = login("", "password123", xsrfToken())

        for (result in listOf(signup, login)) {
            assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
            assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("email")
        }
        assertThat(signup).bodyJson().extractingPath("$.errors[0].message").isEqualTo("길이는 1에서 254 사이여야 합니다.")
        assertThat(login).bodyJson().extractingPath("$.errors[0].message").isEqualTo("길이는 1 이상이어야 합니다.")
    }

    @Test
    fun `공백만 있는 이름은 400 VALIDATION_FAILED이고 메시지에 정규식이 없다`() {
        for (name in listOf("   ", "\\t\\r\\n ")) {
            val result = post("/api/v1/auth/signup", """{"token":"${signupToken()}","password":"password123","name":"$name"}""", xsrfToken())

            assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("name")
            assertThat(result).bodyJson().extractingPath("$.errors[0].message").isEqualTo("형식이 올바르지 않습니다.")
        }
        assertThat(post("/api/v1/auth/signup", """{"token":"${signupToken()}","password":"password123","name":" 홍길동 "}""", xsrfToken()))
            .hasStatus(HttpStatus.CREATED)
    }

    @Test
    fun `로그인하면 세션 id가 바뀌고 로그인 전 세션은 사라진다`() {
        val email = newEmail()
        saveMember(email, "password123")
        val before = sessionRepository.createSession().also { sessionRepository.save(it) }

        val result = login(email, "password123", xsrfToken(), sessionCookie(before.id))

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.user.email").isEqualTo(email)
        val after = sessionId(result.lastCookie("SESSION"))
        assertThat(after).isNotEqualTo(before.id)
        assertThat(sessionRepository.findById(before.id)).isNull()
        assertThat(sessionRepository.findById(after)).isNotNull()
    }

    @Test
    fun `틀린 비밀번호와 없는 이메일은 같은 401 INVALID_CREDENTIALS다`() {
        val email = newEmail()
        saveMember(email, "password123")

        val wrongPassword = login(email, "wrong-password", xsrfToken())
        val unknownEmail = login(newEmail(), "password123", xsrfToken())

        for (result in listOf(wrongPassword, unknownEmail)) {
            assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("INVALID_CREDENTIALS")
            assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("이메일 또는 비밀번호가 맞지 않습니다.")
        }
    }

    @Test
    fun `로그인도 CSRF 토큰이 없으면 403 FORBIDDEN이다`() {
        val email = newEmail()
        saveMember(email, "password123")

        val result =
            mvc.post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"email":"$email","password":"password123"}""")
                .exchange()

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("FORBIDDEN")
    }

    @Test
    fun `로그아웃하면 204이고 그 세션으로는 401이다`() {
        val email = newEmail()
        saveMember(email, "password123")
        val login = login(email, "password123", xsrfToken())
        val session = login.lastCookie("SESSION")

        val logout = post("/api/v1/auth/logout", "", login.lastCookie("XSRF-TOKEN").value, session)

        assertThat(logout).hasStatus(HttpStatus.NO_CONTENT)
        assertThat(logout.lastCookie("XSRF-TOKEN").maxAge).isZero()
        assertThat(logout.lastCookie("SESSION").maxAge).isZero()
        assertThat(sessionRepository.findById(sessionId(session))).isNull()
        assertThat(mvc.get().uri("/api/v1/me").cookie(session).exchange()).hasStatus(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `이미 끝난 세션이나 세션 없이 로그아웃해도 204이고 SESSION 쿠키를 지운다`() {
        // 세션이 Redis에서 만료돼도 브라우저에는 SESSION 쿠키가 남는다. 지우지 않으면 화면은 계속 로그인 상태로 보인다.
        val expired = Cookie("SESSION", Base64.getEncoder().encodeToString(UUID.randomUUID().toString().toByteArray()))

        for (session in listOf(expired, null)) {
            val logout = post("/api/v1/auth/logout", "", xsrfToken(), session)

            assertThat(logout).hasStatus(HttpStatus.NO_CONTENT)
            assertThat(logout.lastCookie("SESSION").maxAge).isZero()
            assertThat(logout.lastCookie("XSRF-TOKEN").maxAge).isZero()
        }
    }

    @Test
    fun `다른 곳에서 비밀번호를 바꾸면 기존 세션은 401이 되고 Redis에서도 지워진다`() {
        val email = newEmail()
        val member = saveMember(email, "password123")
        val session = login(email, "password123", xsrfToken()).lastCookie("SESSION")
        assertThat(mvc.get().uri("/api/v1/me").cookie(session).exchange()).hasStatus(HttpStatus.OK)

        member.changePassword(requireNotNull(passwordEncoder.encode("new-password")), Instant.now())
        userRepository.saveAndFlush(member)

        val me = mvc.get().uri("/api/v1/me").cookie(session).exchange()
        assertThat(me).hasStatus(HttpStatus.UNAUTHORIZED)
        assertThat(me).bodyJson().extractingPath("$.code").isEqualTo("UNAUTHORIZED")
        assertThat(sessionRepository.findById(sessionId(session))).isNull()
    }

    @Test
    fun `탈퇴하면 기존 세션은 401이 된다`() {
        val email = newEmail()
        val member = saveMember(email, "password123")
        val session = login(email, "password123", xsrfToken()).lastCookie("SESSION")

        userRepository.delete(member)

        assertThat(mvc.get().uri("/api/v1/me").cookie(session).exchange()).hasStatus(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `세션의 인증 정보는 비밀번호 해시 없이 JSON으로 저장된다`() {
        val email = newEmail()
        saveMember(email, "password123")
        val session = login(email, "password123", xsrfToken()).lastCookie("SESSION")

        val stored =
            redis.opsForHash<String, String>()
                .get("commerce:session:sessions:${sessionId(session)}", "sessionAttr:SPRING_SECURITY_CONTEXT")

        assertThat(stored).isNotNull()
        assertThat(stored).startsWith("{").contains("\"@class\"", "UserPrincipal", email, "FACTOR_PASSWORD")
        assertThat(stored).doesNotContain("passwordHash", "\$2a\$")
    }

    private fun newEmail() = "member-${UUID.randomUUID()}@example.com"

    /** 메일로 보내는 것과 같은 토큰 */
    private fun signupToken(email: String = newEmail()): String = accountEmails.issue(EmailTokenPurpose.SIGNUP, email)

    private fun resetToken(email: String): String = accountEmails.issue(EmailTokenPurpose.PASSWORD_RESET, email)

    private fun resetPassword(token: String, password: String) =
        post("/api/v1/auth/password-reset", """{"token":"$token","password":"$password"}""", xsrfToken())

    private fun mailsTo(email: String) = mailServer.receivedMessages.filter { it.allRecipients.single().toString().equals(email, ignoreCase = true) }

    private fun saveMember(email: String, password: String): User =
        userRepository.saveAndFlush(
            User(email = email, name = "회원").apply {
                changePassword(requireNotNull(passwordEncoder.encode(password)), Instant.now())
            },
        )

    /** 아무 GET이나 하면 `XSRF-TOKEN` 쿠키가 온다. */
    private fun xsrfToken(): String = mvc.get().uri("/api/v1/categories").exchange().lastCookie("XSRF-TOKEN").value

    private fun login(email: String, password: String, xsrf: String, session: Cookie? = null) =
        post("/api/v1/auth/login", """{"email":"$email","password":"$password"}""", xsrf, session)

    private fun post(uri: String, json: String, xsrf: String, session: Cookie? = null): MvcTestResult {
        val cookies = listOfNotNull(Cookie("XSRF-TOKEN", xsrf), session).toTypedArray()
        return mvc.post().uri(uri)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json)
            .header("X-XSRF-TOKEN", xsrf)
            .cookie(*cookies)
            .exchange()
    }

    /** 같은 이름의 쿠키가 여러 번 오면(지우고 새로 쓰기) 브라우저처럼 마지막 값을 쓴다. */
    private fun MvcTestResult.lastCookie(name: String): Cookie =
        requireNotNull(response.cookies.lastOrNull { it.name == name }) { "$name 쿠키가 없다" }

    /** Spring Session은 쿠키 값에 세션 id를 base64로 넣는다. */
    private fun sessionId(cookie: Cookie) = String(Base64.getDecoder().decode(cookie.value))

    private fun sessionCookie(sessionId: String) = Cookie("SESSION", Base64.getEncoder().encodeToString(sessionId.toByteArray()))
}
