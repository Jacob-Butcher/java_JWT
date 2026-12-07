FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY tool-gateway/pom.xml tool-gateway/pom.xml
COPY token-service/pom.xml token-service/pom.xml
COPY java-agent/pom.xml java-agent/pom.xml
RUN mvn -B -q -pl java-agent -am -DskipTests dependency:go-offline
COPY java-agent/src java-agent/src
RUN mvn -B -q -pl java-agent -am -DskipTests package

FROM eclipse-temurin:21-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --create-home --uid 10001 appuser
WORKDIR /app
COPY --from=build /build/java-agent/target/java-agent.jar app.jar
USER appuser
EXPOSE 8090
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
