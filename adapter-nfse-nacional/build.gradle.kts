// adapter-nfse-nacional
// Adapter da NFS-e nacional (ADN): distribuição de DF-e por NSU via REST/JSON (ADR-032; E6-S02).
// Depende só do domínio (§19). O transporte é uma cópia pequena do da NF-e, com GET (DA-122);
// o mTLS entra na composição pelo FornecedorTransporteRest. JSON com Jackson (DA-123).

dependencies {
    implementation(project(":domain"))

    // JSON da resposta do ADN (DA-123) - mesma versão do app-worker
    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.2")

    // Log (ADR-028) - só a API aqui; o binding fica com os app-*
    implementation("org.slf4j:slf4j-api:2.0.16")

    // Testes - BlobStoreEmMemoria e a suíte SourceAdapterContrato (DA-15)
    testImplementation(project(":adapter-fake"))
    testImplementation(testFixtures(project(":adapter-fake")))
    // Testes - FixturesFiscais (CNPJ com DV certo, E1-S07)
    testImplementation(testFixtures(project(":domain")))

    // Testes - WireMock para simular o ADN (inv. 14)
    testImplementation("org.wiremock:wiremock:3.9.1")

    // Testes - regras de dependência do módulo (§19)
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
}
