rootProject.name = "fiscal-ingest"

include(
    "domain",
    "adapter-fake",
    "adapter-nfe-nacional",
    "adapter-nfse-nacional",
    "infra-postgres",
    "cert-vault",
    "infra-blob-s3",
    "app-worker",
    "ingest-push",
    "app-api",
    // Módulos previstos (CLAUDE.md §19) — habilitar quando o diretório for criado.
    // api-contract/openapi.yaml não é módulo Gradle: o teste do app-api lê o arquivo pelo caminho.
)
