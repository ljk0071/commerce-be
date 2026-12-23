package club.happycupcake.commerce.auth

object AuthConstraints {
    object EmailTokenRequest {
        const val TOKEN_MAX_LENGTH = 100
    }
    object LoginRequest {
        const val EMAIL_MIN_LENGTH = 1
        const val HUMAN_CHECK_TOKEN_MAX_LENGTH = 2048
    }
    object OAuthTokenRequest {
        const val CODE_MIN_LENGTH = 1
        const val CODE_MAX_LENGTH = 200
        const val BINDING_PATTERN = "^[A-Za-z0-9_-]{43}$"
    }
    object PasswordResetEmailRequest {
        const val EMAIL_MIN_LENGTH = 1
        const val EMAIL_MAX_LENGTH = 254
        const val HUMAN_CHECK_TOKEN_MAX_LENGTH = 2048
    }
    object PasswordResetRequest {
        const val TOKEN_MAX_LENGTH = 100
        const val PASSWORD_MIN_LENGTH = 8
        const val PASSWORD_MAX_LENGTH = 64
    }
    object SignupEmailRequest {
        const val EMAIL_MIN_LENGTH = 1
        const val EMAIL_MAX_LENGTH = 254
        const val HUMAN_CHECK_TOKEN_MAX_LENGTH = 2048
    }
    object SignupRequest {
        const val TOKEN_MAX_LENGTH = 100
        const val PASSWORD_MIN_LENGTH = 8
        const val PASSWORD_MAX_LENGTH = 64
        const val NAME_PATTERN = "^(?![ \\t\\r\\n]+$)[\\s\\S]*$"
        const val NAME_MIN_LENGTH = 1
        const val NAME_MAX_LENGTH = 30
    }
}
