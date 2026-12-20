FROM eclipse-temurin:25-jdk AS build
WORKDIR /build
COPY pom.xml mvnw ./
COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
COPY src/main/ src/main/
COPY deploy/HealthProbe.java /probe/HealthProbe.java
RUN javac -d /probe /probe/HealthProbe.java && sed -i 's/\r$//' mvnw
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    sh ./mvnw -B -ntp -Dmaven.test.skip=true package && \
    set -- target/flowforge-*.jar && test "$#" -eq 1 && cp "$1" /flowforge.jar

FROM eclipse-temurin:25-jre
WORKDIR /opt/flowforge
COPY --from=build /flowforge.jar ./flowforge.jar
COPY --from=build /probe/HealthProbe.class ./HealthProbe.class
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=6s --start-period=60s --retries=3 \
    CMD ["java","-Xmx32m","-XX:+UseSerialGC","-cp",".","HealthProbe"]
ENTRYPOINT ["java","-Duser.timezone=UTC","-Duser.home=/tmp","-XX:MaxRAMPercentage=55.0","-XX:+ExitOnOutOfMemoryError","-jar","flowforge.jar","--spring.profiles.active=postgres,jwt","--server.address=0.0.0.0","--server.port=8080","--server.shutdown=graceful","--spring.docker.compose.enabled=false"]
