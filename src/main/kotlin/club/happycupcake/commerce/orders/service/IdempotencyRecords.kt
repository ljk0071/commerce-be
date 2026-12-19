package club.happycupcake.commerce.orders.service

import club.happycupcake.commerce.common.InsertIfAbsent
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/** Idempotency-Key로 처리하는 요청. 테이블의 `operation` 값이다. */
enum class IdempotentOperation { CREATE_ORDER, CONFIRM_PAYMENT }

/**
 * `idempotency_record` 테이블(BACKEND_GUIDE "주문 생성과 Idempotency-Key"). 부르는 쪽의 트랜잭션 안에서 쓴다.
 * 그 트랜잭션이 롤백하면 넣은 키 행도 사라져, 같은 키로 다시 보낸 요청을 처음부터 처리한다. 결제 승인은 토스를 부르기 전에 키를 커밋하므로
 * 실패하면 [abandon]으로 지운다.
 */
@Component
class IdempotencyRecords(private val jdbc: JdbcClient, private val jsonMapper: JsonMapper, private val insertIfAbsent: InsertIfAbsent) {

    /** 이미 받은 요청. [orderId]는 그 요청이 만들거나 바꾼 주문이다. 결제 승인이 진행 중이거나 서버가 도중에 멈췄으면 null이다. */
    data class Previous(val operation: IdempotentOperation, val requestHash: String, val orderId: UUID?)

    /**
     * 키를 차지한다. 차지했으면 null이고, 이미 있던 키면 그 기록이다. 같은 키의 다른 트랜잭션이 진행 중이면 그 트랜잭션이 끝날 때까지 기다린다.
     */
    fun claim(userId: UUID, key: UUID, operation: IdempotentOperation, requestHash: String): Previous? {
        val claimed =
            insertIfAbsent {
                jdbc.sql(
                    """
                    insert into idempotency_record (user_id, idempotency_key, operation, request_hash)
                    values (:userId, :key, :operation, :requestHash)
                    """.trimIndent(),
                )
                    .param("userId", userId)
                    .param("key", key)
                    .param("operation", operation.name)
                    .param("requestHash", requestHash)
                    .update()
            }
        if (claimed) return null
        // 격리 수준이 READ COMMITTED라(application.yaml) 방금 커밋된 상대의 행이 보인다.
        return jdbc.sql("select operation, request_hash, order_id from idempotency_record where user_id = :userId and idempotency_key = :key")
            .param("userId", userId)
            .param("key", key)
            .query { rs, _ ->
                Previous(
                    operation = IdempotentOperation.valueOf(rs.getString("operation")),
                    requestHash = rs.getString("request_hash"),
                    orderId = rs.getObject("order_id", UUID::class.java),
                )
            }
            .single()
    }

    /** 키 행에 처리 결과인 주문을 적는다. */
    fun complete(userId: UUID, key: UUID, orderId: UUID) {
        jdbc.sql("update idempotency_record set order_id = :orderId where user_id = :userId and idempotency_key = :key")
            .param("orderId", orderId)
            .param("userId", userId)
            .param("key", key)
            .update()
    }

    /** 끝내지 못한 요청의 키를 지운다. 같은 키로 다시 보내면 처음부터 처리한다. [complete]한 키는 그대로 둔다. */
    fun abandon(userId: UUID, key: UUID) {
        jdbc.sql("delete from idempotency_record where user_id = :userId and idempotency_key = :key and order_id is null")
            .param("userId", userId)
            .param("key", key)
            .update()
    }

    /** 파싱한 요청 DTO를 같은 JsonMapper로 다시 직렬화한 바이트의 SHA-256 16진수. 키 차이 없이 내용이 같으면 같은 값이다. */
    fun hash(vararg request: Any): String {
        val digest = MessageDigest.getInstance("SHA-256")
        request.forEach { digest.update(jsonMapper.writeValueAsBytes(it)) }
        return HexFormat.of().formatHex(digest.digest())
    }
}
