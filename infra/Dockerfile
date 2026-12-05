FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY libs libs
COPY services services
COPY tests tests
COPY demo demo
ARG MODULE=services/webhook-gateway
RUN mvn -B -pl ${MODULE} -am package -DskipTests
FROM eclipse-temurin:21-jre
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
WORKDIR /app
ARG MODULE=services/webhook-gateway
COPY --from=build /src/${MODULE}/target/app-exec.jar /app/app.jar
COPY demo /app/demo
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
