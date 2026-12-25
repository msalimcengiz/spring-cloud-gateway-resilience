import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    id("org.springframework.boot") version "4.2.1" apply false
    id("com.google.protobuf") version "0.10.1" apply false
}

allprojects {
    group = "com.msalimcengiz.storefront"
    version = "1.0.0"

    repositories {
        mavenCentral()
    }
}

subprojects {
    apply(plugin = "java")

    java {
        toolchain {
            languageVersion = JavaLanguageVersion.of(25)
        }
    }

    dependencies {
        // Versions come from the Spring Boot and Spring Cloud BOMs; modules name artifacts without versions.
        "implementation"(platform(SpringBootPlugin.BOM_COORDINATES))
        "implementation"(platform("org.springframework.cloud:spring-cloud-dependencies:2026.0.1"))
        "annotationProcessor"(platform(SpringBootPlugin.BOM_COORDINATES))
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<JavaCompile>().configureEach {
        options.compilerArgs.add("-parameters")
        options.encoding = "UTF-8"
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        testLogging {
            events("failed")
            showStackTraces = true
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.SHORT
        }
        // One line per module, so `make test` shows what ran.
        addTestListener(object : TestListener {
            override fun beforeSuite(suite: TestDescriptor) {}
            override fun beforeTest(testDescriptor: TestDescriptor) {}
            override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {}
            override fun afterSuite(suite: TestDescriptor, result: TestResult) {
                if (suite.parent == null) {
                    println("${project.name}: ${result.testCount} tests, ${result.failedTestCount} failed, ${result.skippedTestCount} skipped")
                }
            }
        })
    }
}
