package club.happycupcake.commerce.auth.security

import com.fasterxml.jackson.annotation.JsonAutoDetect
import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility
import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant
import java.util.UUID
import org.springframework.security.core.CredentialsContainer
import org.springframework.security.core.GrantedAuthority
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.userdetails.UserDetails

/**
 * 로그인한 회원. Spring Security의 `UserDetails` 구현이고, 로그인하면 Redis 세션에 JSON으로 저장된다.
 * 엔티티([club.happycupcake.commerce.auth.domain.User])를 세션에 넣지 않으려고 따로 둔다.
 *
 * - [passwordChangedAt]: 로그인할 때의 회원 값이다. [ActiveUserSecurityContextRepository]가 요청마다 DB 값과 비교해, 그 뒤에 비밀번호가 바뀌었으면 세션을 끝낸다.
 * - [passwordHash]: 비밀번호 검증에만 쓴다. 인증이 끝나면 [eraseCredentials]로 지우고, JSON에는 쓰지 않는다.
 *
 * JSON에는 `@JsonProperty`를 붙인 [id], [email], [passwordChangedAt]만 쓴다. `UserDetails`의 나머지 getter는 값을 계산하므로 저장하지 않는다.
 */
@JsonAutoDetect(
    fieldVisibility = Visibility.NONE,
    getterVisibility = Visibility.NONE,
    isGetterVisibility = Visibility.NONE,
    setterVisibility = Visibility.NONE,
    creatorVisibility = Visibility.NONE,
)
class UserPrincipal
@JsonCreator
constructor(
    @param:JsonProperty("id") @get:JsonProperty("id") val id: UUID,
    @param:JsonProperty("email") @get:JsonProperty("email") val email: String,
    @param:JsonProperty("passwordChangedAt") @get:JsonProperty("passwordChangedAt") val passwordChangedAt: Instant?,
    @param:JsonProperty("passwordHash") private var passwordHash: String?,
) : UserDetails, CredentialsContainer {

    override fun getUsername(): String = email

    override fun getPassword(): String? = passwordHash

    override fun getAuthorities(): Collection<GrantedAuthority> = listOf(SimpleGrantedAuthority(ROLE_USER))

    override fun eraseCredentials() {
        passwordHash = null
    }

    companion object {
        private const val serialVersionUID: Long = 1L
        const val ROLE_USER = "ROLE_USER"
    }
}
