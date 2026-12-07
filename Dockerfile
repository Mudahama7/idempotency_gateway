# ---------- Stage 1: build ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app

# Resolve dependencies first so this layer is cached until pom.xml changes
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q clean package -DskipTests

# ---------- Stage 2: runtime ----------
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Run as a non-root user
RUN addgroup -S app && adduser -S app -G app

# Wildcard so the jar name does not depend on the artifactId/version in pom.xml
# (the repackaged Spring Boot jar is the only *.jar; the original is *.jar.original)
COPY --from=build /app/target/*.jar app.jar
USER app

# Render injects PORT (default 10000); the app reads it via server.port=${PORT:8080}
EXPOSE 8080

# Keep the heap inside small containers (Render free tier = 512 MB)
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]