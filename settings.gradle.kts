rootProject.name = "fiscal-ingest"

include(
    "domain",
    "adapter-fake",
    "adapter-nfe-nacional",
    "infra-postgres",
    "cert-vault",
    "infra-blob-s3",
    "app-worker",
    "ingest-push",
    // Módulos previstos (CLAUDE.md §19) — habilitar quando o diretório for criado:
    // "app-api",
)
