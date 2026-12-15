package club.happycupcake.commerce.catalog.controller.dto.response

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/** IN_STOCK: 재고 10개 이상, LOW_STOCK: 1~9개, SOLD_OUT: 0개 Values: IN_STOCK,LOW_STOCK,SOLD_OUT */
enum class StockStatus(@get:JsonValue val value: String) {

    IN_STOCK("IN_STOCK"),
    LOW_STOCK("LOW_STOCK"),
    SOLD_OUT("SOLD_OUT");

    companion object {
        @JvmStatic
        @JsonCreator
        fun forValue(value: String): StockStatus {
            return values().firstOrNull { it.value == value }
                ?: throw IllegalArgumentException(
                    "Unexpected value '$value' for enum 'StockStatus'",
                )
        }
    }
}
