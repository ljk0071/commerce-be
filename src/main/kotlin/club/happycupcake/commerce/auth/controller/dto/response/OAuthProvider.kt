package club.happycupcake.commerce.auth.controller.dto.response

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/** Values: google,apple,naver */
enum class OAuthProvider(@get:JsonValue val value: String) {

    google("google"),
    apple("apple"),
    naver("naver");

    companion object {
        @JvmStatic
        @JsonCreator
        fun forValue(value: String): OAuthProvider {
            return values().firstOrNull { it.value == value }
                ?: throw IllegalArgumentException(
                    "Unexpected value '$value' for enum 'OAuthProvider'",
                )
        }
    }
}
