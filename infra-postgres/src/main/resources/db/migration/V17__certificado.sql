-- Metadados do cofre de certificados (CLAUDE.md §7.4, §8; E4-S06, DA-68).
-- Só referências aos envelopes cifrados no blob store (chave + sha256) e metadados: nada de .pfx nem senha (inv. 13).
-- Sem status: o vigente é calculado (DA-53); a tabela é append-only (DA-68).
-- FK composta: o titular é sempre empresa do mesmo tenant. Sem CHECK ligando cnpj a empresa.cnpj
-- (filial consultada com o certificado da matriz ainda em aberto).

create table certificado (
    id                   bigint generated always as identity primary key,
    tenant_id            bigint      not null references tenant (id),
    titular_empresa_id   bigint      not null,
    cnpj                 char(14)    not null check (cnpj ~ '^[A-Z0-9]{12}[0-9]{2}$'),
    fingerprint          char(64)    not null check (fingerprint ~ '^[0-9a-f]{64}$'),
    pfx_cifrado_ref      text        not null,
    pfx_cifrado_sha256   char(64)    not null check (pfx_cifrado_sha256 ~ '^[0-9a-f]{64}$'),
    senha_cifrada_ref    text        not null,
    senha_cifrada_sha256 char(64)    not null check (senha_cifrada_sha256 ~ '^[0-9a-f]{64}$'),
    valido_de            timestamptz not null,
    valido_ate           timestamptz not null,
    enviado_em           timestamptz not null,
    enviado_por          text        not null,
    unique (tenant_id, titular_empresa_id, fingerprint),
    unique (tenant_id, id),
    foreign key (tenant_id, titular_empresa_id) references empresa (tenant_id, id),
    constraint certificado_validade_ordenada check (valido_ate >= valido_de)
);

create index certificado_valido_ate_idx on certificado (valido_ate);

-- RLS (política igual à da V5/V9): nenhuma tabela com tenant_id nasce sem ela (TodaTabelaComTenantIdTemRlsTest).
alter table certificado enable row level security;
alter table certificado force row level security;
create policy certificado_isolamento on certificado
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint);

-- Append-only (inv. 6 por escolha da DA-68): UPDATE/DELETE recusados até para o dono; TRUNCATE fica fora do
-- trigger, como na V2, e o papel da aplicação não tem esse grant.
create trigger certificado_append_only
    before update or delete on certificado
    for each row execute function recusar_alteracao_ledger();

-- Condicional, como na V9. A sequência da identity não precisa de grant próprio.
do $$
begin
    if exists (select 1 from pg_roles where rolname = 'fiscal_app') then
        grant select, insert on certificado to fiscal_app;
    end if;
end
$$;
