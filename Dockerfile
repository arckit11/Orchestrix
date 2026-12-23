# Build either application: docker build --build-arg MODULE=api|worker .
FROM maven:3.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /src
COPY . .
RUN mvn -B -q -pl "orchestrix-${MODULE}" -am package -DskipTests

FROM eclipse-temurin:21-jre-alpine
ARG MODULE
COPY --from=build /src/orchestrix-${MODULE}/target/orchestrix-${MODULE}-*.jar /app/app.jar
USER nobody
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
