package club.happycupcake.commerce

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetup
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.test.context.DynamicPropertyRegistrar
import org.testcontainers.containers.GenericContainer
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/** 테스트용 PostgreSQL과 Redis(compose.yml과 같은 이미지), 그리고 메일을 받아 두는 SMTP 서버. */
@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    fun postgresContainer(): PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:17.9"))

    @Bean
    @ServiceConnection(name = "redis")
    fun redisContainer(): GenericContainer<*> = GenericContainer(DockerImageName.parse("redis:8")).withExposedPorts(6379)

    /** 빈 포트에 뜬다. 받은 메일은 `receivedMessages`로 꺼낸다. */
    @Bean(initMethod = "start", destroyMethod = "stop")
    fun mailServer(): GreenMail = GreenMail(ServerSetup.SMTP.dynamicPort())

    @Bean
    fun mailServerProperties(mailServer: GreenMail): DynamicPropertyRegistrar =
        DynamicPropertyRegistrar {
            it.add("spring.mail.host") { mailServer.smtp.bindTo }
            it.add("spring.mail.port") { mailServer.smtp.port }
        }
}
