# syntax=docker/dockerfile:1

# Build: Gradle downloads Node, builds the React app into the jar, then packs the jar.
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
# Wrapper and build scripts first, so the Gradle download is cached until they change.
COPY --chmod=755 gradlew ./
COPY settings.gradle build.gradle ./
COPY gradle gradle
RUN ./gradlew --no-daemon --version
COPY frontend frontend
COPY src src
RUN ./gradlew --no-daemon bootJar -x test \
    && java -Djarmode=tools -jar build/libs/relay-*.jar extract --layers --launcher --destination /app

# Run: JRE only, non-root, layered so a code change re-ships only the application layer.
FROM eclipse-temurin:25-jre AS app
RUN useradd --system --uid 10001 relay
WORKDIR /app
COPY data data
COPY --from=build /app/dependencies/ ./
COPY --from=build /app/spring-boot-loader/ ./
COPY --from=build /app/snapshot-dependencies/ ./
COPY --from=build /app/application/ ./
USER relay
# Fits the JVM into small hosts (free tiers give 512 MB): heap is a share of the container's limit.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError" \
    SPRING_PROFILES_ACTIVE=prod
EXPOSE 8080
COPY --chmod=755 docker/entrypoint.sh /usr/local/bin/entrypoint.sh
ENTRYPOINT ["entrypoint.sh"]

# Hosted demo (the default target): the app plus the mock external world in one container.
# Free hosts sleep idle services and block private traffic between them, so a separate mock
# world would be asleep or unreachable when a run calls it. Local compose uses target `app`.
FROM app AS demo
USER root
RUN apt-get update && apt-get install -y --no-install-recommends python3 \
    && rm -rf /var/lib/apt/lists/*
COPY scripts/mock_world.py docker/mock_world_local.py /app/
USER relay
ENV MOCK_WORLD_URL=http://localhost:9210
