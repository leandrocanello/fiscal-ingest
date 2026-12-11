# Copia o jar já construído (./gradlew :app-worker:bootJar), DA-100. Contexto de build: raiz do repositório.
FROM eclipse-temurin:21-jre-jammy
RUN useradd --system --uid 10001 --no-create-home fiscal
COPY app-worker/build/libs/app-worker.jar /app/app.jar
EXPOSE 8080
USER fiscal
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
