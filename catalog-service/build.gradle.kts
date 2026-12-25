plugins {
    id("org.springframework.boot")
}

dependencies {
    implementation(project(":inventory-api"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")       // HTTP interface client → pricing-service
    implementation("org.springframework.boot:spring-boot-starter-grpc-client")      // gRPC → inventory-service
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")       // last known prices, shared by the instances
    implementation("org.springframework.boot:spring-boot-starter-aspectj")          // Resilience4j annotations
    implementation("io.github.resilience4j:resilience4j-spring-boot4")
    implementation("org.springframework.cloud:spring-cloud-starter-config")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.wiremock:wiremock-standalone:3.13.3")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
}
