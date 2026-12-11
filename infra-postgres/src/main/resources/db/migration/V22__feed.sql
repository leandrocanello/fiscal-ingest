-- Feed sequencial (CLAUDE.md §8 "Entrega", §11.3, ADR-020, DA-77, DA-78).
-- V22 porque V19–V21 estão reservadas por planos em aberto (DA-74, DA-78).
-- seq é atribuído pelo sequenciador único (feed_sequencia), nunca por sequence: sem buraco para o leitor de desde=N.
-- origem_idempotencia = chave da mensagem do outbox: o relay entrega pelo menos uma vez, o feed grava exatamente uma.

create table feed (
    seq                 bigint      primary key check (seq > 0),
    tenant_id           bigint      not null references tenant (id),
    empresa_id          bigint      not null,
    documento_id        bigint      not null,
    tipo_mudanca        text        not null check (tipo_mudanca in ('RECEBIDO', 'ATUALIZADO')),
    ocorrido_em         timestamptz not null,
    origem_idempotencia text        not null unique,
    foreign key (tenant_id, empresa_id) references empresa (tenant_id, id),
    foreign key (tenant_id, documento_id) references documento (tenant_id, id)
);

create index feed_tenant_seq_idx on feed (tenant_id, seq);

-- Contador de linha única (DA-77): o lock da linha no UPDATE serializa os escritores até o commit.
-- Sem tenant_id: contador técnico, sem dado de negócio (TodaTabelaComTenantIdTemRlsTest).
create table feed_sequencia (
    id     smallint primary key check (id = 1),
    ultimo bigint    not null check (ultimo >= 0)
);

insert into feed_sequencia (id, ultimo) values (1, 0);

-- RLS (política igual à da V5/V9).
alter table feed enable row level security;
alter table feed force row level security;
create policy feed_isolamento on feed
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint);

-- Append-only (DA-78): item publicado não muda. TRUNCATE fica fora do trigger, como na V2; o papel não tem o grant.
create trigger feed_append_only
    before update or delete on feed
    for each row execute function recusar_alteracao_ledger();

-- Condicional, como na V9.
do $$
begin
    if exists (select 1 from pg_roles where rolname = 'fiscal_app') then
        grant select, insert on feed to fiscal_app;
        grant select, update on feed_sequencia to fiscal_app;
    end if;
end
$$;
