package club.happycupcake.commerce.common.controller.dto.response

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * Values:
 * VALIDATION_FAILED,UNAUTHORIZED,FORBIDDEN,NOT_FOUND,CONFLICT,UNSUPPORTED_REQUEST,INVALID_CREDENTIALS,EMAIL_TAKEN,OUT_OF_STOCK,CART_EMPTY,CART_CHANGED,ORDER_NOT_PAYABLE,PAYMENT_AMOUNT_MISMATCH,PAYMENT_REJECTED,ORDER_NOT_CANCELLABLE,IDEMPOTENCY_KEY_REUSED,OAUTH_CODE_INVALID,INTERNAL_ERROR
 */
enum class ErrorCode(@get:JsonValue val value: String) {

    VALIDATION_FAILED("VALIDATION_FAILED"),
    UNAUTHORIZED("UNAUTHORIZED"),
    FORBIDDEN("FORBIDDEN"),
    NOT_FOUND("NOT_FOUND"),
    CONFLICT("CONFLICT"),
    UNSUPPORTED_REQUEST("UNSUPPORTED_REQUEST"),
    INVALID_CREDENTIALS("INVALID_CREDENTIALS"),
    EMAIL_TAKEN("EMAIL_TAKEN"),
    OUT_OF_STOCK("OUT_OF_STOCK"),
    CART_EMPTY("CART_EMPTY"),
    CART_CHANGED("CART_CHANGED"),
    ORDER_NOT_PAYABLE("ORDER_NOT_PAYABLE"),
    PAYMENT_AMOUNT_MISMATCH("PAYMENT_AMOUNT_MISMATCH"),
    PAYMENT_REJECTED("PAYMENT_REJECTED"),
    ORDER_NOT_CANCELLABLE("ORDER_NOT_CANCELLABLE"),
    IDEMPOTENCY_KEY_REUSED("IDEMPOTENCY_KEY_REUSED"),
    OAUTH_CODE_INVALID("OAUTH_CODE_INVALID"),
    INTERNAL_ERROR("INTERNAL_ERROR");

    companion object {
        @JvmStatic
        @JsonCreator
        fun forValue(value: String): ErrorCode {
            return values().firstOrNull { it.value == value }
                ?: throw IllegalArgumentException("Unexpected value '$value' for enum 'ErrorCode'")
        }
    }
}
