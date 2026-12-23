package club.happycupcake.commerce.auth

import club.happycupcake.commerce.auth.controller.dto.request.LoginRequest
import club.happycupcake.commerce.auth.controller.dto.request.SignupEmailRequest
import club.happycupcake.commerce.auth.controller.dto.request.SignupRequest
import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.docs.ApiDocs.document
import club.happycupcake.commerce.docs.ApiDocs.idField
import club.happycupcake.commerce.docs.ApiDocs.problemFields
import club.happycupcake.commerce.docs.ApiDocs.validationProblemFields
import club.happycupcake.commerce.docs.ApiDocs.xsrfHeader
import club.happycupcake.commerce.docs.ApiDocsTest
import com.epages.restdocs.apispec.ConstrainedFields
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.ResourceSnippetParametersBuilder
import com.epages.restdocs.apispec.Schema.Companion.schema
import jakarta.servlet.http.Cookie
import java.time.Instant
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.security.authentication.ott.GenerateOneTimeTokenRequest
import org.springframework.security.authentication.ott.OneTimeTokenService
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult

/** 인증 API 문서. 동작 자체는 [AuthApiTest]가 확인한다. */
@ApiDocsTest
class AuthApiDocsTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val oneTimeTokens: OneTimeTokenService,
) {

    @Test
    fun requestSignupEmail() {
        val result = post("/api/v1/auth/signup/email", """{"email":"${newEmail()}"}""")

        assertThat(result).hasStatus(HttpStatus.ACCEPTED).apply(document("requestSignupEmail", signupEmail().build()))
    }

    @Test
    fun `requestSignupEmail - 가입한 이메일`() {
        val email = newEmail()
        saveMember(email)

        val result = post("/api/v1/auth/signup/email", """{"email":"$email"}""")

        assertThat(result).hasStatus(HttpStatus.CONFLICT).apply(document("requestSignupEmail-email-taken", signupEmailProblem()))
    }

    @Test
    fun `requestSignupEmail - 너무 많은 요청`() {
        val email = newEmail()
        repeat(3) { post("/api/v1/auth/signup/email", """{"email":"$email"}""") }

        val result = post("/api/v1/auth/signup/email", """{"email":"$email"}""")

        assertThat(result).hasStatus(HttpStatus.TOO_MANY_REQUESTS).apply(document("requestSignupEmail-too-many", signupEmailProblem()))
    }

    @Test
    fun signup() {
        val result = post("/api/v1/auth/signup", """{"token":"${signupToken()}","password":"password123","name":"홍길동"}""")

        assertThat(result).hasStatus(HttpStatus.CREATED).apply(document("signup", signup(HttpStatus.CREATED, *authResponseFields())))
    }

    @Test
    fun `signup - 입력 오류`() {
        val result = post("/api/v1/auth/signup", """{"token":"${signupToken()}","password":"short","name":""}""")

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).apply(document("signup-invalid", signup(HttpStatus.BAD_REQUEST, *validationProblemFields())))
    }

    @Test
    fun `signup - 가입한 이메일`() {
        val email = newEmail()
        saveMember(email)

        val result = post("/api/v1/auth/signup", """{"token":"${signupToken(email)}","password":"password123","name":"홍길동"}""")

        assertThat(result).hasStatus(HttpStatus.CONFLICT).apply(document("signup-email-taken", signup(HttpStatus.CONFLICT, *problemFields())))
    }

    @Test
    fun `signup - CSRF 토큰 불일치`() {
        val result = mvc.post().uri("/api/v1/auth/signup")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"token":"${signupToken()}","password":"password123","name":"홍길동"}""")
            .header("X-XSRF-TOKEN", "token-without-cookie")
            .exchange()

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN).apply(document("signup-forbidden", signup(HttpStatus.FORBIDDEN, *problemFields())))
    }

    @Test
    fun login() {
        val email = newEmail()
        saveMember(email)

        val result = post("/api/v1/auth/login", """{"email":"$email","password":"password123"}""")

        assertThat(result).hasStatus(HttpStatus.OK).apply(document("login", login(*authResponseFields())))
    }

    @Test
    fun `login - 틀린 비밀번호`() {
        val email = newEmail()
        saveMember(email)

        val result = post("/api/v1/auth/login", """{"email":"$email","password":"wrong-password"}""")

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED).apply(document("login-invalid-credentials", login(*problemFields())))
    }

    @Test
    fun logout() {
        val email = newEmail()
        saveMember(email)
        val login = post("/api/v1/auth/login", """{"email":"$email","password":"password123"}""")

        val result = post("/api/v1/auth/logout", "", login.lastCookie("XSRF-TOKEN").value, login.lastCookie("SESSION"))

        assertThat(result).hasStatus(HttpStatus.NO_CONTENT).apply(
            document(
                "logout",
                ResourceSnippetParameters.builder()
                    .tag(TAG)
                    .summary("로그아웃")
                    .description("세션을 끝낸다. 응답이 `SESSION`과 `XSRF-TOKEN` 쿠키를 지운다. 로그인하지 않았어도 204다.")
                    .requestHeaders(xsrfHeader())
                    .build(),
            ),
        )
    }

    @Test
    fun me() {
        val email = newEmail()
        saveMember(email)
        val login = post("/api/v1/auth/login", """{"email":"$email","password":"password123"}""")

        val result = mvc.get().uri("/api/v1/me").cookie(login.lastCookie("SESSION")).exchange()

        assertThat(result).hasStatus(HttpStatus.OK).apply(document("getMe", me(HttpStatus.OK, *userFields(""))))
    }

    @Test
    fun `me - 로그인하지 않음`() {
        val result = mvc.get().uri("/api/v1/me").exchange()

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED).apply(document("getMe-unauthorized", me(HttpStatus.UNAUTHORIZED, *problemFields())))
    }

    private fun signup(status: HttpStatus, vararg responseFields: FieldDescriptor): ResourceSnippetParameters {
        val fields = ConstrainedFields(SignupRequest::class.java)
        return ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("회원가입")
            .description("확인 메일의 token으로 가입하고 바로 로그인한다. 응답의 `Set-Cookie`로 `SESSION`과 새 `XSRF-TOKEN`이 온다. 회원의 이메일은 메일을 받은 주소(소문자)다.")
            .requestHeaders(xsrfHeader())
            .requestSchema(schema("SignupRequest"))
            .requestFields(
                fields.withPath("token").type(JsonFieldType.STRING).description("확인 메일 링크의 token. 이미 썼거나 10분이 지났으면 400 `SIGNUP_TOKEN_INVALID`"),
                fields.withPath("password").type(JsonFieldType.STRING).description("비밀번호"),
                fields.withPath("name").type(JsonFieldType.STRING).description("이름"),
            )
            .responseSchema(schema(if (status.is2xxSuccessful) "AuthResponse" else "Problem"))
            .responseFields(*responseFields)
            .build()
    }

    private fun signupEmail(): ResourceSnippetParametersBuilder =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("가입 확인 메일 보내기")
            .description("가입하려는 이메일로 `{프론트엔드 origin}/signup?token=...` 링크를 보낸다. 회원은 아직 만들지 않는다. 메일을 다시 받으려면 다시 부른다.")
            .requestHeaders(xsrfHeader())
            .requestSchema(schema("SignupEmailRequest"))
            .requestFields(
                ConstrainedFields(SignupEmailRequest::class.java).withPath("email").type(JsonFieldType.STRING)
                    .description("이메일. 이미 가입한 이메일이면 409 `EMAIL_TAKEN`, 같은 이메일로 너무 많이 요청하면 429 `TOO_MANY_REQUESTS`"),
            )

    private fun signupEmailProblem(): ResourceSnippetParameters =
        signupEmail().responseSchema(schema("Problem")).responseFields(*problemFields()).build()

    private fun login(vararg responseFields: FieldDescriptor): ResourceSnippetParameters {
        val fields = ConstrainedFields(LoginRequest::class.java)
        return ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("로그인")
            .description(
                "세션 id와 CSRF 토큰을 바꾸고 `SESSION`, `XSRF-TOKEN` 쿠키를 새로 준다. " +
                    "없는 이메일과 틀린 비밀번호는 같은 401 `INVALID_CREDENTIALS`다.",
            )
            .requestHeaders(xsrfHeader())
            .requestSchema(schema("LoginRequest"))
            .requestFields(
                fields.withPath("email").type(JsonFieldType.STRING).description("이메일. 대소문자를 구분하지 않는다"),
                fields.withPath("password").type(JsonFieldType.STRING).description("비밀번호"),
            )
            .responseSchema(schema(if (responseFields.size == authResponseFields().size) "AuthResponse" else "Problem"))
            .responseFields(*responseFields)
            .build()
    }

    private fun me(status: HttpStatus, vararg responseFields: FieldDescriptor): ResourceSnippetParameters =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("내 정보")
            .description("`SESSION` 쿠키의 사용자. 세션이 없거나 끝났으면 401 `UNAUTHORIZED`다.")
            .responseSchema(schema(if (status.is2xxSuccessful) "UserResponse" else "Problem"))
            .responseFields(*responseFields)
            .build()

    private fun authResponseFields(): Array<FieldDescriptor> = userFields("user.")

    private fun userFields(prefix: String): Array<FieldDescriptor> =
        arrayOf(
            idField("${prefix}id", "사용자 id"),
            fieldWithPath("${prefix}email").type(JsonFieldType.STRING).description("이메일 (소문자)"),
            fieldWithPath("${prefix}name").type(JsonFieldType.STRING).description("이름"),
        )

    private fun newEmail() = "member-${UUID.randomUUID()}@example.com"

    /** 메일로 보내는 것과 같은 토큰 */
    private fun signupToken(email: String = newEmail()): String =
        requireNotNull(oneTimeTokens.generate(GenerateOneTimeTokenRequest(email)).tokenValue)

    private fun saveMember(email: String): User =
        userRepository.saveAndFlush(
            User(email = email, name = "회원").apply {
                changePassword(requireNotNull(passwordEncoder.encode("password123")), Instant.now())
            },
        )

    /** 아무 GET이나 하면 `XSRF-TOKEN` 쿠키가 온다. */
    private fun xsrfToken(): String = mvc.get().uri("/api/v1/categories").exchange().lastCookie("XSRF-TOKEN").value

    private fun post(uri: String, json: String, xsrf: String = xsrfToken(), session: Cookie? = null): MvcTestResult {
        val cookies = listOfNotNull(Cookie("XSRF-TOKEN", xsrf), session).toTypedArray()
        return mvc.post().uri(uri)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json)
            .header("X-XSRF-TOKEN", xsrf)
            .cookie(*cookies)
            .exchange()
    }

    private fun MvcTestResult.lastCookie(name: String): Cookie = response.cookies.last { it.name == name }

    private companion object {
        const val TAG = "인증"
    }
}
