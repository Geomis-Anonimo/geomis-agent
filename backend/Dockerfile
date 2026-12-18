FROM maven:3.10.0-eclipse-temurin-27 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
# Muda todo dia (build-arg do workflow): sem isso o cache do GitHub reaproveita a camada antiga do
# "apk upgrade" enquanto a imagem base não muda, e as correções do Alpine nunca entram.
ARG APK_UPGRADE_DATE
# Correções de segurança do Alpine que ainda não entraram na imagem base (openssl, busybox, sqlite...)
RUN apk upgrade --no-cache
RUN addgroup -S -g 10001 geomis && adduser -S -u 10001 -G geomis geomis
COPY --from=build /app/target/geomis-backend-*.jar app.jar
USER geomis
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
