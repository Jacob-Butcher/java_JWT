FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY tool-gateway/pom.xml tool-gateway/pom.xml
COPY token-service/pom.xml token-service/pom.xml
COPY java-agent/pom.xml java-agent/pom.xml
RUN mvn -q -pl tool-gateway -am dependency:go-offline
COPY tool-gateway/src tool-gateway/src
RUN mvn -q -pl tool-gateway -am -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/tool-gateway/target/tool-gateway.jar /app/tool-gateway.jar
COPY tool-gateway/tools.yaml /app/tools.yaml
EXPOSE 8082
ENTRYPOINT ["java", "-jar", "/app/tool-gateway.jar"]
