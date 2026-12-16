package club.happycupcake.commerce.common.jpa

import java.time.Instant
import java.util.UUID

/**
 * 시각과 id로 정렬한 목록에서 한 행의 위치. 다음 페이지는 이 위치 다음부터 찾는다(keyset 페이지).
 * 같은 시각의 행은 id로 순서를 정한다. PostgreSQL `uuid`는 바이트 순서로 비교하므로 순서가 결정적이다.
 */
data class Keyset(val at: Instant, val id: UUID) {

    companion object {
        /** 모든 행보다 앞의 위치. 시각은 모두 1970년 뒤이고, nil UUID(모든 비트가 0)는 어떤 id보다 작다. */
        val START = Keyset(Instant.EPOCH, UUID(0, 0))
    }
}
