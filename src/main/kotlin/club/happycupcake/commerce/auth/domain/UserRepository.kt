package club.happycupcake.commerce.auth.domain

import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.repository.history.RevisionRepository

/** 이력 조회의 리비전 번호는 숫자다([club.happycupcake.commerce.common.jpa.Revision]). */
interface UserRepository : JpaRepository<User, UUID>, RevisionRepository<User, UUID, Long> {

    /** [email]은 소문자여야 한다. */
    fun findByEmail(email: String): User?

    /** [email]은 소문자여야 한다. 탈퇴한 회원의 이메일은 세지 않는다. */
    fun existsByEmail(email: String): Boolean
}
