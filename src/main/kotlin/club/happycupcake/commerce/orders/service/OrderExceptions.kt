package club.happycupcake.commerce.orders.service

import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import club.happycupcake.commerce.common.error.ProblemDetails
import org.springframework.http.HttpStatus
import org.springframework.web.ErrorResponseException

/** 409 CART_EMPTY. 빈 장바구니로는 주문할 수 없다. */
class CartEmptyException :
    ErrorResponseException(HttpStatus.CONFLICT, ProblemDetails.of(HttpStatus.CONFLICT, ErrorCode.CART_EMPTY, "장바구니가 비어 있습니다."), null)

/** 422 IDEMPOTENCY_KEY_REUSED. 같은 Idempotency-Key를 다른 요청에 썼다. */
class IdempotencyKeyReusedException :
    ErrorResponseException(
        HttpStatus.UNPROCESSABLE_CONTENT,
        ProblemDetails.of(
            HttpStatus.UNPROCESSABLE_CONTENT,
            ErrorCode.IDEMPOTENCY_KEY_REUSED,
            "이 요청은 이미 다른 내용으로 처리되었습니다. 새로 고친 뒤 다시 시도해 주세요.",
        ),
        null,
    )

/** 404 NOT_FOUND. 없거나 다른 사용자의 주문이다. */
class OrderNotFoundException :
    ErrorResponseException(HttpStatus.NOT_FOUND, ProblemDetails.forStatus(HttpStatus.NOT_FOUND), null)
