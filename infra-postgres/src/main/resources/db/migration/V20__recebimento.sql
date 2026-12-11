-- Recebimento push (E5-S02; CLAUDE.md §6.4, §8; DA-70, DA-71, DA-74). Número 20 porque V14–V19 ficam
-- para planos em aberto (DA-74).
-- recebimento é imutável (inv. 6); o status sai de recebimento_resultado, append-only (status atual =
-- última linha; sem linha = RECEBIDO). FKs compostas com tenant_id: o banco recusa vínculo entre tenants.
-- A FK de proveniencia.recebimento_id (V8) entra na E5-S03.

create table agente (
    id               bigint generated always as identity primary key,
    tenant_id        bigint      not null references tenant (id),
    nome             text        not null,
    so               text,
    versao           text,
    ultimo_heartbeat timestamptz,
    status           text        not null check (status in ('PENDENTE', 'ATIVO', 'REVOGADO')),
    -- SHA-256 hex do token (DA-70); o token em claro nunca é gravado.
    credencial_hash  char(64)    unique check (credencial_hash ~ '^[0-9a-f]{64}$'),
    ativado_em       timestamptz,
    revogado_em      timestamptz,
    unique (tenant_id, id)
);

create table recebimento (
    id             bigint generated always as identity primary key,
    tenant_id      bigint      not null references tenant (id),
    canal          text        not null check (canal in ('AGENTE', 'EMAIL', 'UPLOAD')),
    agente_id      bigint,
    sha256         char(64)    not null check (sha256 ~ '^[0-9a-f]{64}$'),
    blob_ref       text        not null,
    nome_original  text        check (char_length(nome_original) <= 255),
    caminho_origem text        check (char_length(caminho_origem) <= 1024),
    tamanho        bigint      not null check (tamanho >= 0),
    recebido_em    timestamptz not null,
    unique (tenant_id, sha256),
    unique (tenant_id, id),
    foreign key (tenant_id, agente_id) references agente (tenant_id, id),
    constraint recebimento_agente_so_no_canal_agente check ((canal = 'AGENTE') = (agente_id is not null))
);

-- motivo é código (ex.: XML_INSEGURO, ZIP_BOMBA), nunca texto livre: não ecoa conteúdo (inv. 13).
create table recebimento_resultado (
    id             bigint generated always as identity primary key,
    tenant_id      bigint      not null,
    recebimento_id bigint      not null,
    status         text        not null check (status in ('ACEITO', 'REJEITADO', 'DUPLICADO')),
    motivo         text        check (motivo ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    ocorrido_em    timestamptz not null,
    foreign key (tenant_id, recebimento_id) references recebimento (tenant_id, id),
    constraint recebimento_resultado_rejeitado_exige_motivo check (status <> 'REJEITADO' or motivo is not null)
);

create index recebimento_resultado_recebimento_idx on recebimento_resultado (tenant_id, recebimento_id, id);

-- RLS igual à V5/V9: tenant de app.tenant_id, local à transação; sem tenant, zero linhas.
alter table agente enable row level security;
alter table agente force row level security;
create policy agente_isolamento on agente
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint);

alter table recebimento enable row level security;
alter table recebimento force row level security;
create policy recebimento_isolamento on recebimento
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint);

alter table recebimento_resultado enable row level security;
alter table recebimento_resultado force row level security;
create policy recebimento_resultado_isolamento on recebimento_resultado
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint);

-- Inv. 6: UPDATE/DELETE recusados também para superuser; TRUNCATE fica fora do trigger, como na V2,
-- e o papel da aplicação não tem esse grant.
create trigger recebimento_append_only
    before update or delete on recebimento
    for each row execute function recusar_alteracao_ledger();

create trigger recebimento_resultado_append_only
    before update or delete on recebimento_resultado
    for each row execute function recusar_alteracao_ledger();

-- agente: só leitura pela aplicação; provisão por SQL até a ativação da Fase 7.
grant select, insert on recebimento, recebimento_resultado to fiscal_app;
grant select on agente to fiscal_app;
