# Stage 1: Build React + Vite SPA
FROM node:22-alpine AS frontend-builder
WORKDIR /app/frontend

COPY frontend/package.json frontend/package-lock.json* ./
RUN npm ci

COPY frontend/ ./
RUN npm run build

# Stage 2: Build Spring Boot JAR with bundled static SPA & Linux TDLib natives
FROM maven:3.9-eclipse-temurin-21 AS backend-builder
WORKDIR /app

ARG TDLIGHT_CLASSIFIER=linux_amd64_gnu_ssl3

COPY pom.xml ./
RUN mvn dependency:go-offline -B -Dtdlight.classifier=${TDLIGHT_CLASSIFIER}

COPY src ./src
COPY --from=frontend-builder /app/frontend/dist ./src/main/resources/static

RUN mvn package -DskipTests -B -Dtdlight.classifier=${TDLIGHT_CLASSIFIER}

# Stage 3: Minimal glibc runtime (required for tdlight-natives linux_amd64)
FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app

RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -r appuser && useradd -r -g appuser -m appuser \
    && mkdir -p /app/uploads /app/tdlib-sessions \
    && chown -R appuser:appuser /app

COPY --from=backend-builder --chown=appuser:appuser /app/target/*.jar /app/app.jar

USER appuser
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=25s --retries=3 \
  CMD curl -fsS http://localhost:8080/api/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
