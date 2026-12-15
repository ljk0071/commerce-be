plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.spring") version "2.4.21"
    kotlin("plugin.jpa") version "2.4.21"
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.openapi.generator") version "7.27.0"
}

group = "club.happy-cupcake"

version = "0.0.1-SNAPSHOT"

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
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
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
}

tasks.register<Exec>("migrateGenerated") {
    group = "openapi"
    description = "openApiGenerate 실행 후 생성된 DTO/Constraints를 src/main 도메인 패키지로 이동합니다."
    dependsOn("openApiGenerate")
    workingDir = projectDir
    commandLine("python3", "$projectDir/scripts/migrate-generated.py")
}
