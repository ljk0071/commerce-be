package club.happycupcake.commerce.auth

import club.happycupcake.commerce.auth.oauth.SocialProfiles
import club.happycupcake.commerce.support.isWellFormed
import club.happycupcake.commerce.support.text
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 소셜 로그인 이름. 제공자가 어떤 이름을 줘도 계약의 이름 규칙(1~30자, 공백만은 안 됨)에 맞아야 회원을 만들 수 있다. */
class DisplayNamePropertyTest {

    @Test
    fun `이름은 1~30자이고 공백만 있지 않으며 이모지를 반으로 자르지 않는다`() {
        runBlocking {
            checkAll(Arb.text(0..60).orNull(0.2), Arb.string(1..40, Codepoint.alphanumeric())) { name, local ->
                val email = "$local@example.com"

                val displayName = SocialProfiles.displayName(name, email)

                assertThat(displayName.length).isBetween(1, AuthConstraints.SignupRequest.NAME_MAX_LENGTH)
                assertThat(displayName).isNotBlank()
                assertThat(displayName.isWellFormed()).isTrue()
                assertThat(name?.trim()?.ifEmpty { null } ?: local).startsWith(displayName)
            }
        }
    }
}
