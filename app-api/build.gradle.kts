// app-api — API de recebimento push (agente/upload) e, depois, API de entrega (CLAUDE.md §6.4, §11, §19).
// Spring Boot só aqui (ADR-027). Plugin + BOM do Spring restritos a este módulo (DA-72).
// Pendência: rate limit por agente entra com a medição (fora do escopo da E5-S02).

plugins {
    id("org.springframework.boot") version "3.5.16"
    id("io.spring.dependency-management") version "1.1.7"
}

// O BOM do Spring gerencia o Testcontainers 1.x; o projeto usa o 2.x (Docker Engine 29, DA-11).
extra["testcontainers.version"] = "2.0.2"

dependencies {
    implementation(project(":domain"))
    // Composição (IngestaoConfig): JdbiRecebimentos e JdbiAutenticadorIngestao.
    implementation(project(":infra-postgres"))
    implementation("org.jdbi:jdbi3-core:3.45.4")
    implementation("org.springframework.boot:spring-boot-starter-web")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(project(":adapter-fake"))
    // ArquiteturaApiTest: confere que os módulos de biblioteca não usam Spring.
    testImplementation(project(":ingest-push"))
    testImplementation(testFixtures(project(":infra-postgres")))
    // AgenteIntegracaoTest: chave de acesso sintética com DV válido.
    testImplementation(testFixtures(project(":domain")))
    testImplementation("org.postgresql:postgresql")
    // IngestaoIntegracaoTest: o processor do worker lê push.recebidos e rejeita o XXE.
    testImplementation(project(":app-worker"))
    testImplementation(project(":infra-blob-s3"))
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
}
