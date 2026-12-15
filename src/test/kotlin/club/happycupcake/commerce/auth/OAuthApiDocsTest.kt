package club.happycupcake.commerce.auth

import club.happycupcake.commerce.auth.controller.dto.request.OAuthTokenRequest
import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.auth.oauth.OAuthLoginCodes
import club.happycupcake.commerce.docs.ApiDocs.document
import club.happycupcake.commerce.docs.ApiDocs.problemFields
import club.happycupcake.commerce.docs.ApiDocs.validationProblemFields
import club.happycupcake.commerce.docs.ApiDocs.xsrfHeader
import club.happycupcake.commerce.docs.ApiDocsTest
import com.epages.restdocs.apispec.ConstrainedFields
import com.epages.restdocs.apispec.ResourceDocumentation.headerWithName
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.ResourceSnippetParametersBuilder
import com.epages.restdocs.apispec.Schema.Companion.schema
import com.epages.restdocs.apispec.SimpleType
import jakarta.servlet.http.Cookie
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult

/**
 * 소셜 로그인 API 문서. 동작(제공자 콜백, binding, 만료, 동시 교환)은 [OAuthLoginTest]가 확인한다.
 * 제공자 콜백은 여기서 부르지 않고, 콜백이 발급하는 1회용 코드를 [OAuthLoginCodes]로 바로 만든다.
 */
