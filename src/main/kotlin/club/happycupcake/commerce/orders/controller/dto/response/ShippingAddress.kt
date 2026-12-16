package club.happycupcake.commerce.orders.controller.dto.response

import club.happycupcake.commerce.orders.OrdersConstraints
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/**
 * @param recipient 공백(스페이스, 탭, 줄바꿈)만으로 된 값은 받지 않는다
 * @param phone
 * @param postalCode
 * @param address1 공백(스페이스, 탭, 줄바꿈)만으로 된 값은 받지 않는다
 * @param address2
 * @param memo
 */
data class ShippingAddress(
    @get:Pattern(regexp = OrdersConstraints.ShippingAddress.RECIPIENT_PATTERN)
    @get:Size(
        min = OrdersConstraints.ShippingAddress.RECIPIENT_MIN_LENGTH,
        max = OrdersConstraints.ShippingAddress.RECIPIENT_MAX_LENGTH,
    )
    @param:JsonProperty("recipient", required = true)
    @get:JsonProperty("recipient", required = true)
    val recipient: String,
    @get:Pattern(regexp = OrdersConstraints.ShippingAddress.PHONE_PATTERN)
    @param:JsonProperty("phone", required = true)
    @get:JsonProperty("phone", required = true)
    val phone: String,
    @get:Pattern(regexp = OrdersConstraints.ShippingAddress.POSTAL_CODE_PATTERN)
    @param:JsonProperty("postalCode", required = true)
    @get:JsonProperty("postalCode", required = true)
    val postalCode: String,
    @get:Pattern(regexp = OrdersConstraints.ShippingAddress.ADDRESS1_PATTERN)
    @get:Size(
        min = OrdersConstraints.ShippingAddress.ADDRESS1_MIN_LENGTH,
        max = OrdersConstraints.ShippingAddress.ADDRESS1_MAX_LENGTH,
    )
    @param:JsonProperty("address1", required = true)
    @get:JsonProperty("address1", required = true)
    val address1: String,
    @get:Size(max = OrdersConstraints.ShippingAddress.ADDRESS2_MAX_LENGTH)
    @param:JsonProperty("address2")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("address2")
    val address2: String? = null,
    @get:Size(max = OrdersConstraints.ShippingAddress.MEMO_MAX_LENGTH)
    @param:JsonProperty("memo")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("memo")
    val memo: String? = null,
)
