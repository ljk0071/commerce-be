package club.happycupcake.commerce.catalog.controller.dto.response

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/** Values: NEWEST,PRICE_ASC,PRICE_DESC */
enum class ProductSort(@get:JsonValue val value: String) {

    NEWEST("NEWEST"),
    PRICE_ASC("PRICE_ASC"),
    PRICE_DESC("PRICE_DESC");

    companion object {
        @JvmStatic
        @JsonCreator
        fun forValue(value: String): ProductSort {
            return values().firstOrNull { it.value == value }
                ?: throw IllegalArgumentException(
                    "Unexpected value '$value' for enum 'ProductSort'",
                )
        }
    }
}
