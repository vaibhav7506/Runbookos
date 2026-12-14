import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent

plugins {
    java
    id("com.diffplug.spotless") version "7.0.4"
}

group = "com.vaibhav"
version = "0.1.0-SNAPSHOT"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

repositories {
    mavenCentral()
}

val restAssuredVersion = "5.5.1"
val junitVersion = "5.11.4"

dependencies {
    testImplementation(platform("org.junit:junit-bom:$junitVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("io.rest-assured:rest-assured:$restAssuredVersion")
    testImplementation("io.rest-assured:json-path:$restAssuredVersion")
    testImplementation("io.rest-assured:json-schema-validator:$restAssuredVersion")
    testImplementation("org.hamcrest:hamcrest:3.0")
    testImplementation("org.assertj:assertj-core:3.27.2")
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.18.3")
    testImplementation("org.wiremock:wiremock-standalone:3.13.1")
    testImplementation("org.slf4j:slf4j-simple:2.0.16")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

spotless {
    java {
        googleJavaFormat("1.25.2")
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}

tasks.withType<Test> {
    testLogging {
        events(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED)
        exceptionFormat = TestExceptionFormat.FULL
        showStandardStreams = false
    }
}

tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("live-api")
    }
}

val liveApiTest by
    tasks.registering(Test::class) {
        description = "Runs the REST Assured API suite against a live RunbookOS control plane"
        group = "verification"
        testClassesDirs = sourceSets.test.get().output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        useJUnitPlatform {
            includeTags("live-api")
        }
        systemProperty(
            "api.baseUrl",
            System.getProperty("api.baseUrl")
                ?: System.getenv("API_BASE_URL")
                ?: "http://localhost:8080",
        )
        systemProperty(
            "api.hmacSecret",
            System.getProperty("api.hmacSecret")
                ?: System.getenv("INTERNAL_HMAC_SECRET")
                ?: "local-development-hmac-secret-change-before-production",
        )
        systemProperty(
            "api.maxResponseMs",
            System.getProperty("api.maxResponseMs")
                ?: System.getenv("API_MAX_RESPONSE_MS")
                ?: "3000",
        )
    }
