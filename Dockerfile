# syntax=docker/dockerfile:1
# One build for all five services; the image to produce is chosen with --build-arg MODULE=<gradle module>.
FROM gradle:9.9.4-jdk25-noble AS build
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/home/gradle/.gradle,sharing=locked gradle --no-daemon -q bootJar
ARG MODULE
RUN java -Djarmode=tools -jar $MODULE/build/libs/$MODULE-1.0.0.jar extract --layers --launcher --destination /app

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY --from=build /app/dependencies/ ./
COPY --from=build /app/spring-boot-loader/ ./
COPY --from=build /app/snapshot-dependencies/ ./
COPY --from=build /app/application/ ./
USER app
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
