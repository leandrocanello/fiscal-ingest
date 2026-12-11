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
    implementation(project(":infra-blob-s3"))
    implementation(project(":cert-vault"))
    implementation(platform("software.amazon.awssdk:bom:2.29.52"))
    implementation("software.amazon.awssdk:s3") {
        exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
        exclude(group = "software.amazon.awssdk", module = "apache-client")
    }
    implementation("org.jdbi:jdbi3-core:3.45.4")
    implementation("org.postgresql:postgresql:42.7.4")

    testImplementation(testFixtures(project(":infra-postgres")))
    testImplementation(testFixtures(project(":infra-blob-s3")))
    testImplementation(testFixtures(project(":cert-vault")))
    testImplementation("org.postgresql:postgresql:42.7.4")

    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
    testImplementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.17.2")
}

// DA-101: as ACs raiz ICP-Brasil vêm do diretório do adapter como RECURSO (sem depender do código do adapter).
tasks.processResources {
    from(rootProject.file("adapter-nfe-nacional/src/main/resources/icp-brasil")) { into("icp-brasil") }
}
