package club.happycupcake.commerce

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class CommerceBeApplication

fun main(args: Array<String>) {
    runApplication<CommerceBeApplication>(*args)
}
