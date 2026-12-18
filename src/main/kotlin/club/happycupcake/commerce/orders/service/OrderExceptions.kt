package club.happycupcake.commerce.orders.service

import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import club.happycupcake.commerce.common.error.ProblemDetails
import club.happycupcake.commerce.orders.domain.OrderStatus
import org.springframework.http.HttpStatus
import org.springframework.web.ErrorResponseException

/** 409 CART_EMPTY. 빈 장바구니로는 주문할 수 없다. */
class CartEmptyException :
    ErrorResponseException(HttpStatus.CONFLICT, ProblemDetails.of(HttpStatus.CONFLICT, ErrorCode.CART_EMPTY, "장바구니가 비어 있습니다."), null)

/** 409 CART_CHANGED. 주문서에서 확인한 장바구니(expectedItems)가 지금 장바구니와 다르다. */
class CartChangedException :
    ErrorResponseException(
        HttpStatus.CONFLICT,
        ProblemDetails.of(HttpStatus.CONFLICT, ErrorCode.CART_CHANGED, "주문서를 연 뒤 장바구니가 바뀌었습니다. 바뀐 내용을 확인하고 다시 주문해 주세요."),
        null,
    )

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

/** 409 ORDER_NOT_CANCELLABLE. 배송이 시작된 뒤에는 취소할 수 없다. */
class OrderNotCancellableException(status: OrderStatus) :
    ErrorResponseException(
        HttpStatus.CONFLICT,
        ProblemDetails.of(HttpStatus.CONFLICT, ErrorCode.ORDER_NOT_CANCELLABLE, "${status.phrase} 주문은 취소할 수 없습니다."),
        null,
    )

/** 500 INTERNAL_ERROR. 토스 환불이 실패했다. 주문은 결제 완료 그대로이고 재고도 그대로다. */
class RefundFailedException :
    ErrorResponseException(
        HttpStatus.INTERNAL_SERVER_ERROR,
        ProblemDetails.of(
            HttpStatus.INTERNAL_SERVER_ERROR,
            ErrorCode.INTERNAL_ERROR,
            "결제를 취소(환불)하지 못했습니다. 주문은 결제 완료 상태 그대로입니다. 잠시 뒤 다시 시도해 주세요.",
        ),
        null,
    )

/**
 * 500 INTERNAL_ERROR. 결제 대기 주문에 승인 결과를 모르는 결제가 있어 토스에 조회했지만 여전히 모른다. 주문은 취소하지 않는다.
 * 계약에 이 경우의 코드가 따로 없어 처리하지 못한 오류와 같은 500 `INTERNAL_ERROR`다.
 */
class CancelPaymentUnknownException :
    ErrorResponseException(
        HttpStatus.INTERNAL_SERVER_ERROR,
        ProblemDetails.of(
            HttpStatus.INTERNAL_SERVER_ERROR,
            ErrorCode.INTERNAL_ERROR,
            "결제 승인 결과를 확인하지 못해 주문을 취소하지 않았습니다. 잠시 뒤 다시 시도해 주세요.",
        ),
        null,
    )

/** 404 NOT_FOUND. 없거나 다른 사용자의 주문이다. */
class OrderNotFoundException :
    ErrorResponseException(HttpStatus.NOT_FOUND, ProblemDetails.forStatus(HttpStatus.NOT_FOUND), null)
