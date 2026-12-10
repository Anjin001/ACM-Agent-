# Stage 1: Build Vue 3 + TypeScript frontend
FROM node:22-alpine AS frontend-build
WORKDIR /app/frontend
COPY frontend/package*.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm test && npm run build

# Stage 2: Build Spring Boot fat JAR with embedded frontend static assets
FROM maven:3.9.11-eclipse-temurin-17 AS backend-build
WORKDIR /app/backend
COPY backend/pom.xml ./
RUN mvn --no-transfer-progress dependency:go-offline
COPY backend/src ./src
COPY --from=frontend-build /app/frontend/dist ./src/main/resources/static
RUN mvn --no-transfer-progress package -DskipTests

# Stage 3: Minimal runtime with JRE 17 + g++ for local C++17 judge & stress testing
FROM eclipse-temurin:17-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends g++ && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=backend-build /app/backend/target/acm-coach-*.jar /app/app.jar
VOLUME ["/app/data"]
EXPOSE 18080
ENV SERVER_ADDRESS=0.0.0.0
ENV XUNLIAN_PORT=18080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
