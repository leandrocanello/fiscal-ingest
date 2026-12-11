## O que muda
- O `app-worker` passa a ser um executável Spring Boot (ADR-027). Ele compõe claim, `ColetaAutenticada` (certificado → cofre → `NfeNacionalAdapter` novo por coleta), S3, Postgres e o relay da outbox com `RoteadorOutbox`.
- Tudo vem de variável de ambiente, inclusive as URLs do AN por ambiente. Ambiente ligado sem URL, ou subida sem KEK, impede a subida.
- O worker tem health (`/actuator/health`, sem detalhes) e logs JSON logstash, com CNPJ mascarado no MDC.
- Nova migration `V24__certificado_da_coleta.sql`: função `security definer` que devolve só `(tenant_id, certificado_id)`.
- Primeiro commit (DA-86): renumera V14/V15 → V17/V18 e completa os dublês com `estadoAtual`. São os mesmos nomes da E5-S04.

## Olhar com atenção
- `infra-postgres/src/main/resources/db/migration/V24__certificado_da_coleta.sql:14` — é uma função `security definer` que lê `certificado` por cima da RLS. Confira o `search_path` fixo, o `revoke ... from public` e o retorno só de ids. A função **não** confere consentimento: a proteção vem do claim (`estado = 'ATIVO'`) e da máquina de estados da E4-S03.
- `app-worker/src/main/java/br/com/doc/ingest/worker/outbox/RoteadorOutbox.java:39` — tópico desconhecido lança exceção e a mensagem fica pendente (DA-94). **Ordem de merge:** quando a E5-S04 entrar, `catalogo.mudancas` fica pendente (e trava a própria chave no relay) até este roteador ganhar o ramo dela.
- `app-worker/src/main/java/br/com/doc/ingest/worker/coleta/ColetaAutenticada.java:70` — a credencial é zerada no `finally`. Se `autenticar` lançar exceção (ex.: `.pfx` corrompido), não há `liberar`: o lease fica preso até vencer (5 min por padrão) e o `LacoWorker` loga só o tipo da exceção. Nenhum teste fixa esse caso.
- `app-worker/src/main/java/br/com/doc/ingest/worker/config/ColetaConfig.java:129` — um adapter novo por coleta (DA-91), porque o `NfeNacionalAdapter` guarda o transporte da última `autenticar`. Se alguém trocar isso por um singleton, a inv. 2 e o certificado certo dependem do laço continuar em série.
- `app-worker/src/main/java/br/com/doc/ingest/worker/config/ProcessamentoConfig.java:43` — `Ambiente.PRODUCAO` fixo no `JdbiNsuLedger`, que aqui é usado só como localizador (ele pega o ambiente da chave da mensagem). Está correto, mas engana quem lê. Talvez valha um construtor só de leitura.
- `app-worker/src/main/java/br/com/doc/ingest/worker/config/KekDoAmbiente.java:40` — a KEK decodificada é zerada depois de entrar na `KekLocal`. Isso só é seguro porque o `Kek` clona o array. Conferi no código e nos testes ponta a ponta.
- `app-worker/src/main/resources/application.yml` — não tem URL nem segredo; ligue o ambiente e a URL só por `FISCAL_NFE_*`. A porta HTTP padrão é 8080 (`FISCAL_WORKER_PORTA`).

## Invariantes tocadas
| Invariante (CLAUDE.md §2.2) | Teste que cobre |
|---|---|
| 1 · Não-retrocesso de NSU | `ColetorPropriedadesTest` (intocado) + `ColetaPontaAPontaWorkerTest` (`ult_nsu` final ≥ inicial) |
| 2 · Um CNPJ por vez | `ColetaAutenticadaTest` (instâncias distintas de adapter) + `DoisWorkersMesmoCnpjTest` (AN nunca recebe consultas concorrentes; ledger sem duplicata) |
| 3/4 · XML e cStat fora do core | `ArquiteturaWorkerTest` ampliado (Spring, adapter, infra e certvault só em `worker.config`) |
| 5 · Grave primeiro | `S3ForaNaColetaTest` (S3 fora: cursor e ledger parados; volta sem perda e sem duplicata) |
| 7 · Blob imutável | `ColetaPontaAPontaWorkerTest` (objetos no SeaweedFS com sha256 na chave) |
| 13 · Sem segredo em log | `ColetaAutenticadaTest` (bytes zerados), `LogsJsonWorkerTest` (sem senha, sem `.pfx`, sem KEK, sem XML; CNPJ mascarado), `WorkerConfigSubidaTest` (falta de KEK sem o valor na mensagem), `HealthWorkerTest` (sem detalhes) |
| 14 · Sem SEFAZ real | `SemUrlDeSefazNoWorkerTest` (varre `app-worker/src/main/**`); todos os endpoints são WireMock HTTPS com mTLS |

Rodei `:app-worker:test` (204) e `:infra-postgres:test` (619) com `--rerun` na revisão: 0 falhas. O resto da suíte está verde (UP-TO-DATE).

## Decisões do agente nesta subetapa
- DA-90: função `certificado_da_coleta` (V24), `security definer` do `fiscal_vigia_certificado`, em vez de BYPASSRLS.
- DA-91: um `NfeNacionalAdapter` novo por coleta, com o mesmo `CacheSslContext`.
- DA-92: logs com o logging estruturado nativo do Boot 3.5 (logstash) e health por starter web + actuator, só `health`.
- DA-93: o worker não migra, entra com o login herdado de `fiscal_app` e lê a KEK de `FISCAL_COFRE_KEK_ID`/`_BASE64`.
- DA-94: `RoteadorOutbox` lança exceção para tópico desconhecido (a mensagem fica pendente, não é engolida).
- DA-95: a linha "coleta concluída" do `LacoWorker` subiu de `debug` para `info`.
- (DA-86, da E5-S04, foi reaplicada no primeiro commit.)

## O que NÃO foi feito
- docker-compose, CLI de cadastro, aplicação de migrations na subida e guia de homologação: ficam para a E4-S08.
- `ResultadoColeta` → `CERT_*`/`ERRO_DEFINITIVO`, `ReavaliarColetaUseCase` no laço e job de alertas de vencimento: fora do escopo.
- `catalogo.mudancas`/sequenciador no roteador: entra com a E5-S04 (ver "Olhar com atenção").
- Coleta paralela por virtual threads no ciclo, métricas Prometheus (Fase 10), cofre Vault/KMS.
- URL real de produção do AN: não está em `FONTES-OFICIAIS`, por isso só existe como variável de ambiente.

---
Para pedir mudanças: comente (no código ou aqui) e adicione o rótulo `pedir-mudancas`.
Para aprovar: faça o merge.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
