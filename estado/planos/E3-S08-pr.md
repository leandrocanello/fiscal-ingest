## O que muda
Liga as peças da Fase 3 num fluxo real: claim → `ColetorDeCnpj` → `buscarLote` (fake, que já gravou o bruto) → ledger com `blob_ref`/`sha256`/`schema_doc` + CAS do cursor + outbox `docs.coletados` numa só transação → relay → `ConsumidorDocsColetados` → processor → catálogo ou quarentena.
O `Documento` passa a carregar `schema` (opaco) e `statusNsu` (decidido pelo adapter). Isso corrige o `"RES_NFE"`, que caía em `DESCARTADO`.
O ponta a ponta usa 1 empresa e 1 escritório (`autXML`) em dois ciclos, com Postgres real e blob em memória ou SeaweedFS, e tem testes de caos. Fecha o DoD da Fase 3 em modo local. A composição continua nos testes (DA-32).

## Olhar com atenção
- `app-worker/src/test/java/br/com/doc/ingest/worker/ponta/CaosPontaAPontaTest.java:84`: o modo estrito do fake é desligado no caso "queda entre buscar e confirmar". A plataforma relê o mesmo `ultNSU` que a SEFAZ já atendeu. Se a SEFAZ contar como consumido o que *entregou*, isso vira 656 em produção (inv. 1 × inv. 5). Ver DA-79 e a [DUVIDA] E3-S08 em PARA-VOCE. Merece validação em homologação (smoke E2-S12).
- `app-worker/src/main/java/br/com/doc/ingest/worker/coleta/ColetorDeCnpj.java:68-70`: no `Vazio` com `ultNsu` maior, o resultado da `confirmarLote` é ignorado. Um `ConflitoDeVersao` ou `RetrocessoRecusado` passa calado e o bloqueio é registrado mesmo assim.
- `app-worker/src/main/java/br/com/doc/ingest/worker/coleta/ColetorDeCnpj.java:62`: se o adapter ou a `confirmarLote` lançam, o coletor não libera o lease. A recuperação depende do lease expirar (o caos prova que funciona, mas o CNPJ fica parado até lá).
- `app-worker/src/main/java/br/com/doc/ingest/worker/coleta/ConsumidorDocsColetados.java:39`: um payload inválido ou de versão desconhecida lança e a mensagem fica pendente para sempre, travando a chave do CNPJ no relay. O risco é baixo (quem produz é o nosso codec, na mesma transação), mas sem DLQ não há saída.
- `infra-postgres/src/main/java/br/com/doc/ingest/infra/postgres/LedgerSql.java:28`: com `on conflict do nothing`, o primeiro insert vence. Um NSU registrado antes sem blob (GAP) nunca recebe `blob_ref` depois. Isso importa para a E3-S11.
- `adapter-fake/src/main/java/br/com/doc/ingest/adapter/fake/FakeSourceAdapter.java:81`: o status do NSU no fake vem de uma heurística pelo prefixo do schema. Só vale para o fake e não é regra fiscal.
- `adapter-nfe-nacional/src/main/java/br/com/doc/ingest/adapter/nfe/NfeNacionalAdapter.java:215`: schema desconhecido vira `DESCARTADO` no ledger, mas o blob é gravado e a mensagem segue para o processor.
- `domain/src/main/java/br/com/doc/ingest/domain/usecase/RecuperarGapUseCase.java:70`: `Ok` sem documento continua virando `BAIXADO`. É o comportamento antigo (`"COMPLETO"`), mas vale confirmar se faz sentido.

## Invariantes tocadas
| Invariante (CLAUDE.md §2.2) | Teste que cobre |
|---|---|
| 1 Não-retrocesso de NSU | `FakeSourceAdapterTest.modoEstritoDevolveLimiteSeCursorRecuar`, `ColetorDeCnpjTest.retrocessoRecusadoNaoConfirmaEAlerta`, `ColetorPropriedadesTest.cursorEnviadoAFonteNuncaRecua`, `PontaAPontaLocalTest.nenhumConsumoIndevidoEmDoisCiclos`; CAS: `NaoRetrocessoNoBancoTest` (intocado) |
| 2 Um CNPJ por vez | `CaosPontaAPontaTest.doisWorkersNoMesmoCnpjSoUmColeta`, `ColetorDeCnpjTest.conflitoDeVersaoParaSemRepetirAConsulta` |
| 3 XML fora do core | `CodecDocsColetadosTest.payloadNaoTemXml`, `ArquiteturaWorkerTest`, `ArquiteturaDominioTest` |
| 4 Sem `cStat` no core | `ArquiteturaDominioTest`, `ArquiteturaWorkerTest` |
| 5 Grave primeiro | `ColetorDeCnpjTest.documentoSemBlobNaoConfirma`, `JdbiNsuLedgerTest.gravaBlobShaESchema`, `CaosPontaAPontaTest.{quedaDepoisDeBuscarAntesDeConfirmarRelêSemPerda, consumidorFalhaUmaVezEReprocessa}` |
| 8 Um documento por tenant+chave | `PontaAPontaLocalTest.resumoECompletoViramUmDocumento`, `CaosPontaAPontaTest.relayRepublicaSemDuplicar` |
| 10 Atribuição pelo conteúdo | `PontaAPontaLocalTest.{saidaPeloAutXmlDoEscritorioVaiParaAEmpresa, clienteNaoCadastradoFicaEmQuarentena}` |
| 13 Sem segredo/dado em log | `ConsumidorDocsColetadosTest.falhaNaoEcoaPayload`, `CodecDocsColetadosTest.payloadInvalidoNaoEcoaConteudo` |
| 14 Sem SEFAZ real | só `FakeSourceAdapter`, XML sintético e Testcontainers |

Suíte inteira verde na branch: 1641 testes, 0 falhas, com Docker real.

## Decisões do agente nesta subetapa
- DA-65: Jackson só no `app-worker` para o payload de `docs.coletados`; o domínio fica sem Jackson.
- DA-66: escopo cortado (`ledger_tentativa`, `catalogo.mudancas`, estados `CERT_*` etc. foram para outras subetapas).
- DA-79: modo estrito do fake desligado só no caos de queda; a [DUVIDA] da releitura foi registrada em PARA-VOCE.

## O que NÃO foi feito
- `ledger_tentativa`, `chave_acesso`/`tentativa_id` no ledger e recuperação de buracos por `consNSU` → E3-S11 (DA-66).
- Publicar `catalogo.mudancas` → E5-S04.
- Estados `CERT_*`/`ERRO_DEFINITIVO`/`CONSENTIMENTO_REVOGADO`, consentimento `COLETA_DFE` e certificado do titular no fetcher → E4-S03/E4-S05/E4-S06. Hoje o coletor só devolve o resultado para quem chamou.
- Backoff exponencial com jitter e circuit breaker para `ServicoFora` → E4-S05/Fase 10. Aqui só há `retryApos` e uma pausa fixa.
- O "ALERTA CRÍTICO" do `LimiteAtingido` é só o tipo de retorno: ainda não há log nem métrica, que entram com o `app-*` de produção e a Fase 10.
- DLQ e aviso "cadastre o CNPJ X" ao tenant; o reprocesso continua manual.
- Composição de produção (`main`, Spring, docker-compose): não existe. O fluxo só roda montado nos testes.
- `NfeNacionalAdapter` real no ponta a ponta → smoke manual E2-S12 (humano).

---
Para pedir mudanças: comente (no código ou aqui) e adicione o rótulo `pedir-mudancas`.
Para aprovar: faça o merge.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
