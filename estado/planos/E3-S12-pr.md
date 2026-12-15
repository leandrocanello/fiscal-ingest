## O que muda
- Nova situação `SO_CHAVE`, a menor da ordem. Um evento sem cancelamento (CC-e, manifestação) agora gera `SO_CHAVE` em vez de `SO_RESUMO`. O evento de saída do AN vira documento SO_CHAVE da emitente, com vínculo SAÍDA. Migration V25 ajusta o check.
- Quando o XML completo chega depois por push (agente/upload), entra no **mesmo** documento (inv. 8). Só sobe a situação se não for `DECLARADO` (inv. 9).
- Nova porta `ConsultaChavesSaidaSemXml` + `JdbiChavesSaidaSemXml`: "chaves de saída sem XML confiável" por empresa, paginada por keyset, com RLS. `ChaveAcesso` ganha `serie()` e `numero()`.
- Traz o `ada18e3`, cherry-pick do conserto da main (V14/V15 duplicadas → V17/V18; dublês com `estadoAtual`), igual ao da E5-S04 (DA-106).

## Olhar com atenção
- `infra-postgres/src/main/java/br/com/doc/ingest/infra/postgres/JdbiChavesSaidaSemXml.java:32` — o `not exists` define o que é "ter XML": COMPLETO com proveniência ≠ `DECLARADO` (DA-104). É a regra de negócio que a E5-S09 vai expor ao agente.
- `infra-postgres/src/main/java/br/com/doc/ingest/infra/postgres/JdbiChavesSaidaSemXml.java:55` — `xml_so_declarado` é apenas "existe COMPLETO", e só está correto porque está dentro de PENDENTES. Depende de todo arquivo ter proveniência (mesma transação). Sem `explain` registrado: há subconsultas correlacionadas por linha.
- `adapter-nfe-nacional/src/main/java/br/com/doc/ingest/adapter/nfe/doczip/SituacaoNfe.java:52` — muda o comportamento para **todo** evento sem cancelamento, inclusive os de entrada. Na fusão não há efeito (SO_CHAVE < SO_RESUMO), mas documentos antigos criados só por evento continuam `SO_RESUMO` até um reprocessamento.
- `domain/src/main/java/br/com/doc/ingest/domain/catalogo/SituacaoDocumento.java:8` — a ordem do enum é a regra da fusão (DA-27). `SO_CHAVE` precisa continuar em primeiro.
- `infra-postgres/src/main/resources/db/migration/V17__certificado.sql` / `V18__...` — renomeação vinda do cherry-pick. Conferir a ordem de merge com E5-S04 e E4-S07, que tem uma versão diferente dos dublês, e a numeração V22/V24 reservada (DA-74).

## Invariantes tocadas
| Invariante (CLAUDE.md §2.2) | Teste que cobre |
|---|---|
| 8 — um documento por (tenant, chave) | `JdbiCatalogoTest.xmlPushDepoisDaChaveDeSaidaCaiNoMesmoDocumento`, `CatalogoPropriedadesTest.chaveDeSaidaEXmlPushEmQualquerOrdemViramUmDocumento`, `CaosCatalogoTest.eventoDeSaidaEXmlPushConcorrentesCriamUmDocumento` |
| 9 — push não confiável | `JdbiCatalogoTest.xmlPushDeclaradoNaoTiraDocumentoDeSoChave`, `JdbiChavesSaidaSemXmlTest.completoSoDeclaradoContinuaNaListaComMarca` |
| 10 — atribuição pelo conteúdo | `ProcessadorColetadoIntegracaoTest.eventoDeSaidaSemXmlViraSoChaveDaEmitente` |
| 6 — append-only | `JdbiCatalogoTest.xmlPushDepoisDaChaveDeSaidaCaiNoMesmoDocumento` (arquivo e proveniência do evento intactos); triggers em `CatalogoAppendOnlyTest` |
| 3 e 13 — sem XML/dado pessoal | `ChaveSaidaSemXmlTest.naoTemBytesNemBlobRefNemDestinatario`, `toStringNaoExpoeAChave` |
| RLS (§13) | `ChavesSaidaSemXmlRlsTest.{tenantBNaoVeChavesDoTenantA, semTenantNaTransacaoDevolveVazio}` |

## Decisões do agente nesta subetapa
- DA-103: `SO_CHAVE` entra como valor de `SituacaoDocumento` (o primeiro da ordem). "Sem XML" é decidido pelos arquivos, não pela situação. Série e número vêm da chave.
- DA-104: a chave sai da lista só com COMPLETO de confiança ≠ `DECLARADO` (o só declarado fica com marca). Paginação keyset por `documento.id`.
- DA-105: a V25 entrou já no passo 1 (o `CatalogoEsquemaTest` insere todo valor do enum).
- DA-106: cherry-pick do conserto da main (`ada18e3`) para a suíte ficar verde.

## O que NÃO foi feito
- O push (`ProcessadorRecebimento`) não está ligado ao catálogo: é da E5-S03. A inv. 8 foi provada no nível da porta `Catalogo`.
- O relatório não está exposto em API/CLI (E5-S09 / E4-S08).
- Não há migração de dados: documentos antigos criados por evento seguem `SO_RESUMO` até reprocessar.
- `explain` da consulta não registrado; não foi criado índice novo.
- `ParserDfeNfe` ainda recusa emitente com CNPJ alfanumérico (PARA-VOCE [DUVIDA] E3-S12).
- Lacuna de numeração e cruzamento entre canais ficam para a Fase 8.

---
Para pedir mudanças: comente (no código ou aqui) e adicione o rótulo `pedir-mudancas`.
Para aprovar: faça o merge.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
