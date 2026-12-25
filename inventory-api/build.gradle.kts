plugins {
    `java-library`
    id("com.google.protobuf")
}

dependencies {
    api("io.grpc:grpc-protobuf")
    api("io.grpc:grpc-stub")
    api("com.google.protobuf:protobuf-java")
}

// The contract between catalog-service (client) and inventory-service (server): both depend on
// this module, so the generated stubs cannot drift apart.
protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:4.36.2" // = protobuf-java in the Spring Boot BOM
    }
    plugins {
        create("grpc") {
            artifact = "io.grpc:protoc-gen-grpc-java:1.84.1" // = grpc-java in the Spring Boot BOM
        }
    }
    generateProtoTasks {
        all().forEach { task ->
            task.plugins {
                create("grpc") {
                    option("@generated=omit")
                }
            }
        }
    }
}
