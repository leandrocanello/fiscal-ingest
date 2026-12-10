## O que muda
Consentimento por finalidade (`COLETA_DFE`, `CIENCIA_AUTOMATICA`, `ENTREGA_INTEGRADOR`, `CREDITO`) como dado append-only com RLS (V14), com vigência calculada no domínio (`Consentimento.vigenteEm`) e conferida na hora do uso.
Consulta "a coleta deste CNPJ está consentida?", que funciona sem tenant: é uma função `security definer` do papel `fiscal_roteador` e devolve só um booleano (V15).
Máquina de estados do `estado_coleta` como regra pura (`MaquinaEstadosColeta`: matriz + prioridade), aplicada por transição condicional (`where estado = :de`). Cada mudança grava uma linha em `estado_coleta_transicao` (V16).
`ReavaliarColetaUseCase`: revogar leva a chave a `CONSENTIMENTO_REVOGADO`, e um certificado vencido leva a `CERT_VENCIDO`. O claim da E4-S01 já só pega `ATIVO`.

## Olhar com atenção
- `infra-postgres/src/main/resources/db/migration/V15__coleta_consentida.sql:40` — função `security definer` que lê consentimento de **todos** os tenants (D1 (a): basta um tenant). Confira o `search_path` fixo, o `revoke from public` (:58) e se as políticas `using (true)` restritas a `fiscal_roteador` (:32–33) são o vazamento mínimo aceitável.
- `infra-postgres/src/main/resources/db/migration/V15__coleta_consentida.sql:45` — repete em SQL a regra de vigência de `Consentimento.vigenteEm`. São duas implementações que precisam andar juntas, e a divergência abaixo mostra o risco.
- `domain/src/main/java/br/com/doc/ingest/domain/consentimento/Consentimento.java:46` — lança exceção se `revogado_em < concedido_em`. Com relógios defasados entre instâncias, uma linha assim pode ser gravada (o banco não tem `check`), e como é append-only não dá para corrigir: `JdbiConsentimentos.vigente` passaria a falhar para aquela empresa. A V15 trata o mesmo caso como revogado. Recomendo corrigir numa subetapa futura (`greatest(concedido_em, agora)` no `revogar` ou um `check`).
- `infra-postgres/src/main/java/br/com/doc/ingest/infra/postgres/JdbiConsentimentos.java:57` — a linha de revogação copia a concessão e usa `concedido_por` para guardar o autor da revogação (DA-50). Decida se a semântica dessa coluna está aceitável.
- `infra-postgres/src/main/java/br/com/doc/ingest/infra/postgres/JdbiTransicoesColeta.java:50` — é o único `update` de `estado`. Ele não toca cursor, versão, lease nem `bloqueado_ate` (inv. 1/2). Por isso a revogação **não interrompe** um lease em andamento: só barra o próximo claim.
- `infra-postgres/src/test/java/br/com/doc/ingest/infra/postgres/TodaTabelaComTenantIdTemRlsTest.java:28` — teste antigo alterado: `estado_coleta_transicao` entra na lista de tabelas sem tenant (D3 (a)).

## Invariantes tocadas
| Invariante (CLAUDE.md §2.2) | Teste que cobre |
|---|---|
| 1 Não-retrocesso de NSU | `JdbiTransicoesColetaTest.transicaoNaoMexeEmCursorVersaoLeaseNemBloqueio`, `CaosTransicaoConcorrenteTest.transicaoEConfirmarLoteAoMesmoTempoNaoPerdemCursor`, `TransicoesColetaPropriedadesTest.transicaoNuncaMudaCursorNemVersao` |
| 2 Um CNPJ por vez | não piora (lease intocado); `CaosDoisFetchersTest` verde |
| 6 Append-only | `ConsentimentoEsquemaTest.updateEDeleteSaoRecusados`, `TransicaoColetaEsquemaTest.updateEDeleteSaoRecusados`, `papelDaAplicacaoSoTemSelectEInsert` (nos dois) |
| 13 Sem segredo em log/exceção | `JdbiConsentimentosTest.falhaNaoExpoeParametros` |
| §13 RLS (A não lê B) | `ConsentimentoRlsTest`, `ColetaConsentidaTest.semTenantFiscalAppNaoLeConsentimento`, `TodaTabelaComTenantIdTemRlsTest` |

## Decisões do agente nesta subetapa
- DA-50: a revogação é uma nova linha com `revoga_id` (FK composta com o tenant, no máximo uma por concessão). Vigência: `concedido_em <= t < valido_ate` e nenhuma revogação com `revogado_em <= t`.
- DA-51: `BLOQUEADO_ATE` é derivado (`ATIVO` + `bloqueado_ate` no futuro) e nunca é gravado. A máquina recusa transição para ele.
- DA-52: prioridade `ERRO_DEFINITIVO` (só o operador tira) > `CONSENTIMENTO_REVOGADO` > `PAUSADO_PELO_CLIENTE` > `AGUARDANDO_CERTIFICADO` > `CERT_VENCIDO` > `ATIVO`. Transição para o mesmo estado é no-op, sem auditoria.
- Decisões do autor aplicadas: D1 (a), D2 (a), D3 (a) (`[DECISAO] E4-S03`, 2026-11-09).

## O que NÃO foi feito
- O filtro de consentimento dentro do claim e a reavaliação periódica (vencimento de `valido_ate`) ficam para a E4-S05/E4-S01b. Hoje alguém precisa chamar `ReavaliarColetaUseCase`.
- A tabela `certificado` e a escolha do certificado vigente ficam para a E4-S02b/E4-S04. A `SituacaoCertificado` chega pronta do chamador.
- O uso real de `CIENCIA_AUTOMATICA` e de `ENTREGA_INTEGRADOR` fica para a E2/E6. Por ora, são só valores do enum.
- A pausa e a retomada pelo portal, o painel com a trilha de transições e o expurgo depois da revogação ficaram fora do escopo.
- A revogação não interrompe um lease em andamento (ver acima).

---
Para pedir mudanças: comente (no código ou aqui) e adicione o rótulo `pedir-mudancas`.
Para aprovar: faça o merge.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
