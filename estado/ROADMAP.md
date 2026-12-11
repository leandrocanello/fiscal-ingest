# ROADMAP — modo autônomo

> Lido e escrito pelo **script**. Você pode editar à vontade (no GitHub, branch `auto/estado`), por exemplo:
> marcar `[x]` uma subetapa HUMANO/DECISAO que você concluiu, ou trocar `[!]` por `[ ]`/`[~]` depois de destravar.
> O agente nunca marca `[x]`.
>
> Formato: `- [S] ID | TIPO | deps: A,B | título`
> Status: `[ ]` pendente · `[~]` em andamento · `[r]` PR aguardando revisão · `[c]` você pediu mudanças ·
> `[x]` aprovado (merge) · `[!]` bloqueado · `[h]` aguardando você (DECISAO/HUMANO preparado)
> Tipos: AUTO · AUTO+ (sensível: Opus + revisão forte) · RASCUNHO · DECISAO · HUMANO

## Etapa 1 — Saneamento (Fase 1.5)
- [x] E1-S01 | HUMANO   | deps: -      | build: wrapper, settings, arquivos recuperados (PR fase-1.5/build) — rodar ./gradlew test e mergear
- [x] E1-S02 | HUMANO   | deps: -      | docs alinhados à v2 (PR fase-1.5/docs) — revisar e mergear
- [x] E1-S03 | DECISAO  | deps: -      | decisões que destravam o agente (D1–D5: ADRs 025–029)
- [x] E1-S04 | AUTO     | deps: E1-S01 | ArchUnit: regra "domain não depende de nada"
- [x] E1-S05 | AUTO     | deps: E1-S01,E1-S03 | jqwik (ADR-026) + propriedades do que já existe (GapCalculator, TokenBucket, Nsu)
- [x] E1-S06 | AUTO+    | deps: E1-S05 | invariante 1: guarda + teste de propriedade de não-retrocesso no AvancarPonteiroUseCase (auditoria A4)

## Etapa 2 — Adapter NF-e Ambiente Nacional (Fase 2)
- [x] E2-S00 | AUTO     | deps: E1-S01,E1-S02 | remover CXF (javax) do adapter: HTTP + JAXB + Santuario (auditoria A9)
- [x] E2-S01 | RASCUNHO | deps: -      | docs/FONTES-OFICIAIS.md: rascunho com links do MOC/NTs para cada [VALIDAR] do CLAUDE.md §21
- [x] E2-S02 | DECISAO  | deps: E2-S01 | mapeamento de cStat (108/632/589) a partir das fontes oficiais (auditoria A1–A3)
- [x] E2-S03 | AUTO+    | deps: E2-S02 | aplicar o mapeamento decidido no CStatMapper (testes primeiro)
- [x] E2-S04 | AUTO     | deps: E1-S01 | porta BlobStore no domain + implementação em memória
- [x] E2-S05 | AUTO     | deps: E1-S01 | decode de docZip (base64+gzip) + classificador de schema + extração de metadados
- [x] E2-S06 | AUTO     | deps: E2-S05 | interface de transporte SOAP + montagem do envelope distDFeInt
- [x] E2-S07 | AUTO+    | deps: E2-S04,E2-S06,E2-S03 | buscarLote com WireMock (137/138/656/108/109/timeout/5xx/malformado)
- [x] E2-S08 | AUTO     | deps: E2-S07 | suíte de contrato do SourceAdapter (fake + nfe-nacional)
- [x] E2-S09 | AUTO     | deps: E2-S07 | buscarUm (consNSU) + consChNFe
- [x] E2-S10 | AUTO+    | deps: E1-S01 | Credencial = bytes do .pfx + senha; carregador (inclui legado) + SSLContext por certificado + cache
- [x] E2-S11 | AUTO+    | deps: E2-S10,E2-S01 | manifestar: evento 210210 + XML-DSig (com chave de teste gerada no teste)
- [x] E2-S14 | AUTO     | deps: -      | recuperar na main o código perdido: fim da E2-S05 (XXE, extrator) + E2-S08/E2-S09 (mergeados na branch empilhada)
- [x] E2-S15 | AUTO+    | deps: E2-S14 | Documento.blobRef → Optional<BlobRef> no domain; nfe e fake gravam o mesmo formato; tirar o gancho lerBlob do contrato
- [x] E2-S16 | AUTO     | deps: E2-S14 | cStat do consChNFe no CStatMapper (217/236/614–619/640/641/653/654 → definitivo; 593 → ErroAutenticacao; 252 → definitivo), testes primeiro
- [x] E1-S07 | AUTO+    | deps: -      | CNPJ alfanumérico (NT Conjunta 2025.001; produção desde 06/07/2026): `Cnpj` aceita raiz+ordem alfanuméricas e DV numérico, validação 100% no back-end; impacto em chave de acesso, certificado, extrator, banco
- [x] E2-S13 | AUTO+    | deps: E2-S07,E2-S11 | enviar o evento de manifestação (RecepcaoEvento SOAP) + mapear o retEvento
- [x] E2-S17 | AUTO     | deps: E2-S13 | harness de smoke em homologação (@Tag homologacao, fora do test; flag explícita; cursor local que recusa NSU menor) + truststore ICP-Brasil versionado e sobrescrevível
- [x] E3-S10 | AUTO     | deps: -      | main verde depois do merge da E3-S07 (integração feita sem rodar a suíte)
- [x] E2-S18 | AUTO     | deps: E2-S13 | gravar o evento de manifestação assinado no blob antes do envio (falha na gravação impede o envio)
- [h] E2-S12 | HUMANO   | deps: E2-S13,E2-S17 | smoke em homologação: distNSU, consChNFe, ciência, autXML

