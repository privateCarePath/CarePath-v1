# CarePath backend image. Build context: the repository root.
#   docker build -f deploy/server/backend.Dockerfile -t carepath-backend .
# Tests are not run here: CI runs `mvn verify` (they need Docker for Testcontainers).

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
# Dependencies first, so a source-only change reuses this layer.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package \
 && cp target/*.jar /build/app.jar

FROM eclipse-temurin:21-jre
# Run as an unprivileged user with no shell login.
RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin carepath
WORKDIR /app
COPY --from=build /build/app.jar /app/app.jar
# Security updates the base image doesn't have yet. After the jar, so that every new version of the app
# fetches them again instead of reusing an old layer. Without a mirror the build stops (apt only warns, unless
# told otherwise). pebble is a service manager nothing here starts.
RUN apt-get update -qq -o APT::Update::Error-Mode=any \
 && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y -qq --no-install-recommends \
 && rm -rf /var/lib/apt/lists/* /usr/bin/pebble
USER 10001
ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
