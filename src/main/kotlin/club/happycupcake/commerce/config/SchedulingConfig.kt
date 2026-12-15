package club.happycupcake.commerce.config

import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling

/** 예약 작업: 결제 기한 만료와 결과를 모르는 승인 정리([club.happycupcake.commerce.orders.service.OrderExpiry]). */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class SchedulingConfig