## Etapa 3 — Persistência e catálogo (Fase 3)
- [x] E3-S01 | AUTO     | deps: E1-S03 | JDBI + Flyway (ADR-025) + esquema base (tenant, empresa, estado_coleta, ledger_*)
- [x] E3-S02 | AUTO+    | deps: E3-S01 | CAS do cursor + testes de caos (dois fetchers, um avança)
- [x] E3-S03 | AUTO+    | deps: E3-S01 | RLS por tenant + teste "A não lê B"
- [x] E3-S04 | AUTO     | deps: E3-S01 | outbox transacional + relay (fila no Postgres)
- [x] E3-S05 | AUTO     | deps: E2-S04 | BlobStore S3 compatível com SeaweedFS nos testes (Testcontainers, tag fixa) + sha256 + idempotência + If-None-Match
- [x] E3-S06 | AUTO+    | deps: E3-S01 | catálogo: documento/arquivo/proveniência/documento_empresa
- [x] E3-S07 | AUTO+    | deps: E3-S06,E2-S05 | processor de parse + ROTEAMENTO PELO CONTEÚDO + quarentena
- [x] E3-S08 | AUTO     | deps: E3-S02..07 | ponta a ponta local: 1 CNPJ empresa + 1 CNPJ escritório (fake)
- [r] E4-S07 | AUTO+    | deps: E3-S08,E4-S03,E4-S06 | app-worker EXECUTÁVEL (Spring Boot só nos app-*, ADR-027): liga scheduler/claim + ColetorDeCnpj com o NfeNacionalAdapter real + cofre + S3 + Postgres + processador da outbox, tudo por configuração (URLs do AN por ambiente fora do código), health check e logs JSON (ADR-028); teste de subida com Testcontainers e adapter WireMock
- [ ] E4-S08 | AUTO     | deps: E4-S07 | docker-compose (Postgres + SeaweedFS + app-worker) + CLI para cadastrar tenant, empresa, consentimento e certificado (sem front) + guia "subir local e coletar em homologação" (prepara o smoke E2-S12)
- [ ] E3-S11 | AUTO+    | deps: E3-S08 | auditoria de NSU: recuperação automática de buracos no loop (GapCalculator + RecuperarGapUseCase via consNSU, respeitando o limite ~20/h e a inv. 1) + relatório de NSU por CNPJ consultado (faixa coletada, buracos abertos/recuperados, tentativas com erro, sem XML)
- [ ] E3-S12 | AUTO+    | deps: E3-S07 | catálogo: nota de SAÍDA conhecida só pela chave (vem nos eventos de saída do AN, sem XML) vira documento SO_CHAVE da empresa emitente; quando o XML chegar (agente/upload) o MESMO documento ganha o arquivo (inv. 8); relatório "chaves de saída sem XML" por empresa

