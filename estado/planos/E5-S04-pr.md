## O que muda
O catálogo grava `catalogo.mudancas` no outbox na mesma transação do `registrar` (uma mensagem por empresa afetada, regra da DA-76).
O `SequenciadorFeed` (um `Publicador` do relay) grava essas mensagens no `feed` com `seq = último + 1`. A ordem vem do lock de um contador de linha única (V22, DA-77), e a idempotência, da chave da mensagem.
Porta de leitura `LeitorFeed` + `JdbiFeed` (`seq > desde`, com RLS por tenant), base do `GET /v1/feed` (E5-S05).
Teste de propriedade "feed sem buracos" com escritores e leitores concorrentes, prova por mutação (`nextval` falha) e caos relay → feed.
Inclui um `fix(main)` separado: migrations V14/V15 duplicadas na main e dublês do app-worker sem `estadoAtual` (DA-86).

## Olhar com atenção
- `infra-postgres/src/main/java/br/com/doc/ingest/infra/postgres/SequenciadorFeed.java:39` — o coração da inv. 11: lock do contador **antes** da checagem de idempotência (linha 41). Se alguém inverter a ordem ou trocar por `nextval`, abre buraco para o leitor.
- `infra-postgres/src/main/resources/db/migration/V17__certificado.sql` / `V18__certificados_vencendo.sql` (rename) e `V22__feed.sql` — renumeração feita pelo agente (DA-86), e a V22 entra depois da V23 já mergeada. Base nova migra bem; base local já migrada falha no `validate` do Flyway. Conferir se outra branch corrige o mesmo V14/V15.
- `infra-postgres/src/main/resources/db/migration/V22__feed.sql:46` — `fiscal_app` pode dar `update` livre em `feed_sequencia` (nada impede decremento). Se quiser, um trigger `new.ultimo > old.ultimo` resolve.
- `infra-postgres/src/main/java/br/com/doc/ingest/infra/postgres/JdbiCatalogo.java:73` — as empresas já vinculadas são lidas antes de inserir os vínculos novos; o documento já está travado (`for update`, linha 154). É isso que decide RECEBIDO × ATUALIZADO.
- `infra-postgres/src/test/java/br/com/doc/ingest/infra/postgres/CaosFeedTest.java:223` — DA-89: com a mesma instância de `Jdbi`, o item do feed entra na transação do relay. Os dois modos estão corretos; a escolha fica para o app-worker (E5-S05).
- `infra-postgres/src/test/java/br/com/doc/ingest/infra/postgres/SequenciadorIngenuoDetectadoTest.java:56` — teste probabilístico (até 20 rodadas para o ingênuo errar). Passou aqui; pode ficar instável em CI lento.

## Invariantes tocadas
| Invariante (CLAUDE.md §2.2) | Teste que cobre |
|---|---|
| 11 — feed sem buracos | `FeedSemBuracosPropriedadesTest.leitoresIntercaladosNuncaPulamItem`, `SequenciadorFeedTest.seqEhUltimoMaisUmSemBuraco`, `SequenciadorIngenuoDetectadoTest` (mutação), `CaosFeedTest` |
| 5 — grave primeiro / outbox na mesma TX (ADR-015) | `JdbiCatalogoMudancasTest.falhaNoRegistroNaoDeixaMensagem`, `SequenciadorFeedTest.republicacaoNaoDuplicaItem`, `CaosFeedTest.quedaDepoisDoFeedAntesDeMarcarPublicado` |
| 6 — append-only (feed, defesa em profundidade) | `FeedEsquemaTest.updateEDeleteRecusados`, `FeedEsquemaTest.papelAppSemUpdateDeleteNoFeed` |
| 8 — um documento canônico | `JdbiCatalogoMudancasTest.mesmaNotaPorDoisCanaisGeraUmRecebidoPorEmpresa` |
| Isolamento por tenant (§13) no feed | `FeedRlsTest`, `JdbiFeedTest.naoDevolveItemDeOutroTenant` |

## Decisões do agente nesta subetapa
- DA-76: regra RECEBIDO/ATUALIZADO por empresa; payload só com ids, enum e instante, JSON escrito à mão.
- DA-77: contador global de linha única no lugar de worker com lease (cumpre o "escritor único" da §11.3 dentro do banco).
- DA-78: `V22__feed.sql` com `origem_idempotencia unique`, FKs compostas, RLS forçada e append-only.
- DA-86: correção da main (V14/V15 duplicadas → V17/V18; dublês com `estadoAtual`).
- DA-87: 2 asserções do app-worker filtradas por `topico = 'docs.coletados'`.
- DA-88: `feed` incluído no truncate de limpeza de 2 testes de propriedade.
- DA-89: caos testado com `Jdbi` separado e com o mesmo `Jdbi` para o relay e o sequenciador.

## O que NÃO foi feito
- `GET /v1/feed`, documentos/XML e OpenAPI → E5-S05 (aqui só a porta e o `JdbiFeed`).
- Filtro por integrador/autorização vigente (inv. 12) → E5-S06. **Por enquanto o `LeitorFeed` devolve tudo do tenant.**
- Outbox `webhook.entregas` na transação do feed → E5-S07.
- Roteamento de tópicos no relay do app-worker (hoje o sequenciador recusa outro tópico) e escolha "mesmo Jdbi ou não" → E5-S05.
- Mudança só de proveniência não gera item (DA-76); expurgo do feed → Fase 10.
- O contador serializa todos os tenants; particionar só com medição (ADR-021).

---
Para pedir mudanças: comente (no código ou aqui) e adicione o rótulo `pedir-mudancas`.
Para aprovar: faça o merge.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
