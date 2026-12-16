package club.happycupcake.commerce.config

import club.happycupcake.commerce.common.jpa.SecurityAuditorAware
import java.time.Clock
import java.time.Instant
import java.util.Optional
import java.util.UUID
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.auditing.DateTimeProvider
import org.springframework.data.domain.AuditorAware
import org.springframework.data.jpa.repository.config.EnableJpaAuditing

/**
 * Spring Data JPA Auditing. `@CreatedDate`, `@LastModifiedDate`는 [clock] 기준 [Instant], `@CreatedBy`, `@LastModifiedBy`는 로그인한 사용자 id다.
 *
 * repository는 Boot 자동 구성을 쓴다. `spring-data-envers`가 있으므로 Boot가 Envers용 repository로 만들어
 * [org.springframework.data.repository.history.RevisionRepository]를 상속한 repository에서 이력을 조회할 수 있다.
 * `@EnableJpaRepositories`를 직접 붙이면 이 자동 구성이 꺼지므로 붙이지 않는다.
 */
@Configuration
@EnableJpaAuditing(auditorAwareRef = "auditorAware", dateTimeProviderRef = "auditingDateTimeProvider")
class JpaConfig {

    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun auditingDateTimeProvider(clock: Clock): DateTimeProvider = DateTimeProvider { Optional.of(Instant.now(clock)) }

    @Bean
    fun auditorAware(): AuditorAware<UUID> = SecurityAuditorAware()
}
