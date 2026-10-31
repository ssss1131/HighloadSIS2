FROM eclipse-temurin:21-jre

WORKDIR /app
COPY target/catalog-server.jar catalog-server.jar

EXPOSE 9090 8080
ENTRYPOINT ["java", "-jar", "catalog-server.jar"]
