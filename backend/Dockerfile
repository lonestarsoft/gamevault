# syntax=docker/dockerfile:1

# ---- Build stage: compile the Spring Boot jar with Maven on JDK 25 ----
# Uses the official Maven image, so no Maven wrapper is needed.
FROM maven:3.10.2-eclipse-temurin-27 AS build
WORKDIR /workspace

# Resolve dependencies first so this layer is cached until pom.xml changes
COPY pom.xml ./
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline

COPY src ./src
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q package -DskipTests \
    && cp target/*.jar /workspace/app.jar

# ---- Runtime stage: Temurin 25 JRE only ----
FROM eclipse-temurin:25-jre
WORKDIR /app

# Non-root user; /var/lib/gamevault holds the SQLite file (a named volume is mounted here)
RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --home-dir /app app \
    && mkdir -p /var/lib/gamevault \
    && chown app:app /var/lib/gamevault

COPY --from=build --chown=app:app /workspace/app.jar /app/app.jar

USER app

ENV SERVER_PORT=8080 \
    DB_PATH=/var/lib/gamevault/gamevault.db \
    GAMES_ROOT=/data \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 --enable-native-access=ALL-UNNAMED"

EXPOSE 8080

# sh -c so JAVA_OPTS expands; exec so the JVM gets SIGTERM for graceful shutdown
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
