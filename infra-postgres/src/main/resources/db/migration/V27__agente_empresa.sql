-- Empresas que cada agente pode enviar e consultar (CLAUDE.md §1.2, §8, §10.4; E5-S09, DA-115, DA-109 item 2).
-- ATENÇÃO: a E5-S03 planejou criar esta tabela na V26 (DA-109). Quem mesclar por último entre E5-S03 e E5-S09
-- tira a criação duplicada da própria migração (nenhuma das duas foi para deploy) e mantém só um CREATE.
-- FKs compostas com tenant_id: o banco recusa vincular agente e empresa de tenants diferentes.
-- Append-only (inv. 6): desvincular entra com a superfície do tenant, fora desta subetapa.

create table agente_empresa (
    tenant_id  bigint not null,
    agente_id  bigint not null,
    empresa_id bigint not null,
    primary key (tenant_id, agente_id, empresa_id),
    foreign key (tenant_id, agente_id) references agente (tenant_id, id),
    foreign key (tenant_id, empresa_id) references empresa (tenant_id, id)
);

create index agente_empresa_empresa_idx on agente_empresa (tenant_id, empresa_id);

-- RLS igual à V5/V9/V20: tenant de app.tenant_id, local à transação; sem tenant, zero linhas.
alter table agente_empresa enable row level security;
alter table agente_empresa force row level security;
create policy agente_empresa_isolamento on agente_empresa
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint);

create trigger agente_empresa_append_only
    before update or delete on agente_empresa
    for each row execute function recusar_alteracao_ledger();

grant select, insert on agente_empresa to fiscal_app;
