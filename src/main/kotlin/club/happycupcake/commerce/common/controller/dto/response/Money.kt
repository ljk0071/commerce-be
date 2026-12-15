package club.happycupcake.commerce.common.controller.dto.response

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonValue
import jakarta.validation.constraints.Min

/**
 * 원 단위 정수 금액. KRW는 소수 단위가 없다.
 *
 * @param amount
 * @param currency
 */
data class Money(
    @get:Min(value = 0L)
    @param:JsonProperty("amount", required = true)
    @get:JsonProperty("amount", required = true)
    val amount: Long,
    @param:JsonProperty("currency", required = true)
    @get:JsonProperty("currency", required = true)
    val currency: Money.Currency,
) {

    /** Values: KRW */
    enum class Currency(@get:JsonValue val value: String) {

        KRW("KRW");

        companion object {
            @JvmStatic
            @JsonCreator
            fun forValue(value: String): Currency {
                return values().firstOrNull { it.value == value }
                    ?: throw IllegalArgumentException(
                        "Unexpected value '$value' for enum 'Currency'",
                    )
            }
        }
    }
}
