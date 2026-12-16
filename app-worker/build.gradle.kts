// app-worker — fetcher + processor (CLAUDE.md §19, DA-32).
// Executável Spring Boot (ADR-027, E4-S07): Spring só em worker.config e AplicacaoWorker; coleta,
// processador e push continuam só com portas do domínio (verificado por ArchUnit).

plugins {
    id("org.springframework.boot") version "3.5.16"
    id("io.spring.dependency-management") version "1.1.7"
}

// O BOM do Spring gerencia o Testcontainers 1.x; o projeto usa o 2.x (Docker Engine 29, DA-11).
extra["testcontainers.version"] = "2.0.2"

dependencies {
    // Composição (worker.config): propriedades, agendamento e logs (ADR-027/028).
    implementation("org.springframework.boot:spring-boot-starter")
    // Health check HTTP para o compose (DA-92): só /actuator/health exposto, sem detalhes.
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    testImplementation("org.springframework.boot:spring-boot-starter-test")

    implementation(project(":domain"))
    // Processor da porta push (E5-S02): parser seguro, ZIP com limites e classificação pela raiz.
    implementation(project(":ingest-push"))
    // Payload JSON de docs.coletados (DA-65): só aqui, o domínio fica sem Jackson.
    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.2")

    // Composição real (E4-S07): só worker.config usa estes módulos (ArquiteturaWorkerTest).
    implementation(project(":adapter-nfe-nacional"))
    implementation(project(":infra-postgres"))
    implementation(project(":infra-blob-s3"))
    implementation(project(":cert-vault"))
    implementation("org.jdbi:jdbi3-core:3.45.4")
    implementation(platform("software.amazon.awssdk:bom:2.29.52"))
    implementation("software.amazon.awssdk:s3") {
        exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
        exclude(group = "software.amazon.awssdk", module = "apache-client")
    }

    testImplementation(project(":adapter-fake"))
    // Integração de ponta a ponta (E3-S07): Postgres real (Testcontainers) e as bases de teste.
    testImplementation(testFixtures(project(":infra-postgres")))
    testImplementation(testFixtures(project(":infra-blob-s3")))
    // Cofre persistente de ponta a ponta (E4-S06): certificados sintéticos.
    testImplementation(testFixtures(project(":cert-vault")))
    testImplementation("org.postgresql:postgresql")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
    // Ponta a ponta com o adapter real (E4-S07): AN simulado por WireMock HTTPS com mTLS (inv. 14). O standalone
    // é sombreado, então o Jetty dele não briga com as versões gerenciadas pelo BOM do Spring Boot.
    testImplementation("org.wiremock:wiremock-standalone:3.9.1")
    // Só para gerar o certificado de servidor "localhost" do WireMock em memória (DA-9).
    testImplementation("org.bouncycastle:bcpkix-jdk18on:1.79")
}
