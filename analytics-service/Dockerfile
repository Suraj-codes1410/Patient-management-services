FROM maven:3.9.9-eclipse-temurin-21 AS builder

WORKDIR /app

COPY pom.xml .

RUN mvn dependency:go-offline -B

COPY src ./src

RUN mvn clean package -DskipTests -B

FROM eclipse-temurin:21-jre AS runner

RUN groupadd --system app && useradd --system --gid app app

WORKDIR /app

COPY --chown=app:app --from=builder /app/target/analytics-service-0.0.1-SNAPSHOT.jar ./app.jar

USER app

EXPOSE 4002

ENTRYPOINT ["java", "-jar", "app.jar"]
