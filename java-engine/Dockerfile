# ── Build stage ────────────────────────────────────────────────────────────
FROM eclipse-temurin:17-jdk-alpine AS builder
WORKDIR /build

COPY pom.xml .
COPY src ./src

RUN apk add --no-cache maven && \
    mvn package -DskipTests --batch-mode --no-transfer-progress

# ── Runtime stage ───────────────────────────────────────────────────────────
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

# Install curl for health check, create data directories
RUN apk add --no-cache curl && mkdir -p /data/btree /data/wal

COPY --from=builder /build/target/btree-engine-*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", \
  "-Xmx512m", \
  "-Xms256m", \
  "-XX:+UseG1GC", \
  "-XX:MaxGCPauseMillis=50", \
  "-jar", "app.jar"]