@ApiDocsTest
class OAuthApiDocsTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val codes: OAuthLoginCodes,
) {

    @Test
    fun startOAuthLogin() {
        val result = mvc.perform(
            get("/oauth2/authorization/{provider}", "google")
                .param("binding", newBinding())
                .header("X-Forwarded-Host", FRONTEND_HOST)
                .header("X-Forwarded-Proto", "https"),
        )

        assertThat(result).hasStatus(HttpStatus.FOUND)
        assertThat(result.response.getHeader("Location")).contains("redirect_uri=https://$FRONTEND_HOST/login/oauth2/code/google")
        assertThat(result).apply(
            document(
                "startOAuthLogin",
                startOAuthLoginDocs()
                    .requestHeaders(*forwardedHeaders())
                    .responseHeaders(
                        headerWithName("Location").description("제공자 동의 화면 URL. state와 redirect_uri가 들어 있고 binding은 들어 있지 않다"),
                        headerWithName("Set-Cookie").description(
                            "`OAUTH2_STATE` 쿠키(HttpOnly, Path=/login/oauth2/code). 콜백의 state와 같아야 로그인을 마칠 수 있다. " +
                                "https에서는 Apple의 cross-site form POST에도 실리게 `SameSite=None; Secure`다",
                        ),
                    )
                    .build(),
            ),
        )
    }

    @Test
    fun `startOAuthLogin - binding 오류`() {
        val result = mvc.perform(get("/oauth2/authorization/{provider}", "google").param("binding", "short"))

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).apply(
            document(
                "startOAuthLogin-invalid",
                startOAuthLoginDocs()
                    .responseSchema(schema("Problem"))
                    .responseFields(*validationProblemFields())
                    .build(),
            ),
        )
    }

    @Test
    fun exchangeOAuthCode() {
        val binding = newBinding()
        val code = codes.issue(requireNotNull(socialMember().id), binding)

        val result = exchange(code, binding)

        assertThat(result).hasStatus(HttpStatus.OK).apply(document("exchangeOAuthCode", exchangeOAuthCode(*authResponseFields())))
        assertThat(result.response.cookies.map { it.name }).contains("SESSION", "XSRF-TOKEN")
    }

    @Test
    fun `exchangeOAuthCode - 쓸 수 없는 코드`() {
        val result = exchange("already-used-or-expired", newBinding())

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("OAUTH_CODE_INVALID")
        assertThat(result).apply(document("exchangeOAuthCode-code-invalid", exchangeOAuthCode(*problemFields())))
    }

    @Test
    fun `exchangeOAuthCode - 입력 오류`() {
        val result = exchange("", "short")

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
        assertThat(result).apply(document("exchangeOAuthCode-invalid", exchangeOAuthCode(*validationProblemFields())))
    }

    private fun startOAuthLoginDocs(): ResourceSnippetParametersBuilder =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("소셜 로그인 시작 (브라우저 이동)")
            .description(
                "JSON API가 아니라 브라우저가 이동하는 주소다. Next.js가 프론트엔드 도메인의 같은 경로를 백엔드로 프록시한다. " +
                    "state를 만들고 제공자 동의 화면으로 302 리다이렉트한다. redirect_uri는 `{프론트엔드 origin}/login/oauth2/code/{provider}`다. " +
                    "binding이 없거나 형식이 틀리면 400 `VALIDATION_FAILED`, 없는 제공자면 404 `NOT_FOUND`다.",
            )
            .pathParameters(parameterWithName("provider").type(SimpleType.STRING).description("`google`, `apple`, `naver`"))
            .queryParameters(
                parameterWithName("binding").type(SimpleType.STRING).description(
                    "Next.js가 만든 난수(base64url, 43자). 같은 값을 httpOnly 쿠키에도 둔다. " +
                        "백엔드는 이 값을 1회용 코드에 묶고 제공자에는 보내지 않는다. login CSRF를 막는다",
                ),
            )

    /** Next.js 프록시가 보내는 헤더. 백엔드는 이 값으로 프론트엔드 origin을 안다. */
    private fun forwardedHeaders() =
        arrayOf(
            headerWithName("X-Forwarded-Host").description("프론트엔드 host. redirect_uri와 콜백 뒤 Location의 origin이 된다").optional(),
            headerWithName("X-Forwarded-Proto").description("`https`면 redirect_uri가 https다").optional(),
        )

    private fun exchangeOAuthCode(vararg responseFields: FieldDescriptor): ResourceSnippetParameters {
        val fields = ConstrainedFields(OAuthTokenRequest::class.java)
        return ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("소셜 로그인 1회용 코드로 로그인")
            .description(
                "Next.js 서버가 콜백에서 받은 1회용 코드로 로그인 세션을 만든다. 성공하면 새 `SESSION`과 `XSRF-TOKEN` 쿠키가 온다. 처음 로그인한 회원도 200이다. " +
                    "코드는 60초 안에 한 번만 쓸 수 있다. 이미 썼거나, 만료되었거나, 모르는 코드이거나, binding이 발급 때와 다르면 400 `OAUTH_CODE_INVALID`이고 그 코드는 버린다.",
            )
            .requestHeaders(xsrfHeader())
            .requestSchema(schema("OAuthTokenRequest"))
            .requestFields(
                fields.withPath("code").type(JsonFieldType.STRING).description("콜백 뒤 `/auth/oauth/callback?code=`의 1회용 코드"),
                fields.withPath("binding").type(JsonFieldType.STRING).description("startOAuthLogin에 보낸 binding. Next.js가 쿠키에서 읽어 보낸다"),
            )
            .responseSchema(schema(if (responseFields.size == authResponseFields().size) "AuthResponse" else "Problem"))
            .responseFields(*responseFields)
            .build()
    }

    private fun authResponseFields(): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath("user.id").type(JsonFieldType.NUMBER).description("사용자 id"),
            fieldWithPath("user.email").type(JsonFieldType.STRING).description("이메일 (소문자)"),
            fieldWithPath("user.name").type(JsonFieldType.STRING).description("이름"),
        )

    /** 소셜로만 가입한 회원. 비밀번호가 없다. */
    private fun socialMember(): User = userRepository.saveAndFlush(User(email = "social-${UUID.randomUUID()}@example.com", name = "소셜 회원"))

    private fun newBinding(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))

    private fun exchange(code: String, binding: String): MvcTestResult {
        val xsrf = mvc.get().uri("/api/v1/categories").exchange().response.cookies.last { it.name == "XSRF-TOKEN" }.value
        return mvc.post().uri("/api/v1/auth/oauth/token")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"code":"$code","binding":"$binding"}""")
            .header("X-XSRF-TOKEN", xsrf)
            .cookie(Cookie("XSRF-TOKEN", xsrf))
            .exchange()
    }

    private companion object {
        const val TAG = "인증"
        const val FRONTEND_HOST = "localhost:3000"
    }
}
