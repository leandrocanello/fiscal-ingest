-- Auditoria das transições de estado_coleta (§6.6; E4-S03, D3 (a) decidida pelo autor em 2026-11-09).
-- Sem tenant, como estado_coleta e ledger_tentativa: a coleta é por (fonte, cnpj_consultado, ambiente) (§8.1).
-- Append-only (inv. 6). motivo é texto curto de operação, nunca dado do documento (inv. 13).

create table estado_coleta_transicao (
    id              bigint generated always as identity primary key,
    fonte           text        not null,
    cnpj_consultado char(14)    not null,
    ambiente        text        not null check (ambiente in ('PRODUCAO', 'HOMOLOGACAO')),
    de              text        not null check (de in (
        'ATIVO', 'BLOQUEADO_ATE', 'AGUARDANDO_CERTIFICADO', 'CERT_VENCIDO',
        'PAUSADO_PELO_CLIENTE', 'CONSENTIMENTO_REVOGADO', 'ERRO_DEFINITIVO')),
    para            text        not null check (para in (
        'ATIVO', 'BLOQUEADO_ATE', 'AGUARDANDO_CERTIFICADO', 'CERT_VENCIDO',
        'PAUSADO_PELO_CLIENTE', 'CONSENTIMENTO_REVOGADO', 'ERRO_DEFINITIVO')),
    motivo          text        not null check (motivo <> ''),
    ator            text        not null check (ator in ('SISTEMA', 'OPERADOR')),
    ocorrido_em     timestamptz not null
);

create index estado_coleta_transicao_por_chave
    on estado_coleta_transicao (fonte, cnpj_consultado, ambiente, id);

create trigger estado_coleta_transicao_append_only
    before update or delete on estado_coleta_transicao
    for each row execute function recusar_alteracao_ledger();

do $$
begin
    if exists (select 1 from pg_roles where rolname = 'fiscal_app') then
        grant select, insert on estado_coleta_transicao to fiscal_app;
    end if;
end
$$;
