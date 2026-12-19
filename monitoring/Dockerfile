FROM eclipse-temurin:25-jre
COPY target/flowforge-*.jar /app/flowforge.jar
USER 10001
ENTRYPOINT ["java","-Xmx384m","-Duser.timezone=UTC","-jar","/app/flowforge.jar"]
