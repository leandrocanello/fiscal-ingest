// app-worker — fetcher + processor (CLAUDE.md §19, DA-32).
// Por ora sem Spring: o código de produção só conhece portas do domínio (verificado por ArchUnit).
// Adapter e infra entram só nos testes até existir composição (E3-S08).

dependencies {
    implementation(project(":domain"))
    // Processor da porta push (E5-S02): parser seguro, ZIP com limites e classificação pela raiz.
    implementation(project(":ingest-push"))
    // Payload JSON de docs.coletados (DA-65): só aqui, o domínio fica sem Jackson.
    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.2")

    testImplementation(project(":adapter-fake"))
    // Integração de ponta a ponta (E3-S07): parser real, Postgres real (Testcontainers) e as bases de teste.
    testImplementation(project(":adapter-nfe-nacional"))
    testImplementation(project(":infra-postgres"))
    testImplementation(testFixtures(project(":infra-postgres")))
    testImplementation(project(":infra-blob-s3"))
    testImplementation(testFixtures(project(":infra-blob-s3")))
    // Cofre persistente de ponta a ponta (E4-S06): CofreLocal real + JdbiRepositorioCertificados.
    testImplementation(project(":cert-vault"))
    testImplementation(testFixtures(project(":cert-vault")))
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
}
