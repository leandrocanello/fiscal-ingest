# Copia a distribuição já construída (./gradlew :app-cli:installDist), DA-100. Contexto de build: raiz do repositório.
FROM eclipse-temurin:21-jre-jammy
RUN useradd --system --uid 10001 --no-create-home fiscal
COPY app-cli/build/install/app-cli/ /app/
USER fiscal
ENTRYPOINT ["/app/bin/app-cli"]