## Etapa 4 — Scheduler, cofre, consentimento (Fase 4)
- [x] E4-S01 | AUTO     | deps: E3-S02 | claim SKIP LOCKED + lease + due_at + fairness por tenant
- [x] E4-S02 | AUTO+    | deps: E2-S10 | CofreDeCertificados local (envelope encryption) — sem segredo em log
- [x] E4-S03 | AUTO     | deps: E3-S01 | consentimento por finalidade + máquina de estados de estado_coleta
- [x] E4-S04 | AUTO     | deps: E4-S02 | alertas de vencimento + rotação sem perder cursor
- [ ] E4-S05 | AUTO     | deps: E4-S01..04 | simulação de N CNPJs sem nenhum 656
- [x] E4-S06 | AUTO+    | deps: E4-S02,E3-S03 | persistência do cofre: tabela certificado (tenant/empresa) + JdbiRepositorioCertificados + RLS

## Etapa 5 — Porta push + API de entrega (Fases 5 e 6)
- [x] E5-S01 | DECISAO  | deps: -      | framework HTTP dos app-*: Spring Boot só nos app-* (ADR-027)
- [x] E5-S02 | AUTO+    | deps: E3-S06,E5-S01 | POST /v1/ingestao/arquivos + parser seguro (XXE, zip bomb)
- [ ] E5-S03 | AUTO+    | deps: E5-S02 | validação de assinatura + confiança + CNPJ do agente
- [r] E5-S04 | AUTO+    | deps: E3-S04 | sequenciador do feed + teste de propriedade "sem buracos"
- [ ] E5-S05 | AUTO     | deps: E5-S04 | GET /v1/feed, /documentos, /xml + OpenAPI
- [ ] E5-S06 | AUTO+    | deps: E5-S05 | OAuth do integrador + autorização por empresa/escopo
- [ ] E5-S07 | AUTO+    | deps: E5-S06 | webhooks: HMAC, retentativa, reenvio, log de entregas
- [ ] E5-S08 | AUTO     | deps: E5-S07 | sandbox de integrador
- [ ] E5-S09 | AUTO+    | deps: E5-S02,E3-S12 | API do agente: ativação por código de uso único + credencial revogável + GET chaves de saída pendentes da empresa (para a busca dirigida no ERP)
- [ ] E5-S10 | AUTO     | deps: E5-S08 | módulo OPCIONAL infra-messaging-rabbitmq (ADR-033): relay outbox → RabbitMQ (quorum queues, DLQ, retentativa com atraso, ordem por CNPJ com single active consumer), Testcontainers, ligado por configuração; Postgres segue fonte da verdade (ADR-010); desligado = comportamento atual

## Etapa 6 — NFS-e nacional (ADN) — escopo de 08/12 (ADR-032)
- [ ] E6-S01 | HUMANO   | deps: -      | autor entrega a pesquisa da distribuição do ADN (links oficiais: endpoints, autenticação, NSU, schemas, limites); o Claude registra em docs/FONTES-OFICIAIS.md
- [ ] E6-S02 | AUTO+    | deps: E6-S01,E2-S08 | adapter NFS-e ADN (SourceAdapter): buscarLote por NSU com WireMock, mapeamento de retornos para Desfecho, contrato do SourceAdapter verde
- [ ] E6-S03 | AUTO+    | deps: E6-S02,E3-S07 | extrator de metadados da NFS-e + roteamento pelo conteúdo (prestador = SAÍDA, tomador = ENTRADA) no catálogo
- [ ] E6-S04 | HUMANO   | deps: E6-S02 | smoke da NFS-e ADN (fora do CI, flag explícita)

## Etapa 7 — Agente local (fiscal-agent, Go, repositório separado)
- [ ] E7-S01 | HUMANO   | deps: -      | criar o repositório fiscal-agent e decidir como o modo autônomo trabalha nele (mesmo motor ou outro)
- [ ] E7-S02 | RASCUNHO | deps: E7-S01,E5-S09 | design do agente v1: varredura da pasta do ERP + BUSCA DIRIGIDA pelas chaves de saída pendentes + envio idempotente (banco do ERP depois, por perfil)

## Fora do escopo por ora (ADR-032, 08/12)
CT-e, canal de e-mail, conectores estaduais e municipais. A infraestrutura continua genérica para recebê-los depois.
