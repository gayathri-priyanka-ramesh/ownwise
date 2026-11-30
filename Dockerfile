FROM node:22.22.0-alpine AS frontend
WORKDIR /build
COPY frontend/package*.json ./
RUN npm ci
COPY frontend/ .
RUN npm run build

FROM maven:3.9.12-eclipse-temurin-21 AS backend
WORKDIR /build
COPY backend/ .
COPY --from=frontend /build/dist/ src/main/resources/static/
RUN mvn -B package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=backend /build/target/ownwise.jar .
USER 10001:10001
ENTRYPOINT ["java", "-jar", "ownwise.jar"]
