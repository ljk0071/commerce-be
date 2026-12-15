package club.happycupcake.commerce.payments.service

import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import club.happycupcake.commerce.common.error.ProblemDetails
import club.happycupcake.commerce.orders.domain.OrderStatus
import org.springframework.http.HttpStatus
import org.springframework.web.ErrorResponseException

/** 409 ORDER_NOT_PAYABLE. 결제 대기 상태가 아니거나 결제 기한이 지났다. */
class OrderNotPayableException(status: OrderStatus, expired: Boolean) :
    ErrorResponseException(
        HttpStatus.CONFLICT,
        ProblemDetails.of(
            HttpStatus.CONFLICT,
            ErrorCode.ORDER_NOT_PAYABLE,
            if (expired) "결제 기한이 지난 주문은 결제할 수 없습니다." else "${status.phrase} 주문은 결제할 수 없습니다.",
        ),
        null,
    )

/** 422 PAYMENT_AMOUNT_MISMATCH. 결제창에서 돌아온 tossOrderId나 금액이 주문과 다르다. 토스를 부르지 않는다. */
class PaymentAmountMismatchException :
    ErrorResponseException(
        HttpStatus.UNPROCESSABLE_CONTENT,
        ProblemDetails.of(
            HttpStatus.UNPROCESSABLE_CONTENT,
            ErrorCode.PAYMENT_AMOUNT_MISMATCH,
            "결제 금액이 주문 금액과 다릅니다. 결제를 다시 시작해 주세요.",
        ),
        null,
    )

/** 409 PAYMENT_REJECTED. `detail`은 토스 메시지, 확장 필드 `tossCode`는 토스 오류 코드다. 주문은 결제 대기로 남는다. */
class PaymentRejectedException(tossCode: String, message: String) :
    ErrorResponseException(
        HttpStatus.CONFLICT,
        ProblemDetails.of(HttpStatus.CONFLICT, ErrorCode.PAYMENT_REJECTED, message).apply { setProperty("tossCode", tossCode) },
        null,
    )

/**
 * 500 INTERNAL_ERROR. 토스에 다시 보내고 조회해도 승인 여부를 모른다. 프론트엔드가 같은 Idempotency-Key로 다시 보내면 처음부터 처리한다.
 * 승인 시도는 CONFIRMING으로 남아 정리 작업이 마무리한다.
 */
class PaymentResultUnknownException :
    ErrorResponseException(
        HttpStatus.INTERNAL_SERVER_ERROR,
        ProblemDetails.of(
            HttpStatus.INTERNAL_SERVER_ERROR,
            ErrorCode.INTERNAL_ERROR,
            "결제 승인 결과를 확인하지 못했습니다. 잠시 뒤 다시 시도해 주세요.",
        ),
        null,
    )
