# Build either application: docker build --build-arg MODULE=api|worker .
FROM maven:3.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /src
COPY . .
# The cache mount keeps downloaded dependencies between builds. maven.test.skip also
# skips resolving test libraries, which the image does not need.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl "orchestrix-${MODULE}" -am package -Dmaven.test.skip=true

FROM eclipse-temurin:21-jre-alpine
ARG MODULE
# Only the worker reads scanned pages
RUN if [ "$MODULE" = worker ]; then apk add --no-cache tesseract-ocr tesseract-ocr-data-eng; fi
COPY --from=build /src/orchestrix-${MODULE}/target/orchestrix-${MODULE}-*.jar /app/app.jar
USER nobody
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
