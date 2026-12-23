plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.spring") version "2.4.21"
    kotlin("plugin.jpa") version "2.4.21"
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.openapi.generator") version "7.27.0"
    id("com.epages.restdocs-api-spec") version "0.20.2"
    id("org.jetbrains.kotlinx.kover") version "0.9.11"
}

group = "club.happy-cupcake"

// 버전은 git 태그에서 계산한다: 마지막 v태그 + 그 뒤 커밋 수(예: v1.0.0 뒤 3커밋이면 1.0.3). 릴리스는 scripts/release.sh.
val gitDescribe =
    providers
        .exec {
            commandLine("git", "describe", "--tags", "--long", "--match", "v[0-9]*")
        }
        .standardOutput
        .asText
        .map { it.trim() }

val (major, minor, patch, height) =
    Regex("""v(\d+)\.(\d+)\.(\d+)-(\d+)-g\p{XDigit}+""")
        .matchEntire(gitDescribe.get())!!
        .destructured

version = "$major.$minor.${patch.toInt() + height.toInt()}"

description = "commerce-be"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-session-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    // Boot BOM에 없어 버전을 적는다. 둘 다 Boot 4.2 레퍼런스가 안내하는 별도 프로젝트다.
    // Logback 로그를 OTLP로 보내는 appender. 2.34.0-alpha가 Boot 4.2.0 BOM의 OpenTelemetry 1.68.0을 쓴다.
    implementation("io.opentelemetry.instrumentation:opentelemetry-logback-appender-1.0:2.34.0-alpha")
    // JDBC 쿼리 span. 바인딩 값은 기록하지 않는다(jdbc.datasource-proxy.include-parameter-values 기본값 false).
    implementation("net.ttddyy.observation:datasource-micrometer-spring-boot:2.3.1")
    implementation("org.hibernate.orm:hibernate-envers")
    implementation("org.springframework.data:spring-data-envers")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("com.scalar.maven:scalar-webmvc:0.13.0")
    // UUIDv7 id. Boot BOM에 없어 버전을 적는다. TimeBasedEpochGenerator는 스레드 안전하고 같은 밀리초 안에서 값을 1씩 올린다.
    implementation("com.fasterxml.uuid:java-uuid-generator:5.2.0")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    // 횟수 제한(application.yaml의 bucket4j). Boot BOM에 없어 버전을 적는다. 0.20.x가 Boot 4.2, Bucket4j 8.23용이다.
    // @RateLimiting(로그인, 가입 확인 메일)을 쓰는 aop에는 aspectj 스타터가 필요하다.
    implementation("com.giffing.bucket4j.spring.boot.starter:starter-aop:0.20.1")
    implementation("org.springframework.boot:spring-boot-starter-aspectj")
    implementation("com.giffing.bucket4j.spring.boot.starter:cache-redis-lettuce:0.20.1")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    developmentOnly("org.springframework.boot:spring-boot-docker-compose")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.springframework.boot:spring-boot-starter-restdocs")
    testImplementation("org.springframework.restdocs:spring-restdocs-mockmvc")
    testImplementation("com.epages:restdocs-api-spec-mockmvc:0.20.2")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    // 테스트 안에서 뜨는 SMTP 서버. 보낸 메일을 꺼내 본다.
    testImplementation("com.icegreen:greenmail:2.1.18")
    // 속성 기반 테스트. Kotest 실행기 없이 JUnit 테스트 안에서 checkAll로 쓴다.
    testImplementation("io.kotest:kotest-property:6.3.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        // -Xemit-jvm-type-annotations: List<@Min(1) Long>처럼 타입 인자에 붙인 검증 애너테이션을 바이트코드에 남겨 Bean Validation이 읽게 한다.
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xemit-jvm-type-annotations")
    }
}

// Hibernate가 지연 로딩 프록시를 만들 수 있도록 엔티티를 open으로 컴파일한다.
allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}

openApiGenerate {
    generatorName.set("kotlin-spring")
    inputSpec.set("$projectDir/contract/openapi.yaml")
    outputDir.set("${layout.buildDirectory.get().asFile}/generated/openapi")
    apiPackage.set("club.happycupcake.commerce.api")
    modelPackage.set("club.happycupcake.commerce.dto")
    configFile.set("$projectDir/openapi/config.yaml")
    templateDir.set("$projectDir/openapi/templates")
    apiFilesConstrainedTo.set(listOf())
    configOptions.set(
        mapOf(
            "interfaceOnly" to "true",
            "useSpringBoot4" to "true",
            "useTags" to "true",
            "exceptionHandler" to "false",
            "useJakartaEe" to "true",
            "serializationLibrary" to "jackson",
            "dateLibrary" to "java8",
        ),
    )
}

tasks.withType<Test> {
    useJUnitPlatform()
    finalizedBy("koverXmlReport", "koverHtmlReport")
}

// 테스트 커버리지: build/reports/kover/html/index.html. 라인·분기 100% 아래면 koverVerify(check)가 실패한다.
kover {
    reports {
        filters {
            excludes {
                // 계약(contract/openapi.yaml)에서 생성한 DTO와 제약 상수, 앱을 띄우는 main
                packages("club.happycupcake.commerce.*.controller.dto")
                classes("*Constraints", "club.happycupcake.commerce.CommerceBeApplicationKt")
                annotatedBy("club.happycupcake.commerce.common.jpa.JpaFieldSetter")
            }
        }
        verify {
            rule {
                minBound(100, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.LINE)
                minBound(100, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.BRANCH)
            }
        }
    }
}

// REST Docs 테스트가 남긴 스니펫(build/generated-snippets)으로 OpenAPI 문서를 만든다. 앱은 classpath:/docs/openapi3.yaml을 Scalar로 보여 준다.
val apiSpecDir = layout.buildDirectory.dir("api-spec/docs").get().asFile

openapi3 {
    setServer("http://localhost:8080")
    title = "commerce API"
    description = "테스트를 통과한 요청과 응답으로 만든 문서. 계약 원본은 contract/openapi.yaml이다."
    version = "v1"
    format = "yaml"
    outputDirectory = apiSpecDir.path
}

// 플러그인은 출력 폴더의 상위 폴더를 만들지 않는다. 태스크는 빌드 스크립트 평가 뒤에 등록된다.
tasks.matching { it.name == "openapi3" }.configureEach {
    doFirst { apiSpecDir.mkdirs() }
}

// 로컬 실행은 마지막으로 만든 문서를 쓴다. 새로 만들려면 ./gradlew openapi3 bootRun
tasks.bootRun {
    mustRunAfter("openapi3")
    classpath(layout.buildDirectory.dir("api-spec"))
}

tasks.bootJar {
    dependsOn("openapi3")
    from(apiSpecDir) {
        into("BOOT-INF/classes/docs")
    }
}

tasks.register<Exec>("migrateGenerated") {
    group = "openapi"
    description = "openApiGenerate 실행 후 생성된 DTO/Constraints를 src/main 도메인 패키지로 이동합니다."
    dependsOn("openApiGenerate")
    workingDir = projectDir
    commandLine("python3", "$projectDir/scripts/migrate-generated.py")
}
