package club.happycupcake.commerce.cart.service

import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import club.happycupcake.commerce.common.controller.dto.response.FieldError
import club.happycupcake.commerce.common.error.ProblemDetails
import org.springframework.http.HttpStatus
import org.springframework.web.ErrorResponseException

/** 409 OUT_OF_STOCK. 장바구니에 지정한 수량이나 주문하려는 수량이 지금 재고보다 많다. 장바구니와 주문이 함께 쓴다. */
class OutOfStockException(productName: String, remaining: Int) :
    ErrorResponseException(
        HttpStatus.CONFLICT,
        ProblemDetails.of(HttpStatus.CONFLICT, ErrorCode.OUT_OF_STOCK, "$productName 상품의 재고가 부족합니다. 남은 수량은 ${remaining}개입니다."),
        null,
    )

/** 400 VALIDATION_FAILED. 한 주문에 담을 수 있는 수량(maxPerOrder)보다 많다. */
class OverMaxPerOrderException(maxPerOrder: Int) :
    ErrorResponseException(
        HttpStatus.BAD_REQUEST,
        ProblemDetails.validationFailed(listOf(FieldError("quantity", "한 번에 ${maxPerOrder}개까지 담을 수 있습니다."))),
        null,
    )

/** 404 NOT_FOUND. 없거나 판매를 마친 상품이다. */
class ProductNotFoundException :
    ErrorResponseException(HttpStatus.NOT_FOUND, ProblemDetails.forStatus(HttpStatus.NOT_FOUND), null)
