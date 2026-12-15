package club.happycupcake.commerce.cart.controller

import club.happycupcake.commerce.auth.security.UserPrincipal
import club.happycupcake.commerce.cart.controller.dto.request.SetCartItemRequest
import club.happycupcake.commerce.cart.controller.dto.response.CartResponse
import club.happycupcake.commerce.cart.service.CartService
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 로그인한 사용자의 장바구니. 바꾸는 요청은 모두 변경 후 장바구니 전체를 돌려준다. */
@RestController
@RequestMapping(version = "v1", path = ["/api/{version}/cart"])
class CartController(private val cartService: CartService) {

    @GetMapping
    fun getCart(@AuthenticationPrincipal principal: UserPrincipal): CartResponse = cartService.getCart(principal.id)

    /** 수량을 더하지 않고 지정한다. */
    @PutMapping("/items/{productId}")
    fun setCartItem(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Min(1) productId: Long,
        @Valid @RequestBody body: SetCartItemRequest,
    ): CartResponse = cartService.setItem(principal.id, productId, body.quantity)

    /** 없는 항목을 지워도 200이다. */
    @DeleteMapping("/items/{productId}")
    fun removeCartItem(@AuthenticationPrincipal principal: UserPrincipal, @PathVariable @Min(1) productId: Long): CartResponse =
        cartService.removeItem(principal.id, productId)

    /** `?productId=1&productId=2`. 비었거나 100개를 넘거나 1보다 작은 id가 있으면 400이고 아무것도 지우지 않는다. */
    @DeleteMapping("/items")
    fun removeCartItems(
        @AuthenticationPrincipal principal: UserPrincipal,
        @RequestParam("productId") @Size(min = 1, max = 100) productIds: List<@Min(1) Long>,
    ): CartResponse = cartService.removeItems(principal.id, productIds)
}
