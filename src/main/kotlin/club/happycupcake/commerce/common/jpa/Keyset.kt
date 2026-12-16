package club.happycupcake.commerce.common.jpa

import java.time.Instant

/**
 * 시각과 id로 정렬한 목록에서 한 행의 위치. 다음 페이지는 이 위치 다음부터 찾는다(keyset 페이지).
 * 같은 시각의 행은 id로 순서를 정한다.
 */
data class Keyset(val at: Instant, val id: Long) {

    companion object {
        /** 모든 행보다 앞의 위치. 시각은 모두 1970년 뒤다. */
        val START = Keyset(Instant.EPOCH, 0)
    }
}
