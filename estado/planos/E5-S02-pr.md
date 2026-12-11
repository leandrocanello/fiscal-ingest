## O que muda
Nasce a porta push: `POST /v1/ingestao/arquivos` (novo módulo `app-api`, Spring só aqui). O agente se autentica com um token `Bearer` (só o SHA-256 fica no banco). O corpo passa pelo limite de 50 MiB, é gravado em `raw/push/...` **antes** do registro e, em seguida, uma transação grava o `recebimento` e a mensagem `push.recebidos` no outbox. A resposta é 202; o reenvio idêntico recebe 200 com o mesmo corpo. O módulo novo `ingest-push` traz o parser StAX seguro e o `DescompactadorZip`, com limites contra zip bomb. O `ProcessadorRecebimento` (worker) classifica pela raiz e grava a rejeição com motivo em `recebimento_resultado` (append-only). Migrações V20, V21 e V23; contrato mínimo em `api-contract/openapi.yaml`.

## Olhar com atenção
- `domain/src/main/java/br/com/doc/ingest/domain/push/NovoRecebimento.java:37` — se `X-Caminho-Origem` passa de 1024 caracteres (ou `X-Nome-Original` de 255), sai uma `IllegalArgumentException` **depois** de o blob estar gravado (`ReceberArquivoUseCase.java:57-58`). O advice não trata esse erro, então a resposta é **500**. O agente vai retentar para sempre e o arquivo nunca entra. Na Windows, caminho longo é realista. Sugiro 400 ou truncar (achado 1 do parecer).
- `app-api/src/main/java/br/com/doc/ingest/api/ingestao/IngestaoController.java:77` — percent-encoding malformado faz o `URLDecoder` lançar → 500 (deveria ser 400). A mensagem ecoa 2 caracteres do cabeçalho no log.
- `app-api/src/main/java/br/com/doc/ingest/api/ingestao/AutenticacaoIngestaoFilter.java:42` — a decisão usa o `getRequestURI()` cru. Uma URI com `%69` pula o filtro, mas o `@RequestAttribute` obrigatório (`IngestaoController.java:43`) fecha a porta com 400. Confira se você aceita essa segunda linha como defesa. Na linha 48, banco fora (`FalhaAutenticacaoException`) vira 500, não 503.
- `infra-postgres/src/main/resources/db/migration/V21__autenticar_agente.sql:18,32` — política `using (true)` para o papel `fiscal_autenticador` e uma função `security definer` dele. É o único ponto que lê `agente` sem tenant fixado. Vale ler com calma (mesmo molde da V11).
- `ingest-push/src/main/java/br/com/doc/ingest/push/DescompactadorZip.java:62-76` — o teto total (200 MiB) é contado enquanto lê, mas tudo fica em memória. O limite por XML (5 MiB) só é checado depois, em `ProcessadorRecebimento.java:73`.
- `ingest-push/src/main/java/br/com/doc/ingest/push/XmlPushSeguro.java:24` — `newDefaultFactory()` foi escolhido de propósito: com Woodstox no classpath, `newFactory()` ignorava os limites `jdk.xml.*`.
- `infra-postgres/src/main/java/br/com/doc/ingest/infra/postgres/JdbiRecebimentos.java:56` — a idempotência vem de `on conflict do nothing` + releitura. O teste com 8 threads cobre o caso.

## Invariantes tocadas
| Invariante (CLAUDE.md §2.2) | Teste que cobre |
|---|---|
| 5 · grave primeiro | `ReceberArquivoUseCaseTest.blobGravadoAntesDoRegistro`, `.falhaNoBlobNaoRegistraRecebimento`; `CaosIngestaoTest`; `ReceberArquivoPropriedadesTest` |
| 6 · append-only | `RecebimentoEsquemaTest` (UPDATE/DELETE recusados, sem grant) |
| 7 · blob imutável, chave com sha256 | `ReceberArquivoUseCaseTest.chaveDoBlobTemTenantDataESha256` |
| 9 · push não confiável | `ClassificadorPushTest` (DOCTYPE, XXE, billion laughs, profundidade, malformado), `DescompactadorZipTest` + `DescompactadorZipPropriedadesTest`, `IngestaoControllerTest` (401, 413, 415) |
| 13 · nada de segredo em log | `IngestaoControllerTest.respostaDeErroNaoEcoaConteudoNemToken`, `ClassificadorPushTest.motivoNaoEcoaConteudo`, `CredencialAgenteTest`, `JdbiAutenticadorIngestaoTest` |
| 14 · sem SEFAZ | só Testcontainers locais e fakes |
| RLS (§13) | `RecebimentoRlsTest`, `TodaTabelaComTenantIdTemRlsTest` |

## Decisões do agente nesta subetapa
- DA-70: token opaco `fia_` + SHA-256 no banco; filtro próprio, sem Spring Security
- DA-71: `recebimento` imutável; status em `recebimento_resultado`, append-only (desvio consciente da §8)
- DA-72: Spring Boot 3.5 + BOM só no `app-api`
- DA-73: limites (50 MiB de corpo, 5 MiB por XML, profundidade 64, 10 000 entradas, 200 MiB no total, razão 100); ZIP aninhado é recusado
- DA-74: numeração das migrações (V20/V21)
- DA-75: metadados em cabeçalhos percent-encoded; blob órfão no reenvio em outro dia
- DA-83/84/85: divisão de passos; um item ruim rejeita o pacote inteiro; V23 com índice único parcial

## O que NÃO foi feito
- Validação de assinatura, CNPJ emitente ∈ agente, `Confianca`, `ACEITO`/`DUPLICADO` e catálogo: ficam para a E5-S03.
- Não existe **laço consumidor** do outbox para `push.recebidos`. O `ProcessadorRecebimento` só roda nos testes; a composição do worker vem depois.
- O `app-api` não tem bean de `BlobStore` (sem S3 real) e **não sobe sozinho**. Fica para a E3-S08/Fase 10.
- Ficam para depois: canal UPLOAD com credencial de tenant (ver `[DUVIDA] E5-S02`), EMAIL, ativação do agente por código, rate limit por agente, `GET /v1/ingestao/arquivos/{id}` (o `Location` aponta para um endpoint que ainda não existe) e antivírus.
- Os achados não bloqueantes do parecer (500 em cabeçalho inválido ou longo e em banco fora no filtro; ZIP em memória; duplicações) **não foram corrigidos**.

---
Para pedir mudanças: comente (no código ou aqui) e adicione o rótulo `pedir-mudancas`.
Para aprovar: faça o merge.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
