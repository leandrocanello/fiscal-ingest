# PARA VOCÊ — fila do humano

> O que só você pode fazer ou decidir. Responda **aqui mesmo** (edite no GitHub, branch `auto/estado`),
> abaixo de cada item, em "Resposta:". Depois ajuste o status no ROADMAP (ex.: `[h]` → `[x]`).
> Itens resolvidos podem ser movidos para o fim, em "Resolvidos".

## Resolvidos

- **E1-S01 / E1-S02** — PRs #1 e #2 mergeados pelo autor em 2026-10-21 (testes verdes no PC dele).
- **E1-S03 (D1–D5)** — 2026-10-21: D1 JDBI + Flyway (ADR-025) · D2 jqwik (ADR-026) ·
  D3 Spring Boot só nos `app-*` (ADR-027) · D4 SLF4J + Logback JSON, Grafana na Fase 10 (ADR-028) ·
  D5 duas janelas por dia, 08:00 e 13:00 (ADR-029).
- **[BLOQUEIO] E1-S05** — 2026-10-22: era bug do script (passo sem código); corrigido em `fix/passo-sem-codigo` e E1-S05 mergeada.
- **[DUVIDA] E2-S00** — 2026-10-22: CLAUDE.md §5 atualizado (sem CXF) no PR `ajustes/fila-e-docs`.
- **[DECISAO] E1-S06** — 2026-10-23: opção A + `enum MotivoAvanco`; igualdade em `Vazio` = não avançou. PR #15 mergeado em 2026-10-26.
- **[BLOQUEIO] E1-S06** — 2026-10-23: era o plano esperando a decisão; corrigido no script (PR #14).
- **[HUMANO] E2-S05** — 2026-10-26: PR #13 já estava mergeado; loop de REVISAR corrigido no script (PR #14).
- **[DECISAO] E2-S02** — 2026-10-26, autor, com base no MOC 7.0 (fonte oficial; `docs/FONTES-OFICIAIS.md`, PR #17):
  D1 (a) `108 → IndisponivelTemporario` (backoff), `109 → ServicoFora` · D2 (a) `632` ("fora de prazo", só consChNFe) →
  `IndisponivelDefinitivo("fora de prazo")` para aquela consulta, sem bloquear o CNPJ e sem retentar · D3 (a) `589 →
  IndisponivelDefinitivo("cursor inconsistente: NSU > maxNSU")`, sem nova variante de `Desfecho` · fallback: sim,
  `IndisponivelTemporario(5 min)` + log de alerta com o cStat bruto (sem XML).
- **[DUVIDA] E2-S01 (prazo de guarda)** — 2026-10-26, autor: **5 anos** (o que a lei exige do contribuinte; mínimo
  necessário para a LGPD). O prazo fica **configurável** na política de retenção; o expurgo é auditado.

### [DUVIDA] E2-S03 — 2026-10-27 — atualizar docs protegidos com o mapeamento de cStat decidido
- **O que é preciso:** a E2-S03 aplica no código a decisão E2-S02, mas `CLAUDE.md` §3.2 ("`632` → a confirmar"; `108`/`109` juntos)
  e `docs/ARCHITECTURE.md` §5.3 (l.168 e nota l.176–178) seguem desatualizados, e o agente não pode editá-los.
- **Opções:** (a) você atualiza os dois num PR `docs/` depois do merge da E2-S03; (b) deixar para a revisão geral de docs.
- **Recomendação:** (a) — texto sugerido: `108 → IndisponivelTemporario`, `109 → ServicoFora`, `632 (só consChNFe, fora de prazo)
  → IndisponivelDefinitivo`, `589 → IndisponivelDefinitivo (cursor inconsistente)`, desconhecido → `IndisponivelTemporario(5 min)` + alerta; fonte MOC 7.0.
- Resposta (2026-10-27, autor): (a) — Claude abre o PR `docs/` com CLAUDE.md §3.2 e ARCHITECTURE §5.3 atualizados.

### [DUVIDA] E2-S10 — 2026-10-27 — truststore ICP-Brasil para o mTLS com o AN
- **O que é preciso:** o servidor do AN usa certificado ICP-Brasil, que não está no `cacerts` do JDK. A E2-S10 deixa o
  `KeyStore` de confiança **injetado** (testes usam o do WireMock); falta decidir de onde vem o real.
- **Opções:** (a) arquivo de ACs ICP-Brasil (baixado do ITI) versionado em `adapter-nfe-nacional/src/main/resources` (é público, não é segredo);
  (b) caminho configurável por variável de ambiente; (c) as duas: (a) como padrão e (b) para sobrescrever.
- **Recomendação:** (c), validado no smoke E2-S12. Não bloqueia a E2-S10.
- Resposta (2026-10-27, autor): (c) — ACs ICP-Brasil (públicas, do ITI) versionadas como padrão + caminho por variável de ambiente para sobrescrever; validar no smoke E2-S12.

### [DECISAO] E2-S11 — 2026-10-27 — padrão da assinatura XML-DSig do evento de manifestação
- **O que é preciso:** a E2-S11 monta e assina o evento 210210 (Ciência). `docs/FONTES-OFICIAIS.md` item 7 deixou
  explicitamente "a decisão do algoritmo para a E2-S11, após conferência do autor"; só há fontes secundárias.
  Mudaria o XML gerado (e um erro só aparece na SEFAZ, como rejeição 297/298).
- **D1 — algoritmo:** (a) `rsa-sha1` + digest `sha1` (o que a NF-e usa historicamente, de memória); (b) `rsa-sha256` + digest
  `sha256` (resumo da SEF-SC, não confirmado); (c) **parâmetro** `AlgoritmoAssinatura {RSA_SHA1, RSA_SHA256}` no assinador,
  com o padrão escolhido por você. Prós de (c): troca em um lugar e o teste cobre os dois; contra: um enum a mais.
- **D2 — confirmar o resto do padrão** (de memória, fontes só secundárias): transforms `enveloped-signature` + C14N
  inclusivo `xml-c14n-20010315` (sem comentários), `Reference URI="#ID..."`, `KeyInfo/X509Data` só com o certificado do
  titular; `Id` do evento = `"ID" + tpEvento(6) + chNFe(44) + nSeqEvento(2 dígitos)`; `cOrgao=91` (AN), `versao="1.00"`,
  `verEvento="1.00"`, `descEvento="Ciencia da Operacao"` (sem acento), `dhEvento` com fuso (`AAAA-MM-DDThh:mm:ss-03:00`).
- **Roteiro:** abra o PDF do MOC 7.0 que você já tem, seção do "Padrão de Assinatura Digital" (cap. 4, perto do
  `nfeRecepcaoEvento`) e o leiaute do evento (`infEvento`); confira D1 e D2; registre a página em FONTES-OFICIAIS item 7
  (num PR `docs/`) e responda abaixo.
- **Recomendação:** D1 (c) com padrão = o que o MOC disser (provável `RSA_SHA1`); D2 como acima, com as constantes isoladas
  numa classe marcada [VALIDAR item 6/7] e conferidas no smoke E2-S12. Observação: o **envio** do evento (SOAP
  `RecepcaoEvento` + mapeamento do `retEvento`) ficou fora da E2-S11, porque o transporte da E2-S06 ainda não está na base;
  sugiro uma subetapa nova `E2-S11b` (AUTO+, deps E2-S07, E2-S11) no ROADMAP.
- Resposta (2026-10-27, autor): D1 (c) `AlgoritmoAssinatura {RSA_SHA1, RSA_SHA256}` com padrão **RSA_SHA1** — MOC 7.0 Tab. 4-2, p. 54–55 (rsa-sha1, digest sha1, enveloped + C14N `REC-xml-c14n-20010315`, EndCertOnly). D2 como proposto — confirmado no MOC 7.0 p. 100 (`Id` = "ID" + tpEvento + chave + nSeqEvento, 54 posições; `cOrgao` 91 = AN; `dhEvento` com TZD; `nSeqEvento` = 1); `descEvento` "Ciencia da Operacao" (Tab. 5-41, p. 113). Constantes isoladas com [VALIDAR item 6/7] para o smoke. Envio do evento: nova subetapa E2-S13.

### [DUVIDA] E2-S07 — 2026-10-28 — `ExtratorMetadados` (E2-S05) não está na `main`
- **O que é preciso:** os commits `79550f6`, `420e705` e `34558b3` (extrator de metadados de resNFe/procNFe/eventos) não estão no histórico da `main`, embora a E2-S05 esteja `[x]`. Na `main` há só `DocZipDecoder`/`ClassificadorSchema`.
- **Opções:** (a) recuperar o extrator numa subetapa curta (cherry-pick revisado) antes da E3-S07; (b) deixar o processor (E3-S07) extrair os metadados.
- **Recomendação:** (a). Não bloqueia a E2-S07: lá o `Documento.chave` fica vazio e a chave é extraída depois.
- Resposta (2026-10-29, Claude/autor): confirmado — 6 commits da E2-S05 nunca chegaram à `main` (PR #13 mergeado antes deles), e o mesmo aconteceu com E2-S08/E2-S09 (PRs #25/#26 entraram em `auto/E2-S07`). Tudo recuperado na branch `auto/E2-S14`; a subetapa E2-S14 só verifica e abre o PR.

### [DUVIDA] E2-S07 — 2026-10-28 — prefixo de tenant nas chaves `raw/pull/`
- **O que é preciso:** a §8.1 põe `{tenant}` em `raw/pull/...`, mas a coleta é por `(fonte, cnpj_consultado, ambiente)` e o adapter não conhece tenant (DA-13). Um mesmo CNPJ consultado pode servir mais de um tenant?
- **Opções:** (a) pull sem tenant (`raw/pull/{fonte}/{ambiente}/{cnpj}/...`), tenant só a partir do catálogo (`doc/{tenant}/...`); (b) levar tenant ao `ContextoConsulta` e ao estado de coleta.
- **Recomendação:** (a) agora (já aplicado na E2-S07, fácil de mudar) e ajustar a §8.1 num PR `docs/`.
- Resposta (2026-10-29, autor): (a) — bruto da coleta sem tenant (`raw/pull/{fonte}/{ambiente}/{cnpj}/...`), tenant só no catálogo. CLAUDE.md §8.1 corrigido no PR #28.

### [DUVIDA] E2-S08 — 2026-10-29 — formato de `Documento.blobRef` difere entre adapters
- **O que é preciso:** `Documento.blobRef` é `Optional<String>`. O fake grava `chave@sha256`; o `NfeNacionalAdapter` grava só a chave (sha no nome do arquivo). A suíte de contrato contorna com o gancho `lerBlob` por subclasse, mas o core/processor não saberá montar o `BlobRef` de forma uniforme.
- **Opções:** (a) `Documento.blobRef` passa a ser `Optional<BlobRef>` (mexe no domain; subetapa própria); (b) fixar convenção "só a chave" e o `BlobStore.ler` aceitar só a chave; (c) deixar como está até a E3 (processor).
- **Recomendação:** (a), antes da E3-S07; aí o gancho `lerBlob` some do contrato.
- Resposta (2026-10-29, autor): (a) — `Documento.blobRef` vira `Optional<BlobRef>`; subetapa E2-S15 (antes da E3-S07), e o gancho `lerBlob` sai do contrato.

### [DECISAO] E2-S09 — 2026-10-29 — cStat específicos do consChNFe (não bloqueia)
- **O que é preciso:** a Tab. 5-29 do MOC 7.0 (p. 96) lista rejeições do consChNFe que hoje caem no fallback decidido (`IndisponivelTemporario(5 min)` + alerta): `217` NF-e inexistente, `236`/`614`–`619` chave inválida, `252` ambiente divergente, `593` raiz do CNPJ difere do certificado, `640` interessado sem permissão, `641` NF-e indisponível para o emitente, `653`/`654` cancelada/denegada. Se o scheduler retentar a cada 5 min, gasta o limite de ~20/h dos pontuais.
- **Opções:** (a) `217`, `236`, `614`–`619`, `640`, `641`, `653`, `654` → `IndisponivelDefinitivo` (para aquela consulta, sem bloquear o CNPJ), `252`/`593` → `ErroAutenticacao`/`IndisponivelDefinitivo` (configuração); (b) manter o fallback e só alertar; (c) (a), mas confirmando antes os textos numa NT mais nova que o MOC de 2020.
- **Recomendação:** (a), em uma subetapa curta depois da E2-S09 (uma linha por código no `CStatMapper`, com teste). A E2-S09 segue com o fallback.
- Resposta (2026-10-29, autor): (a) — `217`, `236`, `614`–`619`, `640`, `641`, `653`, `654` → `IndisponivelDefinitivo` daquela consulta (sem bloquear o CNPJ); `593` (raiz do CNPJ ≠ certificado) → `ErroAutenticacao`; `252` (ambiente divergente) → `IndisponivelDefinitivo` (configuração). Fonte: MOC 7.0 Tab. 5-29, p. 96. Subetapa E2-S16.

### [DECISAO] E2-S13 — 2026-10-30 — envio do evento: contrato do RecepcaoEvento, mapeamento do retEvento e assinatura da porta `manifestar`
- **O que é preciso:** a E2-S13 envia o evento de Ciência (já montado e assinado na E2-S11) ao `NFeRecepcaoEvento` do AN e
  traduz a resposta para `Desfecho`. Os docs não registram o contrato SOAP do serviço nem os cStat da resposta
  (`docs/FONTES-OFICIAIS.md` só tem a distribuição e o leiaute de entrada, p. 100). Um erro aqui vira rejeição na SEFAZ ou,
  pior, retentativa que gasta limite. O plano fica parado até a resposta.
- **D1 — cStat → `Desfecho`** (de memória; conferir na tabela de validações do `NFeRecepcaoEvento` no MOC 7.0, logo depois da p. 100):
  - lote (`retEnvEvento`): `128` lote processado → olhar o `retEvento`; `108` → `IndisponivelTemporario`; `109` → `ServicoFora`;
    `656` → `LimiteAtingido(1h)`; demais rejeições do lote (schema etc.) → `IndisponivelDefinitivo`.
  - evento (`retEvento/infEvento`): `135` registrado e vinculado → `Ok`; `136` registrado, não vinculado → `Ok`;
    `573` duplicidade de evento → **`Ok`** (a ciência já existe; torna o envio idempotente); `650`/`655` (nota cancelada/denegada,
    ou ciência após manifestação conclusiva), `596` (fora de prazo), chave inexistente/inválida → `IndisponivelDefinitivo`
    (não retentar); `297`/`298` (assinatura) → `IndisponivelDefinitivo` + alerta (é bug nosso); autor ≠ certificado → `ErroAutenticacao`.
  - desconhecido → `IndisponivelTemporario(5 min)` + alerta com o código bruto (mesma regra da distribuição, E2-S02).
  - Opções: (a) como acima; (b) `573` → `IndisponivelDefinitivo` (trata duplicidade como erro); (c) (a) com os códigos ajustados ao MOC.
- **D2 — contrato SOAP** (constantes isoladas em `ContratoRecepcaoEvento`, como o `ContratoDistDfe`, marcadas [VALIDAR item 9]):
  namespace do WSDL `http://www.portalfiscal.inf.br/nfe/wsdl/NFeRecepcaoEvento4`, operação `nfeRecepcaoEvento`,
  `envEvento versao="1.00"`, `idLote` numérico até 15 dígitos, um evento por lote. A URL **não** entra no código (é injetada,
  como hoje). Opções: (a) estes valores; (b) os que o MOC trouxer.
- **D3 — porta e certificado:** (a) `SourceAdapter.manifestar(ContextoConsulta ctx, String chaveAcesso, TipoManifestacao tipo)
  → Optional<ManifestarResultado>` como **método default** que devolve `Optional.empty()` (o fake e a suíte de contrato não quebram);
  `ManifestarResultado(Desfecho desfecho, Optional<BlobRef> envelope)` (como o `BuscarLoteResultado`); `nSeqEvento` = 1 fixo;
  o adapter guarda em memória o `CertificadoCarregado` aberto no `autenticar` (o `SSLContext` já guarda a mesma chave privada).
  (b) `manifestar` recebe a `Credencial` a cada chamada (abre o .pfx toda vez; não guarda chave). A docs/ARCHITECTURE.md §5.5 cita
  `ReferenciaDocumento`, que não existe; com (a), a §5.5–5.6 precisa de um PR `docs/` seu depois do merge.
- **Roteiro:** abra o MOC 7.0 no capítulo do `NFeRecepcaoEvento` (perto da p. 100): confira a tabela de cStat do retorno (D1) e o
  WSDL/leiaute do `envEvento` (D2); anote as páginas em FONTES-OFICIAIS (item 6/9) num PR `docs/`; responda abaixo D1, D2, D3.
- **Recomendação:** D1 (c) partindo de (a), com `573 → Ok`; D2 (a), conferido no smoke E2-S12; D3 (a).
- Resposta (2026-11-03, autor): conforme a recomendação — D1 (c) partindo de (a), com `573 → Ok` ("sem complexidade desnecessária"); D2 (a), conferido no smoke E2-S12; D3 (a).

### [DECISAO] E3-S05 — 2026-10-30 — cliente S3 e imagem de teste do `BlobStore` MinIO
- **O que é preciso:** a E3-S05 cria o módulo `infra-blob-minio` (implementação real da porta `BlobStore`). Os docs dizem
  "MinIO/S3" e "Testcontainers MinIO" (ARCHITECTURE §7), mas **não escolhem a biblioteca cliente** nem como garantir a
  imutabilidade (inv. 7) com dois fetchers gravando a mesma chave. O plano fica parado até a resposta.
- **D1 — biblioteca cliente:**
  - (a) **AWS SDK for Java v2** (`software.amazon.awssdk:s3`, Apache-2.0) com `forcePathStyle` e endpoint configurável.
    Pró: neutro de fornecedor (MinIO, S3, Garage, Ceph…), suporta escrita condicional `If-None-Match: *` e
    `ChecksumSHA256` (o servidor confere o hash). Contra: dependência grande (netty/http-client; dá para usar o
    `url-connection-client` e excluir o netty).
  - (b) **MinIO Java SDK** (`io.minio:minio`, Apache-2.0). Pró: leve, API simples. Contra: amarra ao MinIO; o projeto
    MinIO comunitário entrou em modo de manutenção/sem imagens oficiais novas no fim de 2025 **[VALIDAR]**.
  - (c) HTTP cru (`java.net.http`) + assinatura SigV4 própria. Pró: zero dependência (como o SOAP). Contra: reinventa
    SigV4 — contraria §2.3 e é fonte de bug.
- **D2 — imagem do servidor nos testes:** (a) `minio/minio` com **tag fixa** (última `RELEASE.*` disponível, registrada
  num lugar só, como o Postgres na DA-11); (b) outro S3 compatível (ex.: Garage/SeaweedFS) se a imagem do MinIO sumir.
  O código não muda entre (a) e (b) se D1 = (a).
- **D3 — imutabilidade concorrente:** (a) `PUT` com `If-None-Match: *` (escrita condicional; quem perde recebe 412, lê o
  sha256 gravado e devolve o mesmo `BlobRef` ou lança `BlobConflitanteException`); (b) `HEAD` antes do `PUT` (tem janela
  de corrida: dois fetchers podem gravar conteúdos diferentes na mesma chave). Como a chave já contém o sha256 (DA-13),
  conflito real é quase impossível, mas a inv. 7 pede a garantia.
- **Roteiro:** confira na página do MinIO/Docker Hub se `minio/minio` ainda publica tags e qual a última; responda D1–D3
  abaixo. Se escolher D1 (b), avise se aceita depender do MinIO em produção.
- **Recomendação:** D1 (a) com `url-connection-client` · D2 (a) com tag fixa · D3 (a).
- Resposta (2026-11-03, autor): conforme a recomendação — D1 (a) com `url-connection-client`; D2 (a) com tag fixa; D3 (a).

### [DUVIDA] E3-S03/E3-S04 — 2026-11-02 — `outbox` quebra o meta-teste de RLS quando as duas forem mescladas (não bloqueia)
- **O que é preciso:** cada PR passa sozinho, mas juntos não: `TodaTabelaComTenantIdTemRlsTest.tabelasSemTenantSaoSoAsDeclaradas` (E3-S03) só aceita `tenant`, `estado_coleta`, `ledger_nsu`, `ledger_tentativa` e `flyway_schema_history`, e a E3-S04 cria `outbox` e `outbox_consumo` sem `tenant_id`. O teste foi lido, não executado com as duas branches juntas.
- **Opções:** (a) incluir as duas tabelas em `TABELAS_SEM_TENANT`, com comentário: o outbox é infraestrutura e a coleta nem tem tenant; (b) pôr `tenant_id` no outbox, mas as mensagens da coleta não têm tenant (§8.1).
- **Recomendação:** (a), no PR que for mesclado por último. Com a E3-S04 sem RLS, confira que o payload continua só com metadados.
- Resposta (2026-11-13, Claude): resolvido com (a) no PR #40 (mergeado em 09/11).
### [DECISAO] E3-S07 — 2026-11-03 — regras do roteamento que a §7.3 não fecha
- **O que é preciso:** o plano `planos/E3-S07.md` está pronto, mas parado no passo `[!]`. As três regras abaixo definem onde cada nota vai parar, e a §7.3, lida ao pé da letra, dá resultado errado nos dois fluxos principais. O plano assume as recomendações; outra resposta muda só os passos indicados nele.
- **D1 — resumo e evento não trazem o CNPJ da empresa destinatária.** O `resNFe` só traz o CNPJ do emitente (`ExtratorMetadados`: `resNFe/CNPJ`). Como a §7.3 manda usar "os CNPJs que eles trazem", todo resumo de entrada cairia em quarentena `SEM_EMPRESA`, com o aviso falso "cadastre o CNPJ X", e sem empresa a ciência não teria a quem atender (§3.3). No evento, o `CNPJ` é o do autor: num cancelamento feito pelo emitente, a regra daria ENTRADA para quem emitiu.
  - (a) **Resumo:** além do conteúdo, a empresa do `cnpj_consultado` recebe ENTRADA se for do tipo `EMPRESA` e não for a emitente. **Evento:** só o emitente, lido da chave de acesso, gera vínculo (SAÍDA); o autor é ignorado e os demais vínculos vêm da nota. Pró: o fluxo normal funciona; a §7.3 já dá ENTRADA a todos os destinatários do resumo (destinatário, transportador, autorizado). Contra: é exceção à inv. 10, que diz "nunca **só** pelo CNPJ que fez a consulta"; o vínculo não pode ser desfeito (`documento_empresa` não tem `delete`); e quem recebe resumo ainda é [VALIDAR] no smoke E2-S12.
  - (b) **Literal:** resumo sem empresa no conteúdo fica em quarentena até chegar o `procNFe`. Pró: inv. 10 sem exceção. Contra: o aviso falso é a regra, e a nota sem ciência nunca sai da quarentena, porque o XML só vem depois da manifestação.
  - (c) Como (b), mas com um motivo próprio `AGUARDANDO_XML`, sem aviso. Pró: não há vínculo inferido. Contra: a empresa continua sem ver o resumo no catálogo e na API, e a ciência fica sem empresa.
- **D2 — escritório no `autXML`.** Consultando com o certificado do escritório, o CNPJ dele **sempre** está no `autXML`. Ao pé da letra ("autorizado ∈ empresas → ENTRADA"), toda saída de cliente vira também ENTRADA do escritório, e a quarentena de "cliente não cadastrado" nunca dispara, o que contradiz a própria §7.3.
  - (a) `autXML` só gera vínculo para empresa do tipo `EMPRESA`. Empresa `ESCRITORIO` só é vinculada como emitente, destinatária ou transportadora. Pró: as saídas vão só para o cliente, e o não cadastrado cai em quarentena como a §7.3 quer. Contra: é uma exceção por tipo de empresa.
  - (b) Literal, com ENTRADA para o escritório. Contra: o integrador do escritório recebe as notas dos clientes como compras, e a quarentena morre.
  - (c) Nova direção `AUTORIZADO`. Pró: registra o fato. Contra: muda enum, esquema e contrato da API, sem uso hoje.
- **D3 — como descobrir os tenants de um CNPJ consultado.** O bruto e o ledger não têm tenant (§8.1, sua decisão de 2026-10-29), e a `empresa` terá RLS forçada (V5 da E3-S03). Mas o processor precisa perguntar "quais tenants têm esse CNPJ?" antes de ter um tenant. Assumo que a nota vai a **todos** os tenants ativos que têm o CNPJ consultado e a **nenhum outro**, mesmo que outro tenant tenha o emitente: ele não consultou nem autorizou esse certificado.
  - (a) Função `security definer` que devolve só os ids de tenant de um CNPJ, dona de um papel `nologin` novo, que tem uma política de leitura só para ele e `select` só nas colunas necessárias. Pró: privilégio mínimo, mesmo pool, sem listar empresas nem CNPJs. Contra: um papel e uma política a mais. A função precisa desse papel porque o `force` da RLS também vale para o dono da tabela.
  - (b) Segundo usuário/pool com `BYPASSRLS` para o processor. Pró: simples. Contra: uma falha ali lê todos os tenants, o que enfraquece a §13.
  - (c) Tabela nova `coleta_assinante (cnpj_consultado, ambiente, tenant_id)`, mantida no cadastro. Pró: explícita, e serve para o expurgo ("nenhum tenant ativo usa o CNPJ"). Contra: mais uma fonte de verdade para sincronizar com `empresa`, e ela mesma ainda precisaria de leitura sem tenant.
- **Roteiro:** responda D1–D3 abaixo. Se aceitar D1 (a), diga se a exceção à inv. 10 deve constar da §2.2/§7.3 (você atualiza o CLAUDE.md; o agente não edita). Depois troque a E3-S07 de `[h]` para `[~]` no ROADMAP. Vale conferir as premissas do D1 no smoke E2-S12, mas ele não precisa vir antes: o catálogo é reconstruível a partir do bruto.
- **Recomendação:** D1 (a) · D2 (a) · D3 (a).
- **Para ver junto (não exige decisão):** o outbox saiu desta subetapa e foi para a E3-S08, porque a E3-S04 não está nesta base. As migrations V10/V11 reforçam o achado 2 do revisor da E3-S06: mescle E3-S03 e E3-S04 **antes** da E3-S06, senão banco já migrado quebra.
- Resposta (2026-11-03, autor): conforme a recomendação — D1 (a), D2 (a), D3 (a). Autor: "é o mais complicado, mas pelas opções descritas não vejo caminho melhor por hora" — registrar como revisável quando o catálogo rodar com dados do smoke.

### [DECISAO] E4-S01 — 2026-11-03 — fairness por tenant numa coleta que não tem tenant
- **O que é preciso:** o plano `planos/E4-S01.md` está pronto, mas parado no passo `[!]`. A §6.5 pede "teto de claims por tenant", só que `estado_coleta` não tem tenant (sua decisão da §8.1, de 2026-10-29), um CNPJ pode servir a dois tenants e a `empresa` terá RLS forçada (V5 da E3-S03). Os docs não dizem como o scheduler descobre o tenant de cada chave. Claim, lease e `due_at` não dependem disso. A fairness não protege nenhuma invariante: ela é só operacional.
- **D1 — de onde vem o tenant da chave.**
  - (a) `empresa`, por `(cnpj, ambiente)`, pela função `tenants_do_cnpj_consultado` da E3-S07 (D3 (a) dela). Pró: um só mecanismo, sem nova fonte de verdade, e a função só expõe ids de tenant. Contra: depende da resposta à E3-S07 e da V11 na base; uma chamada por chave elegível a cada ciclo (medir na E4-S05).
  - (b) `estado_coleta.certificado_id` → `certificado.tenant_id`. Pró: quem paga é o dono do certificado usado, sem ambiguidade. Contra: espera a E4-S02, a coluna é nula em `AGUARDANDO_CERTIFICADO` e também precisa atravessar a RLS.
  - (c) Coluna de tenant em `estado_coleta`. Pró: SQL simples. Contra: contraria a §8.1 e não representa o CNPJ compartilhado.
- **D2 — CNPJ em dois tenants: quem gasta o teto.** A coleta é uma só nos dois casos.
  - (a) O menor `tenant_id` ativo. Pró: uma linha de SQL, determinístico, e pode mudar a qualquer hora, porque nada fica gravado. Contra: arbitrário, mas o caso é raro e só afeta o ritmo.
  - (b) Todos os tenants: a chave só sai se todos tiverem folga. Pró: conta exata. Contra: `row_number` não resolve, exige seleção gulosa, e um tenant cheio atrasa o outro.
- **D3 — chave sem empresa ativa em nenhum tenant.**
  - (a) Não é reivindicada; o cursor fica intacto e ela volta quando houver empresa. Pró: coerente com a §7.1 (sem consentimento, sem coleta) e não gasta consulta. Contra: enquanto ninguém a usa, documentos podem sair da janela de retenção do AN.
  - (b) É reivindicada sem contar em teto nenhum. Pró: não corre risco com a retenção. Contra: consulta com certificado sem nenhum tenant que responda por ela.
- **D4 — ordem de entrega.**
  - (a) Fatiar: a E4-S01 entrega claim, lease e `due_at` sem esperar nada, e os dois passos de fairness viram uma subetapa nova (sugestão: E4-S01b, deps E4-S01 e E3-S07). Pró: a E3-S08 e a E4-S05 não ficam presas à fila de PRs; até lá vale o `limite` global, sem risco enquanto não há produção. Contra: o critério "fairness" só fecha depois.
  - (b) Tudo junto: a E4-S01 espera a E3-S03 e a E3-S07 mescladas. Pró: subetapa inteira de uma vez. Contra: fica parada mais tempo.
- **Roteiro:** responda D1–D4 abaixo; responda junto com o D3 da E3-S07, porque D1 (a) depende dele. Depois troque a E4-S01 de `[h]` para `[~]` no ROADMAP. Se escolher D4 (a), crie também a linha da E4-S01b; o desenvolvedor pula os passos marcados "só se D4 = b". A E4-S01 usa a migration V12 (V10/V11 são da E3-S07).
- **Recomendação:** D1 (a) · D2 (a) · D3 (a) · D4 (a).
- Resposta (2026-11-03, autor): conforme a recomendação — D1 (a), D2 (a), D3 (a), D4 (a).

### [DUVIDA] E4-S02 — 2026-11-03 — quatro pontos do cofre (não bloqueiam)
- **O que é preciso:** o plano `planos/E4-S02.md` segue sem esperar resposta, com as escolhas das DA-35 e DA-36. Estes pontos ficam fora dele e pedem a sua decisão.
- **Q1 — persistência dos metadados.** A tabela `certificado` precisa de `tenant`/`empresa` (E3-S03, ainda sem merge). Sem ela, o cofre desta subetapa só tem repositório em memória e ainda não serve para produção. A E4-S04 também depende disso. (a) Criar a subetapa `E4-S02b | AUTO+ | deps: E4-S02,E3-S03`, com migration, `JdbiRepositorioCertificados` e RLS. (b) Incluir essa parte na E4-S04. **Recomendação:** (a).
- **Q2 — filial sem certificado próprio.** Pelo MOC, o e-CNPJ da matriz consulta as filiais de mesma raiz (FONTES item 8), mas a §7.4 exige CNPJ do certificado == titular, e o plano segue isso. Falta definir como nasce o `estado_coleta` da filial. (a) O certificado continua da matriz e a E4-S03 cria um estado por filial cadastrada, apontando para ele. (b) A filial vira titular com o certificado da matriz, afrouxando o cofre para "mesma raiz". **Recomendação:** (a), depois de conferir no smoke E2-S12.
- **Q3 — CNPJ alfanumérico.** `Cnpj` só aceita 14 dígitos. O nome do PDF da NT 2014.002 v1.40 indica CNPJ alfanumérico (FONTES item 8, texto não extraído). Hoje, um certificado assim seria recusado como `SEM_CNPJ`, e o resto do sistema também não o representaria. (a) Abrir uma subetapa transversal para o `Cnpj` antes de produção. (b) Esperar um caso real. **Recomendação:** (a), depois de conferir a NT na fonte primária.
- **Q4 — KEK em produção (§22, pergunta 2).** A porta aceita Vault ou KMS depois. Perdida a KEK local, nenhum certificado guardado abre: cada cliente precisa reenviar o seu. (a) Só KEK local por ora, por variável de ambiente, com backup fora do servidor documentado no runbook. (b) Definir já um KMS. **Recomendação:** (a), coerente com o self-host (ADR-008).
- **Para conferir (só você pode):** com um `.pfx` real, na sua máquina e fora do repositório, confirme o OID `2.16.76.1.3.3` e a codificação do valor (DA-36), de preferência no smoke E2-S12.
- Resposta (2026-11-09, autor): Q1 (a) → subetapa E4-S06 (tabela `certificado` + RLS) · Q2 (a), conferir no smoke · Q3 já é a E1-S07 · Q4 (a) KEK local por variável de ambiente, backup documentado.
### [HUMANO→AGENTE] E1-S07 — 2026-11-03 — CNPJ alfanumérico: o que o autor pediu
- **Pedido do autor:** "precisamos de CNPJ já validado para alfanumérico [...] validar isso 100% no back-end". A coluna `empresa.cnpj` já é texto (ok).
- **Fatos de partida (fonte secundária: Machado Meyer, resumo da NT Conjunta 2025.001 v1.00, de 08/05/2025):** 14 posições; 8 de raiz e 4 de ordem **alfanuméricas**, 2 DV **numéricos**; no DV, cada caractere vale (código ASCII − 48); homologação desde 06/04/2026, produção desde 06/07/2026; só para inscrições novas (os numéricos continuam válidos); a chave de acesso passa a aceitar letras nas 12 primeiras posições do CNPJ e o DV da chave segue a mesma lógica; o Encat pediu para excluir algumas letras (I, O, U, Q, F?), **sem confirmação**.
- **[VALIDAR]** pesos e módulo 11 do DV (a leitura usual é a mesma do CNPJ numérico: pesos 2–9 da direita para a esquerda) e a lista de letras permitidas — registrar a fonte em FONTES-OFICIAIS (item 8). Na dúvida, aceitar `[0-9A-Z]` maiúsculo e deixar a lista de letras proibidas como constante isolada.
- **Planejador:** cobrir no mínimo `Cnpj` (domínio, com propriedades jqwik: numéricos antigos continuam válidos; DV errado é sempre rejeitado; minúsculas/caracteres fora do alfabeto rejeitados ou normalizados — decidir e registrar em DA), `ChaveAcessoNfe` e o DV da chave, extração do CNPJ do certificado (OID 2.16.76.1.3.3), `ExtratorMetadados`, `ChavesBlobPull`, colunas e `CHECK` no Postgres, e máscara de CNPJ em log (inv. 13).
- Resposta: (autor) criar já, na frente das demais.

### [DUVIDA] E1-S07 → E4-S02 — 2026-11-04 — certificado alfanumérico e docs protegidos (não bloqueia)
- **Contexto:** o plano `planos/E1-S07.md` segue sem esperar resposta, com as escolhas das DA-37 e DA-38. O `ExtratorCnpjCertificado` só existe na branch `auto/E4-S02`, não na `main`, e recusa qualquer byte fora de `0`–`9`. Um certificado alfanumérico continuaria como `SEM_CNPJ`. Depois da E1-S07, um `otherName` com DV errado lançaria exceção em vez de devolver vazio.
- **Q1 — onde corrigir o extrator.**
  - (a) Na própria E4-S02, ao rebasear sobre a `main` depois da E1-S07: trocar o laço por `Cnpj.valido` e usar CNPJs de teste com DV certo. Pró: a correção entra junto com o código. Contra: a E4-S02 precisa esperar a E1-S07.
  - (b) Subetapa nova depois das duas. Pró: não mexe na E4-S02. Contra: a `main` fica com o extrator recusando esses certificados até lá.
  - **Recomendação:** (a).
- **Q2 — texto de docs protegidos.** O CLAUDE.md não cobre o formato. Sugestão para a §3.5: "CNPJ: `[A-Z0-9]{12}[0-9]{2}`, DV módulo 11 com valor = ASCII − 48 (NT Conjunta 2025.001); numéricos antigos continuam válidos". Só você edita.
- **Para conferir (só você pode):** se há versão da NT Conjunta 2025.001 posterior à v1.00 no portal da NF-e. Se confirmar letras vedadas, basta preencher `LETRAS_VEDADAS`. Para o achado de 2026-11-04: a NT 2014.002 v1.40 cita `OID=2.16.76.1.3.3` (regra A07), o que reforça a constante da DA-36.
- Resposta (2026-11-11, Claude/autor): Q1 resolvido na própria E1-S07 (2ª rodada de revisão corrigiu o `ExtratorCnpjCertificado`; PR #41 mergeado). Q2: texto entrou no CLAUDE.md §3.5 + ADR-031 (PR #42).
### [DECISAO] E1-S07 — 2026-11-04 — `main` com 2 testes vermelhos no infra-postgres (bloqueia "suíte verde")
- **O que é preciso:** autorizar a correção de 2 testes antigos. Eles quebraram no merge da E3-S04/E3-S06, não pela E1-S07. A `main` nem compilava esses testes (corrigido só com renomeação, DA-39). Como os testes de `infra-postgres` não rodavam, a falha não aparecia.
  - `MigracoesTest.aplicaV7ECriaOutboxEConsumo`: espera a última migration `7`, e já existe a `9`.
  - `TodaTabelaComTenantIdTemRlsTest.tabelasSemTenantSaoSoAsDeclaradas`: `outbox` e `outbox_consumo` não têm `tenant_id` e não estão em `TABELAS_SEM_TENANT`.
- **Por que não corrigi:** muda asserção de teste antigo, o que a regra só permite pelo plano. O segundo teste é guarda de RLS (§13): incluir tabelas na lista é decisão de segurança.
- **Opções:** (a) `MigracoesTest` passa a conferir que as tabelas existem, sem fixar a última versão, e as 2 tabelas entram na lista, se você confirmar que o outbox é mesmo sem tenant; (b) dar `tenant_id` e RLS ao outbox.
- **Recomendação:** (a), como passo do plano da E1-S07 ou numa correção direta na `main`. O `MigracoesTest` vai quebrar de novo com a V13 se continuar fixando a versão.
- **Efeito até lá (corrigido em 2026-11-04):** a E1-S07 está **parada**, sem nenhum código entregue. O texto anterior dizia que os passos terminariam com as 2 falhas, mas o `verificar.sh` reverte qualquer commit com a suíte vermelha: o passo 1 foi revertido às 08:13, junto com a renomeação da DA-39. Toda subetapa com base na `main` deve cair no mesmo problema.
- **Conferido em 2026-11-04, sem nenhuma alteração, em b839918 (igual a `origin/main`):** `./gradlew test` falha em `:infra-postgres:compileTestJava` (`CatalogoRlsTest.java:63: dataSourceComoApp(String) ... attempting to assign weaker access privileges`). As 2 falhas de asserção vêm do log da tentativa anterior, depois da renomeação; não as rodei de novo.
- **São 3 correções, não 2:** (1) renomear o helper do `CatalogoRlsTest` (DA-39, sem mudar asserção); (2) `MigracoesTest.aplicaV7ECriaOutboxEConsumo`; (3) `TodaTabelaComTenantIdTemRlsTest.TABELAS_SEM_TENANT`.
- **A favor da opção (a):** a §8 do CLAUDE.md define `outbox` sem `tenant_id`. Ela não cita `outbox_consumo` (V7): falta só você confirmar essa tabela.
- **Como destravar:** corrija as 3 na `main`, ou responda aqui autorizando (a) e inclua no plano um passo inicial com as 3 correções. Depois troque o `[!]` do passo 1 por `[ ]` e o status no ROADMAP de `[h]` ou `[!]` para `[~]`.
- **Problema no script (`autonomo/`, protegido, só você edita):** o papel manda marcar `[!]` e terminar sem commit, mas o `verificar.sh` trata isso como falha ("nenhum commit feito e nenhum passo fechado") e desfaz o `[!]` do plano. O desvio para `[h]` do `proxima-acao.sh` não chega a rodar. Assim, a E1-S07 deve repetir chamadas até `MAX_FALHAS` (3) e cair em `[BLOQUEIO]`. Sugestão: aceitar chamada sem commit quando o plano ganhou um `- [!]`.
- **Reconferido em 2026-11-04 (chamada 4 do dia):** sem resposta e `main` ainda em b839918; `:infra-postgres:compileTestJava` falha no mesmo ponto (`CatalogoRlsTest.java:63`). Nada mudou no código. Esta chamada também deve contar como falha no script, rumo ao `[BLOQUEIO]`.
- Resposta (2026-11-09, autor): (a) — as 3 correções foram feitas pelo Claude no PR #40 (`auto/E3-S09`); `outbox` e `outbox_consumo` confirmadas sem tenant.
### [BLOQUEIO] E1-S07 — 2026-11-04 — 3 falhas seguidas
Último motivo: nenhum commit feito e nenhum passo fechado no plano
Logs: `estado/logs/` (arquivos *-E1-S07-*.json). Para destravar: ajuste o plano `estado/planos/E1-S07.md`
ou responda aqui, e troque o status no ROADMAP de `[!]` para `[~]`.

### [DUVIDA] E2-S13 — 2026-11-04 — action do AN pode ser `nfeRecepcaoEventoNF` (não bloqueia)
- **O que é preciso:** D2 fixou a operação `nfeRecepcaoEvento`, e o código segue D2. Um usuário do [fórum ACBr (tópico 78871)](https://www.projetoacbr.com.br/forum/topic/78871-qual-%C3%A9-o-erro-do-meu-xml/) relata que, no endpoint nacional, a action documentada é `.../NFeRecepcaoEvento4/nfeRecepcaoEventoNF`. É relato de fórum, não fonte oficial, e o WSDL não foi aberto.
- **Opções:** (a) manter D2 e conferir no WSDL/smoke E2-S12; (b) trocar agora a constante `ContratoRecepcaoEvento.OPERACAO`.
- **Recomendação:** (a), conferindo o WSDL no roteiro do smoke. A troca é de uma linha mais o `ContratoRecepcaoEventoTest`. Ver também DA-41 (`nfeDadosMsg` direto no `Body`).
- Resposta (2026-11-09, autor): (a) — manter `nfeRecepcaoEvento` e conferir no WSDL durante o smoke.

### [DECISAO] E2-S13-EVENTO — 2026-11-04 — guardar o evento de manifestação assinado antes de enviar (não bloqueia)
- **O que é preciso:** o `manifestar` guarda só a resposta. Se ela se perde por timeout, não fica cópia do que foi declarado em nome do destinatário (§1.5 "guardar tudo", §3.3, §14).
- **Opções:** (a) gravar o evento assinado no blob antes do envio, em subetapa curta depois do merge; (b) deixar para a E4, junto com a auditoria de quem manifestou; (c) não guardar, pois a SEFAZ devolve o evento pela distribuição.
- **Recomendação:** (a), com falha na gravação impedindo o envio. Antes de ligar a manifestação na E4, a cópia precisa existir; (c) não cobre a falha de envio nem o que foi tentado.
- Resposta (2026-11-09, autor): (a) — subetapa E2-S18: gravar o evento assinado no blob antes do envio; falha na gravação impede o envio.

### [DECISAO] E3-S05-IMAGEM — 2026-11-09 — imagem MinIO da D2 não existe mais no Docker Hub (bloqueia E3-S05)
- **O que é preciso:** a D2 aceita (`minio/minio` com tag fixa) falha: `docker pull minio/minio` → "pull access denied/repository does not exist"; `quay.io/minio/minio:<tag>` e `:latest` → 401 UNAUTHORIZED (sem login). O módulo e o `MinioDisponivelTest` estavam prontos (Testcontainers 2.0.2: classe `org.testcontainers.containers.MinIOContainer`, não `.minio.`); só a imagem não baixa. Nada foi commitado; a árvore foi limpa.
- **Opções:** (a) você faz `docker login quay.io` (ou libera o acesso) e eu uso `quay.io/minio/minio:RELEASE.<tag fixa>`; (b) `chainguard/minio` (baixa aqui, mas só tem `latest` — quebra a tag fixa da DA-11); (c) espelhar a imagem num registry próprio com tag fixa; (d) trocar por outro S3 compatível (ex.: SeaweedFS, Garage) e rever os passos 3, 5 e 6 (o `If-None-Match` precisa ser suportado).
- **Recomendação:** (a) ou (c) — mantém MinIO e tag fixa. Depois, desmarque o `[!]` do passo 2 do plano.
- Resposta (2026-11-09, autor): o login no quay não resolve: o MinIO arquivou o projeto (abr/2026) e tirou as imagens (Docker Hub set/2026; quay 401). **Decisão: SeaweedFS com tag fixa** nos testes (e no futuro docker-compose). O `BlobStore` fica genérico "S3 compatível" (D1 mantido: AWS SDK + `url-connection-client`); o módulo pode se chamar `infra-blob-s3` em vez de `infra-blob-minio`. **Primeiro passo:** teste que confirma se o SeaweedFS honra `PUT` com `If-None-Match: *` (D3); se não honrar, parar com `[!]` e descrever alternativas antes de seguir. Replanejar a subetapa (plano antigo era de MinIO).

### [BLOQUEIO] E3-S05 — 2026-11-09 — 3 falhas seguidas
Último motivo: nenhum commit feito e nenhum passo fechado no plano
Logs: `estado/logs/` (arquivos *-E3-S05-*.json). Para destravar: ajuste o plano `estado/planos/E3-S05.md`
ou responda aqui, e troque o status no ROADMAP de `[!]` para `[~]`.

### [HUMANO] E2-S12 — 2026-11-09 — smoke em homologação: distNSU, consChNFe, ciência, autXML
- **O que é preciso:** confirmar contra o AN de **homologação** (tpAmb=2, sem valor fiscal) o que hoje só foi testado com
  WireMock e está marcado [VALIDAR]. É manual, fora do CI e com flag explícita (inv. 14). Só você pode fazer: exige A1
  ICP-Brasil **real** (em homologação não existe certificado "de teste") e notas emitidas em homologação.
- **Pré-requisitos que ainda faltam:**
  1. **E2-S13 mergeada** (está `[r]`): sem ela não há envio da ciência.
  2. **Não existe como rodar o adapter:** ainda não há `app-*` nem harness. Falta também o **truststore ICP-Brasil**
     decidido na E2-S10 (opção c), que não foi implementado (não há `src/main/resources` no adapter).
  3. Certificados: A1 de uma **empresa** (destinatária, que consulta e manifesta) e A1 do **escritório** (para o `autXML`).
- **D1 — como rodar o smoke:**
  - (a) **Subetapa AUTO nova `E2-S17`** (antes da E2-S12) que cria um teste JUnit `@Tag("homologacao")`, fora da task
    `test`, só rodado por `./gradlew :adapter-nfe-nacional:smokeHomologacao -Dsmoke.homologacao=true`. Ele lê o caminho do
    `.pfx`, a senha, o CNPJ, a UF e as URLs de variáveis de ambiente. Grava o cursor em `~/fiscal-smoke/cursor-<cnpj>.txt` e
    **recusa NSU menor** (inv. 1). Salva as respostas brutas em `~/fiscal-smoke/AAAA-MM-DD/`, fora do repositório. O agente
    escreve, mas nunca roda. Prós: usa o adapter de verdade (envelope, mapper, assinatura) e pode ser repetido. Contra:
    mais uma subetapa.
  - (b) `main` avulsa num módulo `smoke`. Prós: mais simples de chamar. Contras: código fora do padrão de teste e risco
    de virar app.
  - (c) Manual com SoapUI/curl. Prós: nada a codar. Contra: **não testa o nosso código**, só a SEFAZ.
- **D2 — truststore ICP-Brasil (já decidido em c, falta implementar):** (a) incluir na E2-S17 o arquivo das ACs públicas
  do ITI, versionado, com o caminho sobrescrito por variável de ambiente; (b) você baixa e aponta pela variável só no smoke.
- **D3 — de onde vêm as notas de teste:** (a) **emitir em homologação** pelo ERP/emissor de uma empresa sua, com
  `dest` = CNPJ da empresa-teste e `autXML` = CNPJ do escritório (o emitente precisa estar habilitado para homologação na
  SEFAZ da UF dele, [conferir]); (b) pedir a um parceiro que emita em homologação; (c) só `distNSU` vazio (`137`). Contra
  de (c): valida pouco, sem `138`, ciência nem `autXML`.
- **Recomendação:** D1 (a) · D2 (a) · D3 (a). Se faltar o A1 do escritório, faça o smoke parcial e deixe o `autXML` para
  depois (ADR-019 fica "validar em homologação").
- **Roteiro (depois da E2-S13 e da E2-S17 mergeadas):**
  1. **URLs de homologação:** confira no portal, em [Relação de Serviços Web](https://www.nfe.fazenda.gov.br/portal/webServices.aspx),
     as do Ambiente Nacional para `NFeDistribuicaoDFe` e `NFeRecepcaoEvento4`. A pista atual é
     `https://hom1.nfe.fazenda.gov.br/NFeDistribuicaoDFe/NFeDistribuicaoDFe.asmx` e `.../NFeRecepcaoEvento4/NFeRecepcaoEvento4.asmx`
     [conferir; FONTES item 9 tem `hom.` de 2014].
  2. **WSDL** (com mTLS): `read -s PFX_SENHA; curl --cert-type P12 --cert "empresa.pfx:$PFX_SENHA" "<URL>?wsdl" -o ~/fiscal-smoke/recepcao.wsdl`.
     Confira a **action**: `nfeRecepcaoEvento` ou `nfeRecepcaoEventoNF` (DÚVIDA E2-S13 acima). Confira também se o
     `nfeDadosMsg` vai direto no `Body` (DA-41). Faça o mesmo com o WSDL da distribuição (`nfeDistDFeInteresse`).
  3. **Truststore:** baixe as ACs no [repositório da ICP-Brasil (ITI)](https://www.gov.br/iti/pt-br/assuntos/repositorio)
     e confira se o handshake fecha sem `PKIX path building failed`.
  4. **Emita 1–2 NF-e em homologação** (D3). Anote as chaves num arquivo **local**.
  5. **distNSU com o A1 da empresa**, a partir de `ultNSU=0`. Espere `138` com `resNFe` (ou `137`). Depois de um `137`,
     **pare por 1h**: anote se o bloqueio aparece e quanto dura (FONTES itens 1 e 2). Anote também o comportamento com
     `ultNSU < maxNSU`.
  6. **consChNFe** com a chave emitida: espere `138` com `resNFe`. São no máximo ~20 por hora; não repita à toa.
  7. **Ciência (210210)** da mesma chave: espere `135`. **Reenvie uma vez:** espere `573` → `Ok` (idempotência decidida na
     E2-S13). Uma rejeição `297`/`298` indica erro nosso de assinatura (RSA_SHA1, C14N, `Id`): guarde o bruto.
  8. **distNSU de novo** a partir do último NSU salvo (o harness lê o arquivo): espere `procNFe` + `procEventoNFe` em NSU
     posterior. Confira a classificação, o `ExtratorMetadados` e a tabela `SituacaoNfe` (DA-33).
  9. **autXML:** distNSU com o A1 do **escritório**, a partir de 0. Espere o `procNFe` da nota emitida (FONTES item 5).
  10. (Opcional) distNSU com o A1 do **emitente**: ele recebe a ciência das próprias notas? (FONTES item 4).
  11. **Registro:** não commite nenhuma resposta bruta (são XML reais com CNPJ). Abra um PR `docs/` com
      `docs/SMOKE-HOMOLOGACAO.md` (data, passos, cStat obtidos, CNPJs mascarados) e atualize `docs/FONTES-OFICIAIS.md`
      nos itens 1, 2, 4, 5, 7 e 9. Responda abaixo com cada divergência, e eu abro as subetapas de correção. Depois
      marque a E2-S12 `[x]` no ROADMAP.
- **O que conferir (checklist):** URLs e actions (item 9) · `nfeDadosMsg` no `Body` (DA-41) · truststore · `137`/`138` e
  bloqueio de ~1h · `resNFe` → ciência → `procNFe` · `135`/`573` e campos do `retEvento` (DA-47/48) · RSA_SHA1/C14N/`Id`
  (item 7) · `autXML` (item 5) · eventos para o emitente (item 4) · `SituacaoNfe` (DA-33).
- Resposta (2026-11-09, autor): D1 (a) → subetapa E2-S17 (harness de smoke) · D2 (a) truststore ICP-Brasil versionado na E2-S17 · D3 (a). O smoke em si continua com o autor, quando tiver o A1.
### [DECISAO] E4-S03 — 2026-11-09 — consentimento numa coleta sem tenant e auditoria das transições
- **O que é preciso:** o plano `planos/E4-S03.md` está pronto, mas parado no passo `[!]`. A §7.1 diz "sem consentimento vigente, não há coleta", e o consentimento é **por empresa** (tem tenant). Só que o `estado_coleta` é **por CNPJ consultado, sem tenant** (§8.1, sua decisão de 2026-10-29), e um CNPJ pode servir a dois tenants. A §6.6 pede auditoria de toda transição, mas a `auditoria` da §8 tem `tenant_id`. As escolhas menores (revogação como linha nova, matriz de transições, `BLOQUEADO_ATE` derivado) ficaram nas DA-50 a DA-52.
- **D1 — CNPJ em dois tenants: quando a coleta está consentida.**
  - (a) Basta **um** tenant ativo, com empresa ativa daquele `(cnpj, ambiente)`, ter `COLETA_DFE` vigente. Pró: a coleta é uma só, e quem revogou deixa de receber pelo catálogo e pela entrega (inv. 10/12), sem tirar a coleta do outro. Contra: o certificado em uso pode ser justamente o do tenant que revogou. Mitigação: na E4-S04 (escolha do certificado vigente), só vale certificado de tenant com consentimento.
  - (b) Exige o consentimento do tenant **dono do certificado em uso** (`estado_coleta.certificado_id`). Pró: juridicamente exato. Contra: depende da tabela `certificado` (E4-S02b, ainda não planejada); até lá, a subetapa fica parada.
  - (c) **Qualquer** revogação para a coleta. Pró: o mais conservador. Contra: um tenant derruba a coleta do outro.
  - Mecanismo nos três: função `security definer` `coleta_consentida(cnpj, ambiente, agora)`, que só devolve booleano, no mesmo papel `fiscal_roteador` da V11 (E3-S07, D3 (a)), criado de forma idempotente se a V11 ainda não estiver na base.
- **D2 — o escritório consultando o próprio CNPJ precisa de `COLETA_DFE`?** A §7.1 exige consentimento para certificado de empresa usado **por terceiro**. O escritório, com o próprio certificado, não é terceiro dele mesmo, mas a plataforma é.
  - (a) Sim, todo titular, inclusive `ESCRITORIO` (evidência = termo de adesão). Pró: regra única, sem exceção por tipo, e a trilha fica completa. Contra: um passo a mais no cadastro do escritório.
  - (b) Só empresas do tipo `EMPRESA`. Pró: menos atrito. Contra: exceção por tipo, e a coleta do `autXML` fica sem registro de finalidade.
- **D3 — onde fica a auditoria das transições de `estado_coleta`.**
  - (a) Tabela própria append-only `estado_coleta_transicao` (`fonte, cnpj_consultado, ambiente, de, para, motivo, ator, ocorrido_em`), **sem tenant**, como `ledger_tentativa`. Ela entra em `TABELAS_SEM_TENANT` do `TodaTabelaComTenantIdTemRlsTest` (guarda de RLS da §13: por isso a decisão é sua). Pró: coerente com a §8.1; uma linha por transição. Contra: a §8 não lista a tabela, e o tenant não vê a trilha direto (precisa da mesma função de tenants do CNPJ).
  - (b) `auditoria` da §8 com `tenant_id` nulo. Contra: quebra a RLS (linha sem tenant fica invisível ou exige exceção na política).
  - (c) Uma linha de `auditoria` por tenant assinante. Pró: cada tenant vê a sua. Contra: N linhas por transição, e um tenant cadastrado depois não vê o histórico.
- **Roteiro:** responda D1–D3 abaixo. Se escolher D1 (b), crie antes a linha da E4-S02b (Q1 da `[DUVIDA] E4-S02`) e ponha-a nas deps da E4-S03. Depois troque a E4-S03 de `[h]` para `[~]` no ROADMAP. Se escolher D3 (a), considere citar a tabela na §8 do CLAUDE.md (só você edita). **Atenção:** enquanto a `[DECISAO] E1-S07` (testes do `infra-postgres` sem compilar na `main`) não for resolvida, esta subetapa também não fecha "suíte verde".
- **Recomendação:** D1 (a) · D2 (a) · D3 (a).
- Resposta (2026-11-09, autor): conforme a recomendação — D1 (a), D2 (a), D3 (a).
### [DECISAO] E3-S05-DOCS — 2026-11-11 — atualizar docs para `infra-blob-s3`
CLAUDE.md §19 e ARCHITECTURE ainda dizem `infra-blob-minio`/"MinIO". O módulo agora é `infra-blob-s3` (SeaweedFS 4.53 nos testes). Recomendação: trocar os nomes e registrar o ADR (arquivos que o agente não pode editar).
- Resposta (2026-11-11, Claude/autor): feito no PR #42 (CLAUDE.md §8.1/§15/§16/§19, ARCHITECTURE, ADR-030).

### [BLOQUEIO] E4-S03 — 2026-11-13 — 3 falhas seguidas
Último motivo: suíte vermelha (ver logs/ultimo-teste.log)
Logs: `estado/logs/` (arquivos *-E4-S03-*.json). Para destravar: ajuste o plano `estado/planos/E4-S03.md`
ou responda aqui, e troque o status no ROADMAP de `[!]` para `[~]`.

### [DUVIDA] E3-S10 — 2026-11-16 — `ParserDfeNfe` recusa CNPJ alfanumérico
- O que é: `adapter-nfe-nacional/.../doczip/ParserDfeNfe.java` (`cnpj(String)`) exige `\d{14}` antes de criar o `Cnpj`.
  Veio da E3-S07, escrita antes da E1-S07. Uma nota com emitente/dest alfanumérico vira `Invalido("CNPJ fora do formato")`.
- Não corrigi: a E3-S10 só deixa a main verde, sem comportamento novo.
- Recomendação: subetapa pequena (TDD) trocando a regex por `[A-Z0-9]{12}\d{2}` (ou só delegar ao `Cnpj`), com teste de
  procNFe alfanumérico no `ParserDfeNfeTest`.

### [BLOQUEIO] E4-S03 — 2026-11-16 — 3 falhas seguidas
Último motivo: suíte vermelha (ver logs/ultimo-teste.log)
Logs: `estado/logs/` (arquivos *-E4-S03-*.json). Para destravar: ajuste o plano `estado/planos/E4-S03.md`
ou responda aqui, e troque o status no ROADMAP de `[!]` para `[~]`.

### [BLOQUEIO] E3-S08 — 2026-11-16 — main vermelha, passo 1 do plano
- `./gradlew test` na base falha em `:adapter-nfe-nacional:compileTestJava`: `MetadadosDfeTest.java:22` chama `new MetadadosDfe(...)` com 15 argumentos, mas o record agora pede 17 (merge E3-S07 trouxe `feat(adapter-nfe): extrator lê versão e protocolo`, d8ee71f, sem atualizar o teste).
- Não corrigi aqui (o plano manda parar). Opções: (a) corrigir o teste na E3-S10/outra subetapa; (b) autorizar a E3-S08 a corrigir. Recomendo (a), pequeno ajuste no `MetadadosDfeTest`.

### [BLOQUEIO] E3-S08 — 2026-11-16 — 3 falhas seguidas
Último motivo: nenhum commit feito e nenhum passo fechado no plano
Logs: `estado/logs/` (arquivos *-E3-S08-*.json). Para destravar: ajuste o plano `estado/planos/E3-S08.md`
ou responda aqui, e troque o status no ROADMAP de `[!]` para `[~]`.

### [HUMANO] E4-S06 — 2026-11-16 — main ainda vermelha depois do passo 0: fixtures de CNPJ com DV inválido em 5 módulos
- O passo 0 da E4-S06 corrigiu a compilação do `MetadadosDfeTest` (17 componentes), o que destrava o `[BLOQUEIO] E3-S08` acima (a compilação passa).
- `./gradlew test --continue` ainda falha em 5 módulos. A causa parece ser a mesma em todos: fixtures com CNPJ de DV inválido (`IllegalArgumentException: CNPJ invalido ... DV`), recusadas pelo `Cnpj` com DV (E1-S07) depois dos merges. Exemplo: `ParserDfeNfeTest.java:27` `AUTOR = "22222222000122"` (o DV correto é `...000191`). Classes afetadas:
  - domain: `CertificadoVigenteTest`, `CertificadoVigentePropriedadesTest`
  - cert-vault: `RotacionarCertificadoUseCaseTest`, `VerificarVencimentosUseCaseTest`
  - infra-postgres: `JdbiCadastroEmpresasTest`, `TenantsDoCnpjConsultadoTest`
  - app-worker: `ProcessadorPropriedadesTest`, `ProcessadorColetadoIntegracaoTest`, `CaosProcessadorTest`
  - adapter-nfe-nacional: `ParserDfeNfeTest`
- Fora do escopo da E4-S06 (o plano só autoriza ajustar o construtor), e o plano B da Verificação (fechar com domain/cert-vault/infra-postgres/app-worker verdes) também não é possível. Opções: (a) subetapa curta "fix: fixtures de CNPJ com DV válido" antes de seguir a E4-S06; (b) autorizar a E4-S06 a corrigir as fixtures (só os valores, sem mexer nas asserções). Recomendo (a), feita logo em seguida: os próximos passos da E4-S06 tocam cert-vault/infra-postgres e não conseguem rodar a suíte verde.
- 2026-11-16 (2ª chamada): a `main` não mudou (c526332). Passo 0 marcado `[!]` no plano para não gerar outro revert. Para destravar: responda (a) ou (b), troque `[!]` por `[ ]` no plano e o status da E4-S06 no ROADMAP para `[~]`.

### [DUVIDA] E5-S02 — 2026-11-16 — credencial da porta push (não bloqueia)
- **O que é:** a E5-S02 implementa só o canal **AGENTE**, com token opaco guardado como SHA-256 em `agente.credencial_hash` (DA-70), atrás da porta `AutenticadorIngestao`. A §10.4 deixa "par de chaves ou token rotacionável" em aberto, e o **upload manual pelo tenant** (canal E, Fase 5) precisa de uma autenticação de usuário do tenant que ainda não existe.
- **Opções para o upload:** (a) o tenant gera, no portal, um token de API do mesmo tipo (tabela `credencial_tenant`); (b) login de usuário (OIDC/Spring Security) quando o front mínimo existir; (c) adiar o upload até a Fase 7, usando só o agente.
- **Recomendação:** (a) para destravar o canal E com o mesmo mecanismo, e (b) quando houver portal. Também vale confirmar o token na Fase 7 (ou trocar por par de chaves). Se quiser, crie uma subetapa "E5-S02b upload com token do tenant" no ROADMAP.
- Outras escolhas reversíveis da subetapa: DA-71 a DA-75 (recebimento imutável + resultado append-only, Spring Boot 3.5.x só no `app-api`, limites de ZIP, migration V20, corpo cru com 202/200).

### [BLOQUEIO] E5-S02 — 2026-11-16 — main vermelha, pré-condição do plano
- `./gradlew test` na base (c526332) falha em `:adapter-nfe-nacional:compileTestJava` (`MetadadosDfeTest.java:22`: 15 argumentos, o record pede 17). Depois disso ainda vêm as fixtures de CNPJ com DV inválido em 5 módulos (mesma causa do `[HUMANO] E4-S06`).
- Não corrigi aqui (o plano manda parar). Passo 1 marcado `[!]`. Para destravar: resolva o `[HUMANO] E4-S06` (recomendo a opção (a), subetapa curta de fixtures), troque `[!]` por `[ ]` no plano da E5-S02 e o status no ROADMAP para `[~]`.

### [BLOQUEIO] E5-S04 — 2026-11-16 — main vermelha, pré-condição do plano
- O plano da E5-S04 está pronto (`planos/E5-S04.md`, 8 passos; DA-76..78), mas a base é a mesma `main` c526332, que está vermelha também em `domain` e `infra-postgres`, os módulos que a subetapa toca (fixtures de CNPJ com DV inválido: mesma causa do `[HUMANO] E4-S06`). O 1º passo está marcado `[!]` para não gastar tentativas.
- Para destravar: resolva o `[HUMANO] E4-S06` (recomendo a opção (a), subetapa curta de fixtures), troque o `[!]` do plano por `[ ]` e o status da E5-S04 no ROADMAP para `[~]`.
- Para revisar à noite (sem bloquear): DA-77 troca o "worker único com lease" da §11.3 por um contador de linha única no Postgres (mesma garantia, comprovada por teste de propriedade e por um sequenciador ingênuo que falha). Se preferir o lease literal, diga antes do desenvolvimento.

### [RESOLVIDO] 2026-12-08 — agente parado desde 17/11
As 5 subetapas bloqueadas em 16/11 pela main vermelha (E3-S08, E4-S03, E4-S06, E5-S02, E5-S04) foram destravadas pelo Claude: a main ficou verde com o PR #47 (17/11). As branches delas apontavam para a main velha; o PR #49 faz o `branch.sh` atualizá-las sozinho.
- Resposta: (Claude) destravado; nada a decidir.

### [DUVIDA] E3-S08 — 2026-12-09 — reler o mesmo ultNSU após queda é seguro na SEFAZ?
Inv. 5 manda reler o lote se cair antes de confirmar; a §3.2 diz que pedir NSU já consumido gera 656. Se a SEFAZ considerar "consumido" o que foi *entregue* (não o que confirmamos), a releitura após queda pode bloquear o CNPJ. Preciso de validação em homologação/MOC. Recomendação: registrar em `FONTES-OFICIAIS.md` e, se for 656, guardar o lote bruto antes (já é o caso) e reprocessar do blob em vez de reconsultar.

### [DUVIDA] E5-S02 — 2026-12-11 — `:ingest-push:test` falhou uma vez na suíte inteira
- O que houve: na 1ª rodada de `./gradlew test`, só `:ingest-push:test` falhou (saída filtrada, sem relatório de falha de teste: provável crash/memória do worker com as bombas de ZIP rodando em paralelo aos Testcontainers). Isolado passou, e a suíte inteira com `--rerun-tasks` passou (49/49).
- Recomendação: se repetir, limitar `maxHeapSize`/`maxParallelForks` do teste do `ingest-push` ou reduzir a bomba de 300 MiB dos testes com padrões.
- Também: o `XmlSeguro` do adapter NF-e usa `XMLInputFactory.newFactory()` e pode ter o mesmo problema que o `XmlPushSeguro` tinha (Woodstox no classpath recusa `jdk.xml.*`); vale trocar por `newDefaultFactory()` numa subetapa própria.

### [HUMANO] E5-S04 — 2026-12-11 — main estava quebrada (V14/V15 duplicadas + dublês sem `estadoAtual`)
- O que houve: após os merges de E4-S03 e E4-S06, a main tinha duas `V14` e duas `V15` (Flyway recusa) e o `app-worker` não compilava os testes. Corrigi na branch `auto/E5-S04` (DA-86): `V17__certificado`, `V18__certificados_vencendo` e stubs nos dois dublês.
- Recomendação: ao mesclar, conferir se outro PR aberto (E5-S02: V20/V21/V23) não colide; considerar um check no CI que falhe com versão de migration duplicada.

### [DUVIDA] E5-S04 — 2026-12-11 — consumidor de docs.coletados "engole" catalogo.mudancas
- O que é: o `ConsumidorDocsColetados` ignora (retorna sem erro) mensagens de outro tópico, e o relay as marca como publicadas. Hoje não há relay ligado na produção, mas se alguém ligar o relay só com esse consumidor, as mudanças do catálogo nunca chegam ao feed (perda silenciosa para o integrador, inv. 11).
- Recomendação: no roteador de tópicos (fora do escopo da E5-S04; E3-S08/E5-S05), recusar tópico desconhecido (lançar) em vez de ignorar, e ter teste ponta a ponta catálogo → feed. Também: ajustei 2 asserções do `app-worker` para filtrar por tópico (DA-87).

### [HUMANO] E4-S08 — 2026-12-11 — rodar `./gradlew :app-cli:testCompose` num host com `docker compose`
- O que é: o host autônomo tem Docker 29 mas não o plugin `docker compose` (nem `docker-compose`). O `ComposeSobeTest` está escrito (usa o binário `docker compose` com projeto próprio e `.env` temporário, em vez de `ComposeContainer`: a CLI precisa de `run -v` com o .pfx) e se pula sozinho sem o plugin. Nunca foi visto passar nem falhar contra o compose real.
- Opções: (a) instalar `docker-compose-plugin` no host e rodar `./gradlew :app-cli:testCompose`; (b) rodar na sua máquina e colar o resultado/tempo.
- Recomendação: (b) ou (a) uma vez; se falhar, corrigir o compose/Dockerfiles. O passo seguinte (`GuiaSubirLocalTest`) é independente.
- Resposta (2026-12-15, autor): (a) plugin instalado no host; `testCompose` rodou e falhou (1/1, 24s). O agente investiga e corrige.

### [DECISAO] E3-S11 — 2026-12-11 — regras da recuperação automática de buracos por consNSU
- **O que é preciso:** a E3-S11 vai chamar o `consNSU` sozinha, em produção. Quatro pontos são [VALIDAR] na §3.2/§21 e decidem se ela pode bloquear um CNPJ (656) ou fechar um buraco para sempre. `FONTES-OFICIAIS` item 2 só confirma "20 consultas/hora". Não diz se o limite é por CNPJ, por certificado ou por IP, nem se o consNSU e o consChNFe somam juntos. A auditoria A5 continua aberta.
- **D1. Quando consultar.** (a) No início do ciclo reivindicado, antes do `distNSU`. O claim só acontece depois do `bloqueado_ate`, então a consulta nunca cai na hora seguinte a um 137. (b) Logo depois de um `Concluida`. (c) Nunca no automático, só por comando manual. **Rec.: (a).** A NT diz que "novas consultas em 1h após o 137" geram 656, e a (a) é a única opção que respeita isso em qualquer leitura.
- **D2. Orçamento.** Por `(fonte, cnpj, ambiente)`, somando consNSU e consChNFe, com padrão de **10/h** (metade dos 20). Além disso, um **teto global por ambiente** configurável, com padrão de 20/h, até medirmos (cobre o caso de o limite ser por IP). Os dois são contados no `ledger_tentativa`: o registro é persistente e append-only, e vale entre workers. **Rec.: sim.** Buracos são raros, e ir devagar custa pouco.
- **D3. 656 no consNSU.** Bloquear o CNPJ inteiro (`registrarBloqueio` por `retryApos`) e emitir alerta crítico, sem fazer o `distNSU` naquele ciclo. **Rec.: sim.** Bloquear só os pontuais exigiria um estado novo, e não sabemos se a SEFAZ separa os dois casos.
- **D4. consNSU responde Vazio/137 (A5).** (a) Manter o comportamento atual: grava `DESCARTADO`, e o buraco fica fechado para sempre, porque o ledger é append-only e o primeiro status prevalece. (b) Não gravar nada no ledger e só registrar a tentativa. Retentar no máximo 1x a cada 24h, até 3 tentativas. Depois disso o buraco aparece no relatório como "aberto, esgotado" para um humano decidir. (c) Gravar `FORA_PRAZO`. **Rec.: (b).** Ela não perde informação (objetivo 1) e não insiste (objetivo 2). A (a) e a (c) fecham de vez um buraco que pode ter documento.
- **D5. Chave liga/desliga.** A recuperação automática fica na `PoliticaColeta`, **desligada por padrão** até o smoke de homologação (E2-S12) mostrar como o AN responde ao consNSU. Nos testes ela fica ligada. **Rec.: sim.**
- **Como responder:** "ok às recomendações" ou indique a opção de cada D. O plano `planos/E3-S11.md` já está escrito supondo as recomendações. Se alguma mudar, ajusto os passos 3, 4 e 6.
- Resposta (2026-12-15, autor): ok às recomendações — D1 (a), D2 sim (10/h por CNPJ + 20/h global por ambiente), D3 sim, D4 (b), D5 sim (desligada por padrão até o smoke).
### [DUVIDA] E3-S12 — 2026-12-11 — `ParserDfeNfe` recusa emitente com CNPJ alfanumérico (não bloqueia)
- O que é: `ParserDfeNfe.cnpj` exige `\d{14}`; no evento, o emitente é lido da chave, que desde a E1-S07 aceita letras. Uma nota de emitente alfanumérico viraria `DocZipInvalidoException`.
- Opções: (a) subetapa curta para trocar a checagem pelo construtor de `Cnpj` (que já valida o alfanumérico) com teste × (b) esperar o smoke.
- Recomendação: (a), antes da produção. Fica fora da E3-S12 para não crescer.

### [HUMANO] E3-S12 — 2026-12-11 — branch traz o conserto da main da E5-S04 (cherry-pick)
- O que é preciso: a `main` segue quebrada (V14/V15 duplicadas + dublês sem `estadoAtual`). Para a suíte ficar verde, a `auto/E3-S12` recebeu o commit `ada18e3` = cherry-pick de `2d3bc93` (E5-S04) (DA-106).
- Opções: (a) mesclar a E5-S04 primeiro (o patch idêntico some no merge da E3-S12) × (b) mesclar a E3-S12 primeiro (aí a E5-S04 mescla limpa também).
- Recomendação: tanto faz entre E5-S04 e E3-S12; só a `auto/E4-S07` tem versão diferente dos dublês (`134c232`) → conflito trivial, resolver ficando com uma das duas.

### [DECISAO] E4-S05 — 2026-12-15 — regras da SEFAZ simulada (o que conta como 656)
- **O que é preciso:** a E4-S05 prova "N CNPJs sem nenhum 656" contra uma SEFAZ simulada (`SefazSimulada`, decorador do `FakeSourceAdapter`). O veredito depende de quais regras a simulação aplica. Duas delas são [VALIDAR] e mudam o comportamento do coletor. O plano `planos/E4-S05.md` já está escrito supondo as recomendações.
- **D1. Esperar 1h depois de um `138` com `ultNSU == maxNSU`?** O MOC 7.0 §5.7.4.4 (FONTES-OFICIAIS, item 1) diz: "aguardar um tempo mínimo de uma hora [...] caso receba a indicação que não existem mais documentos. Se o NSU informado for igual ao maxNSU, então não existem mais documentos". Hoje o `ColetorDeCnpj`, num `Ok` sem `temMais` (= `ultNSU == maxNSU` no adapter real), reagenda com `pausaPadrao` (minutos), como manda a §6.7 do CLAUDE.md. A consulta seguinte, poucos minutos depois, pode ser 656.
  - (a) Tratar `Ok` sem `temMais` igual ao `Vazio`: `registrarBloqueio(agora + janelaVazio)`. Pró: segue o texto literal do MOC, risco zero. Contra: uma nota nova pode demorar até 1h a mais. Exige corrigir a §6.7 do CLAUDE.md ("senão due = agora + PAUSA_PADRAO" → janela da fonte).
  - (b) Manter `pausaPadrao`. Pró: menos atraso. Contra: aposta numa leitura que o MOC não sustenta.
  - **Rec.: (a).** O objetivo 2 ("nunca bloquear um CNPJ") vem antes da latência; o smoke E2-S12 pode afrouxar depois.
- **D2. Reler o mesmo cursor depois de uma queda** (é a [DUVIDA] E3-S08 de 2026-12-09, ainda sem resposta). A inv. 5 manda reler; a NT chama de 656 "buscar registros já disponibilizados".
  - (a) Simulação conta a releitura como 656 → a simulação falha até existir "reprocessar do blob em vez de reconsultar" (subetapa nova, grande).
  - (b) Simulação aceita a releitura sem contar nada.
  - (c) Simulação serve a releitura normalmente, mas a registra numa categoria própria (`RELEITURA_APOS_QUEDA`), separada de 656. O teste exige zero 656 e "releituras ≤ quedas injetadas", e a releitura aparece no relatório da simulação.
  - **Rec.: (c).** Não inventa regra da SEFAZ, não esconde o risco, e a DUVIDA E3-S08 segue aberta até o smoke.
- **Como responder:** "ok às recomendações" ou a opção de cada D. Se D1 = (b), o passo 4 do plano sai e a regra `JANELA_MAXNSU` do simulador fica desligada.
- Resposta (2026-12-15, autor): ok às recomendações — D1 (a) (Ok sem temMais = espera da janela da fonte; corrigir §6.7 do CLAUDE.md num PR de docs), D2 (c) (RELEITURA_APOS_QUEDA separada de 656).
### [DECISAO] E5-S03 — 2026-12-15 — quando um XML do agente vale `VALIDADO_ASSINATURA`
- **O que é preciso:** a E5-S03 dá a cada arquivo vindo do agente uma `Confianca` (§4) e decide o que é **recusado**. Isso pesa no crédito futuro (§14) e no que o integrador recebe. A §4 diz "assinaturas da nota **e do protocolo** válidas", mas o MOC 7.0 Tab. 4-2 (FONTES item 7) só descreve a assinatura do emitente (RSA-SHA1, C14N, *EndCertOnly*), e a assinatura do `protNFe`/`retEvento` pela SEFAZ é opcional no leiaute [VALIDAR: na prática, muitas autorizadoras não assinam]. O plano `planos/E5-S03.md` está escrito supondo as recomendações abaixo.
- **D1. Protocolo sem assinatura.** (a) Nota com assinatura válida + protocolo **coerente** (`chNFe` igual à chave do `infNFe`, `digVal` igual ao `DigestValue` da nota, `cStat` de autorização/denegação) → `VALIDADO_ASSINATURA`; se o protocolo vier assinado, a assinatura dele também tem de bater. (b) Literal da §4: sem assinatura do protocolo → `DECLARADO`. **Rec.: (a).** A ligação `digVal` amarra o protocolo à nota; com (b), quase todo XML de ERP viraria `DECLARADO`. O `CONFIRMADO_SEFAZ` (consulta de protocolo) continua sendo o nível acima. Exige ajustar a frase da §4 do CLAUDE.md.
- **D2. Cadeia do certificado do emitente.** Validar a cadeia até as raízes ICP-Brasil (as do `adapter-nfe-nacional/.../icp-brasil/` + intermediárias configuráveis), **na data de emissão** (`dhEmi`; um A1 vence em 1 ano e a nota antiga continua válida), **sem** CRL/OCSP por ora (rede; entra com a medição) e exigir raiz do CNPJ do certificado = raiz do `emit/CNPJ`. **Rec.: sim.** Sem cadeia reconhecida (ex.: falta a intermediária) ou raiz diferente → `DECLARADO`, não recusa.
- **D3. Recusar × `DECLARADO`.** (a) **Recusar** (`REJEITADO`) quando o conteúdo foi adulterado: digest ou valor da assinatura não batem, protocolo de outra nota, assinatura fora do padrão do MOC (mais de uma `Reference`, URI externa, transform diferente de Enveloped+C14N). **`DECLARADO`** quando só não dá para verificar: sem `Signature`, cadeia desconhecida, resumo (`resNFe`/`resEvento`, que não têm assinatura). (b) Tudo que não valida vira `DECLARADO`. **Rec.: (a).** Guardar XML adulterado como documento do catálogo seria pior que recusar, e o bruto continua no blob para diagnóstico.
- **D4. `procInutNFe` pelo agente.** O catálogo ainda não trata inutilização (tabela `inutilizacao` é da Fase 8, §10.7). (a) Recusar com `INUTILIZACAO_NAO_SUPORTADA` (o bruto fica no blob, reprocessável quando a Fase 8 chegar) e, num ZIP, recusar o pacote (DA-84). (b) Aceitar o recebimento sem registrar nada. **Rec.: (a)** — (b) daria um `ACEITO` falso.
- **Já decidido pelos docs (sem pergunta):** emitente fora do `agente_empresa` → recusa (§10.4, inv. 9). Consequência: XML de **entrada** que esteja na pasta do ERP é recusado; as entradas vêm pelo canal A. Se quiser outro comportamento, diga.
- **Como responder:** "ok às recomendações" ou a opção de cada D. Depois, troque o `[!]` do 1º passo do plano por `[x]`.
- Resposta (2026-12-15, autor): ok às recomendações — D1 (a), D2 sim, D3 (a), D4 (a); entrada vinda do agente recusada, como dizem os docs.
### [HUMANO] E5-S05 — 2026-12-15 — mesclar a E5-S04 na main antes de desenvolver
- **O que é preciso:** a E5-S05 tem como base a `auto/E5-S04`, que saiu da `main` **antes** do merge da E5-S02 (PR #57). Por isso a branch não tem o `app-api` nem o `api-contract/openapi.yaml`, e é neles que os endpoints entram. A `main` tem os dois, mas continua com `V14`/`V15` duplicadas, e o conserto (DA-86) está na E5-S04.
- **Opções:**
  - (a) Mesclar o PR da E5-S04 na `main`. O `sincronizar.sh` refaz a `auto/E5-S05` sobre a `main` sozinho (ainda não há commits), e a base fica com o `app-api` e com a `main` consertada.
  - (b) Trazer a E5-S02 por cherry-pick na branch (13 commits). Isso gera conflitos em `MigracoesTest` e no truncate de testes, e outra vez no rebase automático.
  - (c) Você mescla a `main` na `auto/E5-S04` (o hook proíbe o merge para o agente).
- **Recomendação:** (a). Vale lembrar o alerta do `[HUMANO] E5-S04`: conferir a ordem V22 × V23 no seu banco local, que não tem `outOfOrder`. Depois do merge, troque o `[!]` do 1º passo de `planos/E5-S05.md` por `[x]`.
- **O plano já assume DA-110** (a API de entrega nega tudo em produção até a E5-S06) **e DA-111** (formatos e escolha do XML). Se discordar de alguma, diga antes do desenvolvimento.
- Resposta (2026-12-15, autor): (a) feito: a E5-S04 foi mergeada (PR #58, 15/12); o script refaz a auto/E5-S05 sobre a main.
### [DECISAO] E5-S09 — 2026-12-15 — formato da credencial do agente na ativação
- **O que é preciso:** a E5-S09 cria a ativação do agente (§10.4): o tenant gera um código de uso único e o agente o troca por uma **credencial própria**. A §10.4 deixa em aberto "par de chaves **ou** token rotacionável". A DA-70 (E5-S02) escolheu o token opaco de forma provisória, e a `[DUVIDA] E5-S02` pedia para confirmar isso antes da Fase 7. É aqui que o contrato com o agente Go fica fixo. Trocar depois exige atualizar todos os agentes já instalados.
- **Opções:**
  - (a) **Token opaco** (DA-70): 256 bits, prefixo `fia_`, só o SHA-256 no banco, enviado em `Authorization: Bearer`. Rotação (endpoint autenticado que troca o token) fica para uma subetapa curta da Fase 7. Pró: já existe e está testado na porta push; é simples no Go (o token fica guardado com DPAPI ou num arquivo 0600). Contra: quem copia o token se passa pelo agente até a revogação, e o TLS é a única proteção em trânsito.
  - (b) **Par de chaves Ed25519** gerado no agente: na ativação, ele manda a chave pública, e cada requisição vai assinada (método + caminho + data + sha256 do corpo, com janela contra replay). Pró: o segredo nunca sai da máquina e um vazamento do banco não dá acesso. Contra: dá mais trabalho no servidor e no Go, e o filtro da E5-S02 e os testes de ingestão mudam.
  - (c) Token opaco agora e par de chaves numa versão `v2` da credencial, com o servidor aceitando os dois durante a migração.
- **Recomendação:** (a), e deixar a (c) registrada como caminho de evolução. O público é PME, a implantação é self-host e só sai tráfego HTTPS, então o token com hash no banco e revogação imediata é suficiente agora. A porta `AutenticadorIngestao` permite a (c) sem mexer nos casos de uso.
- **Já decidido como reversível no plano (diga se discordar):** DA-112 (rotas e respostas da API do agente), DA-113 (o código e o modelo de dados da ativação), DA-114 (emissão e revogação só como casos de uso, sem HTTP, porque ainda não existe login do tenant) e DA-115 (a `agente_empresa` nasce nesta subetapa, e a E5-S03 passa a reutilizá-la; **quem mesclar por último** remove a criação duplicada).
- **Como responder:** "ok (a)" ou a letra escolhida. Depois troque o `[!]` do 1º passo de `planos/E5-S09.md` por `[x]`. Com (b) ou (c), o plano precisa ser reescrito (os passos 4, 6 e 7 mudam).
- Resposta (2026-12-15, autor): ok (a) — token opaco (DA-70); (c) registrada como evolução; DA-112..115 aceitas.
### [HUMANO] E6-S01 — 2026-12-15 — pesquisa da distribuição de DF-e do ADN (NFS-e nacional)
- **O que é preciso:** a E6-S02 (adapter NFS-e ADN, AUTO+) só pode ser planejada quando houver **fonte oficial** sobre a distribuição do ADN. Hoje o `docs/FONTES-OFICIAIS.md` só cita o ADN no item 13, e por fontes secundárias. Pela regra do arquivo, o agente não inventa link nem acessa URL de webservice. Por isso a pesquisa é sua: abra as páginas, anote o que elas dizem e me entregue. Eu registro tudo num **item 16** do FONTES-OFICIAIS (status `FONTE LOCALIZADA`; quem marca `CONFERIDO` é você).
- **O que responder (o mínimo para a E6-S02):**
  1. **Endpoint de distribuição** (produção e produção restrita/homologação): método, caminho e parâmetros. Por exemplo: é por NSU de lote ("a partir de"), por NSU específico ou por chave? Quantos documentos vêm por lote?
  2. **Autenticação:** mTLS com A1 ICP-Brasil? Que certificado consulta que CNPJ (raiz, filial, procurador)? Existe algo como o `autXML` (um terceiro autorizado que recebe a nota)?
  3. **NSU:** é por CNPJ e por ambiente? Retroceder dá erro ou bloqueio, como o `656`? O que indica "não há mais documentos" (o equivalente a `ultNSU == maxNSU` e ao `137`)? Existe janela de espera?
  4. **Formato da resposta:** JSON ou XML? Os documentos vêm em gzip+base64? Que tipos chegam (NFS-e, DPS, eventos de cancelamento/substituição)? Onde ficam os XSDs e qual a versão do leiaute?
  5. **Códigos de retorno e erros** (para mapear em `Desfecho`): sucesso, vazio, limite, indisponível, certificado recusado, NSU inválido.
  6. **Limites:** taxa por CNPJ, por IP e global. Por quanto tempo o ADN retém os documentos.
  7. **Quem recebe:** prestador e tomador recebem as próprias notas? E o intermediário?
- **Por onde começar** (pontos de partida que eu **não abri**; confira no navegador):
  - Portal da NFS-e nacional: `https://www.gov.br/nfse` → Biblioteca → Documentação técnica. Lá devem estar o manual de APIs do ADN, os leiautes/XSD e as notas técnicas.
  - Swagger do ADN para contribuintes (só a página de documentação; não chame a API): procure, no portal, o link "APIs – Ambiente de Dados Nacional" para produção e para produção restrita.
  - Fórum/FAQ do portal da NFS-e, para limites e códigos de erro.
- **Opções de entrega:**
  - (a) **Pesquisa completa** dos 7 pontos, com link, data de acesso e trecho curto de cada um. Pró: a E6-S02 é planejada sem `[!]`. Contra: leva uma ou duas noites de leitura.
  - (b) **Só os links** (manual da API, Swagger, XSD). Eu extraio os trechos na próxima chamada, como `RASCUNHO`, e você confere depois. Pró: rápido para você. Contra: tudo fica pendente da sua conferência, e o que eu não conseguir abrir vira `NÃO LOCALIZADO`.
  - (c) Adiar a Etapa 6 e seguir com a Fase 5/7. Pró: foco. Contra: o ADR-032 põe a NFS-e no primeiro produto, e a retenção do ADN pune a demora (mesma lógica da §16).
- **Recomendação:** (b) agora, se a noite estiver curta, e conferência na sessão seguinte. Os pontos **1, 3 e 5** são os que travam a E6-S02. Os pontos 6 e 7 podem ficar `[VALIDAR]` até o smoke da E6-S04.
- **Roteiro:**
  1. Abra o portal da NFS-e e baixe o manual de integração/APIs do ADN e o pacote de XSD vigentes. **Não** coloque XML real no repositório.
  2. Para cada ponto de 1 a 7, anote: link, data de acesso, seção ou página e um trecho de até 2 linhas.
  3. Cole as anotações em **Resposta:** abaixo, ou num arquivo `estado/pesquisa-adn.md`, e marque a subetapa como respondida.
  4. Se o manual divergir da CLAUDE.md (§3.6, §16 ou ADR-032), diga. A CLAUDE.md quem edita é você.
Resposta:
- Resposta (2026-12-16, autor + Claude): URLs do autor — produção `https://adn.nfse.gov.br/contribuintes/DFe`, produção restrita `https://adn.producaorestrita.nfse.gov.br/contribuintes/DFe` (mTLS com A1). O Claude registrou o resto no **FONTES-OFICIAIS item 16 (PR #63)**: manual oficial v1.1 (03/11/2026) localizado, conferência literal pendente; `GET /DFe/{NSU}?lote=true&cnpjConsulta=…` (lote de até 50; `cnpjConsulta` obrigatório desde 03/11/2026; validação de CNPJ raiz), JSON PascalCase (`StatusProcessamento`, `LoteDFe[]` com `ArquivoXml` gzip+base64, `Erros[]`), sem `maxNSU` (fim em `NENHUM_DOCUMENTO_LOCALIZADO`), documentos de prestador/tomador/intermediário no mesmo lote — tudo [VALIDAR]. Limites, janela de espera e bloqueio NÃO localizados: adapter conservador e configurável até o smoke E6-S04.

### [HUMANO] E7-S01 — 2026-12-15 — criar o repositório fiscal-agent e decidir como o modo autônomo trabalha nele
- **O que é preciso:**
  1. Criar o repositório `fiscal-agent` (Go; §1.1, §10.6, §19).
  2. Decidir como o modo autônomo trabalha nele.

  Hoje o motor assume **um único repositório, em Java**, e eu não posso mudar isso porque `autonomo/` é protegido. Pontos fixos que encontrei:
  - `config.sh`: o `FI_REPO` é um só. O `COMANDO_TESTES` é `./gradlew test`. O `PROTEGIDOS` traz os caminhos do Java.
  - `verificar.sh:84`: o orçamento de diff conta só `*/src/main/*`. **Código Go não entraria na conta**, e o orçamento ficaria sem efeito.
  - `hook-arquivos.sh`: bloqueia escrita fora do `$FI_REPO` e da pasta de estado.
  - `branch.sh`/`github.sh`: branches e PRs só no repositório do `FI_REPO`.
  - `papeis/desenvolvedor.md` e `testador.md`: têm `./gradlew` fixo e convenções de Java.
  - O Go **não está instalado** no WSL (`go: command not found`).
- **Opções:**
  - (a) **Mesmo motor, com vários projetos.** Cada linha do ROADMAP passa a dizer em qual repositório roda (por exemplo, `repo: agent` ou um prefixo `E7-*`/`E8-*` mapeado no `config.sh`). Cada repositório tem seu `FI_REPO`, `COMANDO_TESTES`, glob de diff e lista de protegidos. Continua havendo **uma** `auto/estado`, uma fila de revisão, um orçamento e um PARA-VOCE.
    - Pró: sua 1h de revisão continua sendo o único gargalo, controlado num lugar só. A cota não fica dividida entre dois agendadores. As dependências entre repositórios (a E7-S02 depende da E5-S09) ficam no mesmo ROADMAP.
    - Contra: umas 60 a 100 linhas de mudança nos scripts, feitas por você. Os papéis precisam de uma variante para Go.
  - (b) **Segunda instância do motor**: uma cópia de `autonomo/` no `fiscal-agent`, com `auto/estado` e agendamento próprios.
    - Pró: o motor atual não muda.
    - Contra: duas filas e dois orçamentos para a mesma 1h de revisão; a cota fica disputada; as dependências entre repositórios ficam invisíveis; os scripts copiados vão divergir.
  - (c) **Monorepo**: o agente vai para `fiscal-ingest/agent/`.
    - Pró: o motor quase não muda (o comando de testes ganha `go test ./...` e o glob ganha `*.go`). Só existe uma cópia do `openapi.yaml`.
    - Contra: contraria §1.1/§19 ("repositório separado") e exige editar o CLAUDE.md e criar um ADR. O CI e os releases do agente (MSI assinado, auto-update) se misturam com os da plataforma.
  - (d) **Agente fora do modo autônomo**: só sessões interativas suas.
    - Pró: nenhuma mudança.
    - Contra: a Etapa 7 sai do ritmo diário.
- **Recomendação:** **(a)**. O repositório fica separado, como os documentos pedem, e a revisão continua com **um** gargalo só. Enquanto o motor não muda, a **E7-S02** (RASCUNHO, só documento) pode andar no `fiscal-ingest` (veja a pergunta 3).
- **Perguntas (responda junto):**
  1. Qual opção: (a), (b), (c) ou (d)?
  2. O repositório fica **privado** até a ADR-022 (licença)? Recomendo que sim.
  3. Onde fica o design da E7-S02 até o motor escrever no `fiscal-agent`? Recomendo `docs/AGENTE-DESIGN.md` no `fiscal-ingest`, movido para o `fiscal-agent` depois.
  4. O caminho do módulo é `github.com/<seu-usuario>/fiscal-agent`? Não sei o seu usuário e não vou chutar.
- **Roteiro (opção a):**
  1. **Instalar o Go no WSL.** Use a versão estável listada em https://go.dev/dl/ e siga https://go.dev/doc/install: extrair o `.tar.gz` em `/usr/local` e pôr `/usr/local/go/bin` e `$HOME/go/bin` no PATH (`~/.profile`). Confira com `go version`. Depois instale o staticcheck (§23): `go install honnef.co/go/tools/cmd/staticcheck@latest`.
  2. **Criar o repositório:** `gh repo create fiscal-agent --private --clone` (https://cli.github.com/manual/gh_repo_create).
  3. **Esqueleto mínimo** (commit seu no `main`):
     - `go mod init github.com/<usuario>/fiscal-agent`;
     - as pastas da §10.6 com `doc.go`, um `.gitignore` (binários, `*.db`) e um README curto;
     - um `CLAUDE.md` curto que aponte para o do `fiscal-ingest` (§2, §10, §23) e repita as regras do Go: sem regra fiscal (ADR-024), só leitura nas pastas, nenhum XML real em `testdata/`.
     Sem LICENSE até a ADR-022.
  4. **Contrato:** copie `api-contract/openapi.yaml` para `fiscal-agent/api/openapi.yaml` (§10.6) e anote o commit de origem no README. Depois, um teste no CI pode acusar quando a cópia divergir.
  5. **GitHub:**
     - Proteja o `main`: https://docs.github.com/pt/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches
     - Crie os rótulos `aguardando-revisao`, `pedir-mudancas` e `revisao-forte`, com `gh label create <rótulo> -R <usuario>/fiscal-agent`.
  6. **Clone no WSL:** `~/fiscal-agent`. É lá que os scripts trocam de branch, como já fazem no `~/fiscal-ingest`.
  7. **Ajustar o motor** (PR seu no `fiscal-ingest`):
     - `config.sh`: uma tabela por projeto com repositório, comando de testes, glob de diff e protegidos. Para o Go:
       - testes: `go vet ./... && staticcheck ./... && go test -race ./...` (o `-race` precisa de CGO/gcc; sem gcc, tire o `-race`);
       - glob: `'*.go' ':!*_test.go'`.
     - `proxima-acao.sh`/`janela.sh`: escolher e exportar o `FI_REPO` conforme a subetapa.
     - `verificar.sh`: usar o glob e o comando do projeto (hoje estão fixos na linha 84 e no `./gradlew --stop`, linha 72).
     - `hook-arquivos.sh`: protegidos por repositório. No agente: `CLAUDE.md`, `.github/*` e `api/openapi.yaml`, que só muda por cópia.
     - `branch.sh`/`github.sh`: já fazem `cd "$FI_REPO"`. Confira se algum `gh` fixa o repositório.
     - `papeis/desenvolvedor.md` e `testador.md`: o comando de testes passa a vir no prompt (`prompt.sh`), mais as convenções Go da §23.
  8. **ROADMAP:** marque a E7-S02 em diante com o repositório `agent`, no formato definido no passo 7.
  9. Responda aqui e troque a E7-S01 para `[x]`.
- **Se escolher (c) ou (d):**
  - (c): os passos 4 e 7 encolhem, mas antes é preciso editar §1.1/§19 do CLAUDE.md e criar um ADR.
  - (d): bastam os passos 1 a 6. Marque a E7-S02 em diante como `HUMANO`.
- Resposta (2026-12-15, autor): (a) mesmo motor com vários repositórios — a implementar depois (Claude faz o PR dos scripts); por ora não criar o repositório.
### [DECISAO] E4-S08 — 2026-12-16 — `ColetaPontaAPontaWorkerTest` falha após o merge de E3-S12 (outbox `catalogo.mudancas` não publicado)
Com E3-S12/E5-S04 em main, o catálogo grava `catalogo.mudancas` no outbox, mas o worker não liga o `SequenciadorFeed`; a linha 227 do teste (`outbox where publicado_em is null` = 0) vê 2. Falha igual sem as minhas mudanças (conferido com stash). O plano proíbe alterar esse teste. Opções: (a) ligar o sequenciador/relay no worker (passo próprio); (b) o teste filtrar `topico = 'docs.coletados'`. Recomendo (a) se a E6 já previa isso, senão (b) como paliativo.

### [BLOQUEIO] E4-S08 — 2026-12-16 — 3 falhas seguidas
Último motivo: suíte vermelha (ver logs/ultimo-teste.log)
Logs: `estado/logs/` (arquivos *-E4-S08-*.json). Para destravar: ajuste o plano `estado/planos/E4-S08.md`
ou responda aqui, e troque o status no ROADMAP de `[!]` para `[~]`.

### [DUVIDA] E3-S11 — 2026-12-16 — suíte vermelha só pela `ColetaPontaAPontaWorkerTest` (pré-existente)
- O que é: é a mesma falha da [DECISAO] E4-S08 (`outbox` com 2 `catalogo.mudancas` não publicados; esperado 0). Ela não tem relação com o passo da V26 (commit `a8a26ac`, só em domain/infra-postgres). O resto da suíte está verde.
- Recomendação: resolver a [DECISAO] E4-S08 na `main`; o próximo passo da E3-S11 (app-worker) segue sobre ela.
