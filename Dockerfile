FROM node:24-alpine AS frontend-build
WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM eclipse-temurin:21-jdk AS backend-build
WORKDIR /backend
COPY --chmod=0755 backend/mvnw ./
COPY backend/.mvn/ .mvn/
COPY backend/pom.xml ./
COPY backend/src/main/ src/main/
COPY --from=frontend-build /frontend/dist/ src/main/resources/static/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app
RUN addgroup -S -g 10001 querysense && adduser -S -D -H -u 10001 -G querysense querysense
COPY --from=backend-build /backend/target/querysense-api-*.jar /app/app.jar
ENV SPRING_PROFILES_ACTIVE=prod
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
