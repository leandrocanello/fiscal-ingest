-- Consentimento por finalidade (CLAUDE.md §8 e §14, ADR-016, DA-50). Append-only (inv. 6): a concessão é uma
-- linha; a revogação é OUTRA linha com revoga_id apontando para a concessão (no máximo uma por concessão).
-- evidencia_ref é referência ao contrato, nunca o conteúdo (inv. 13).

create table consentimento (
    id            bigint generated always as identity primary key,
    tenant_id     bigint      not null references tenant (id),
    empresa_id    bigint      not null,
    finalidade    text        not null check (finalidade in (
        'COLETA_DFE', 'CIENCIA_AUTOMATICA', 'ENTREGA_INTEGRADOR', 'CREDITO')),
    escopo        text        not null,
    concedido_por text        not null,
    concedido_em  timestamptz not null,
    valido_ate    timestamptz,
    revogado_em   timestamptz,
    evidencia_ref text        not null check (evidencia_ref <> ''),
    revoga_id     bigint,
    unique (tenant_id, id),
    unique (revoga_id),
    -- Concessão: sem revoga_id e sem revogado_em. Revogação: os dois preenchidos.
    check ((revoga_id is null) = (revogado_em is null)),
    foreign key (tenant_id, empresa_id) references empresa (tenant_id, id),
    foreign key (tenant_id, revoga_id) references consentimento (tenant_id, id)
);

create index consentimento_por_empresa on consentimento (tenant_id, empresa_id, finalidade);

alter table consentimento enable row level security;
alter table consentimento force row level security;
create policy consentimento_isolamento on consentimento
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint);

-- Vale também para superuser; TRUNCATE fica fora do trigger, como na V2 (o papel da aplicação não o tem).
create trigger consentimento_append_only
    before update or delete on consentimento
    for each row execute function recusar_alteracao_ledger();

do $$
begin
    if exists (select 1 from pg_roles where rolname = 'fiscal_app') then
        grant select, insert on consentimento to fiscal_app;
    end if;
end
$$;
