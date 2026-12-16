-- Ativação do agente por código de uso único e trilha append-only (CLAUDE.md §10.4, §14 "Trilha"; E5-S09, DA-113).
-- Só esquema: a função security definer ativar_agente(...) entra no passo seguinte da E5-S09.
-- O código e o token nunca são gravados em claro: só o SHA-256 hex (inv. 13).

alter table agente
    add column codigo_ativacao_hash char(64) unique check (codigo_ativacao_hash ~ '^[0-9a-f]{64}$'),
    add column codigo_expira_em     timestamptz,
    add column criado_em            timestamptz not null default now(),
    add constraint agente_pendente_tem_expiracao
        check (status <> 'PENDENTE' or codigo_expira_em is not null),
    add constraint agente_ativo_tem_credencial
        check (status <> 'ATIVO' or (credencial_hash is not null and ativado_em is not null)),
    add constraint agente_revogado_tem_data
        check (status <> 'REVOGADO' or revogado_em is not null);

-- Emissão (insert) e revogação (update restrito) pela aplicação, sempre sob a RLS por tenant da V20.
-- A ativação (credencial_hash, ativado_em, so, versao) não é da aplicação: vem da função do fiscal_ativador.
grant insert on agente to fiscal_app;
grant update (status, revogado_em, codigo_ativacao_hash) on agente to fiscal_app;

-- Trilha do ciclo de vida do agente; a tabela auditoria da §8 ainda não existe (molde da V16, com tenant).
create table agente_evento (
    id          bigint generated always as identity primary key,
    tenant_id   bigint      not null,
    agente_id   bigint      not null,
    tipo        text        not null check (tipo in ('CODIGO_EMITIDO', 'ATIVADO', 'REVOGADO')),
    ator        text        not null check (ator in ('SISTEMA', 'OPERADOR', 'AGENTE')),
    ocorrido_em timestamptz not null,
    foreign key (tenant_id, agente_id) references agente (tenant_id, id)
);

create index agente_evento_agente_idx on agente_evento (tenant_id, agente_id, id);

alter table agente_evento enable row level security;
alter table agente_evento force row level security;
create policy agente_evento_isolamento on agente_evento
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint);

create trigger agente_evento_append_only
    before update or delete on agente_evento
    for each row execute function recusar_alteracao_ledger();

grant select, insert on agente_evento to fiscal_app;
