FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre AS runtime-base
WORKDIR /app
RUN groupadd --system app \
    && useradd --system --gid app --home-dir /app app
USER app
EXPOSE 8080 8081
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=5 CMD curl --fail --silent http://localhost:8080/readyz || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

# CI builds from the JAR already verified by Maven to avoid downloading dependencies twice.
FROM runtime-base AS ci-runtime
COPY --chown=app:app ci-artifact/app.jar /app/app.jar

# The default image remains self-contained for local and production builds.
FROM runtime-base AS production
COPY --from=build --chown=app:app /workspace/target/aaron-enterprises-api.jar /app/app.jar
