## O que muda
O cofre de certificados passa a guardar os metadados no Postgres: nova `V14__certificado.sql` com FK composta para `empresa`, RLS forçada e trigger append-only. Só há referências (chave + sha256) aos envelopes cifrados; nada de .pfx nem de senha.
A nova `V15` traz o papel `fiscal_vigia_certificado` e a função `security definer` `certificados_vencendo_ate`, para ler os vencimentos de todos os tenants (DA-68).
`JdbiRepositorioCertificados` cumpre a mesma suíte de contrato do repositório em memória, inclusive o reenvio concorrente. A suíte agora fica em `cert-vault` testFixtures.
Teste ponta a ponta: um certificado guardado por um `CofreLocal` abre em outra instância, e o `VerificarVencimentosUseCase` lê do banco.

## Olhar com atenção
- `infra-postgres/src/main/resources/db/migration/V15__certificados_vencendo.sql:21`: política `using (true)` para o papel vigia. Ela é permissiva e se soma à política por tenant, mas vale só para `fiscal_vigia_certificado`. Confira se a escolha é a que você quer para leitura entre tenants.
- `infra-postgres/src/main/resources/db/migration/V15__certificados_vencendo.sql:32` e `:50`: a função `security definer` tem `search_path` fixo e é executável pelo `fiscal_app`. Na prática, o `fiscal_app` lê metadados (inclusive as `BlobRef` dos envelopes cifrados) de **todos** os tenants por ela. É o contrato da porta `vencendoAte`, mas é a maior superfície entre tenants desta PR.
- `infra-postgres/src/main/java/br/com/doc/ingest/infra/postgres/JdbiRepositorioCertificados.java:62` e `:78`: `on conflict do nothing` seguido de releitura na mesma transação. A corretude sob concorrência depende do read committed (quem perde espera o commit do vencedor), e o teste concorrente do contrato cobre isso. No reenvio vale a primeira gravação, sem conferir se as `BlobRef` são iguais.
- `infra-postgres/src/main/java/br/com/doc/ingest/infra/postgres/JdbiRepositorioCertificados.java:121`: a exceção leva só o SQLState, sem causa (inv. 13). O diagnóstico fica mais pobre, de propósito.
- `domain/src/main/java/br/com/doc/ingest/domain/cofre/FalhaRepositorioCertificadosException.java:8`: exceção nova no domínio (DA-35), sem dependência técnica.
- `infra-postgres/src/main/resources/db/migration/V14__certificado.sql:31`: a RLS entrou no mesmo commit da tabela (DA-80). Por isso não houve "ver falhar"; a prova foi por mutação, registrada no PROGRESSO.

## Invariantes tocadas
| Invariante (CLAUDE.md §2.2) | Teste que cobre |
|---|---|
| 5 — grave primeiro | `CofrePersistenteIntegracaoTest.falhaNoBlobStoreNaoCriaLinha`; `CofreLocalGuardarTest.falhaNoBlobStoreNaoRegistraMetadado` |
| 6 — append-only | `CertificadoAppendOnlyTest` (trigger recusa UPDATE/DELETE até para o dono; `fiscal_app` sem UPDATE/DELETE/TRUNCATE) |
| 7 — blob imutável | `CertificadoEsquemaTest` (sha das referências: 64 caracteres hex); contrato `idaEVoltaPreservaTodosOsCampos` |
| 13 — nada de segredo | `CertificadoEsquemaTest.semColunaDePfxNemSenha`; `JdbiRepositorioCertificadosTest.falhaNaoVazaFingerprintNemReferencia` |
| 14 — sem SEFAZ real | só Testcontainers + `GeradorCertificadoDeTeste` |
| Isolamento de tenant (ADR-013) | `CertificadoRlsTest`, `TodaTabelaComTenantIdTemRlsTest`, contrato `buscarDeOutroTenantEhVazio`, `CertificadosVencendoEntreTenantsTest` |

## Decisões do agente nesta subetapa
- DA-67, DA-68 e DA-69 (de 2026-11-16): desenho do repositório, append-only sem `status`, leitura entre tenants por `security definer`.
- DA-80: RLS na V14 já no commit da tabela, para manter o `TodaTabelaComTenantIdTemRlsTest` verde; provada por mutação.

## O que NÃO foi feito
- Não há coluna `status` nem revogação de certificado: fica para a E4-S03 ou o portal (DA-68).
- `RegistroAlertasVencimento` segue só em memória. A tabela vem numa subetapa futura e precisa de `tenant_id`.
- O cofre ainda não está ligado no fetcher do `app-worker` (E4-S05).
- A chave do blob do cofre ainda não está alinhada com o titular, e não há re-cifragem com KEK nova.
- Não há CHECK ligando `certificado.cnpj` a `empresa.cnpj`: o caso da filial com certificado da matriz segue em aberto.
- A mutação "sem `with check`" não é detectada pelos testes, porque é equivalente no Postgres (registrado no PROGRESSO).

---
Para pedir mudanças: comente (no código ou aqui) e adicione o rótulo `pedir-mudancas`.
Para aprovar: faça o merge.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
