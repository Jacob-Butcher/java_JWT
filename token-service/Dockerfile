FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY tool-gateway/pom.xml tool-gateway/pom.xml
COPY token-service/pom.xml token-service/pom.xml
COPY java-agent/pom.xml java-agent/pom.xml
RUN mvn -q -pl token-service -am dependency:go-offline
COPY token-service/src token-service/src
RUN mvn -q -pl token-service -am -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/token-service/target/token-service.jar /app/token-service.jar
EXPOSE 9000
ENTRYPOINT ["java", "-jar", "/app/token-service.jar"]
