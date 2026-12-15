package club.happycupcake.commerce.auth.domain

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.repository.history.RevisionRepository

interface UserRepository : JpaRepository<User, Long>, RevisionRepository<User, Long, Long> {

    /** [email]은 소문자여야 한다. */
    fun findByEmail(email: String): User?

    /** [email]은 소문자여야 한다. 탈퇴한 회원의 이메일은 세지 않는다. */
    fun existsByEmail(email: String): Boolean
}
