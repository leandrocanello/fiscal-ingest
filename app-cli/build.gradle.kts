// app-cli — CLI de cadastro sem front (tenant, empresa, consentimento, certificado). DA-96:
// Java puro, parser manual, sem Spring e sem lib de CLI. Não depende de adapter-* nem de app-*.

plugins {
    application
}

application {
    mainClass.set("br.com.doc.ingest.cli.ClienteCli")
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":infra-postgres"))
    implementation("org.postgresql:postgresql:42.7.4")

    testImplementation(testFixtures(project(":infra-postgres")))
    testImplementation("org.postgresql:postgresql:42.7.4")

    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
}
