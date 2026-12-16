-- Ativação do agente por código de uso único e trilha append-only (CLAUDE.md §10.4, §14 "Trilha"; E5-S09, DA-113).
-- A ativação passa pela função security definer ativar_agente(...) do papel fiscal_ativador (fim do arquivo).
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

-- Ativação (DA-113). O agente ainda não tem tenant e agente tem RLS forçada: mesmo molde da V21, com um papel
-- próprio sem login, que só vê e altera as colunas da ativação. Um único UPDATE, condicionado a PENDENTE e não
-- expirado, zera o hash do código: o uso único é atômico e, de ativações simultâneas, só uma vence (a outra
-- reavalia o WHERE depois do lock da linha e não encontra nada). O evento ATIVADO sai na mesma instrução.
do $$
begin
    if not exists (select 1 from pg_roles where rolname = 'fiscal_ativador') then
        create role fiscal_ativador nologin nosuperuser nobypassrls;
    end if;
    execute format('grant usage on schema %I to fiscal_ativador', current_schema());
end;
$$;

grant select (id, tenant_id, status, codigo_ativacao_hash, codigo_expira_em) on agente to fiscal_ativador;
grant update (status, credencial_hash, ativado_em, codigo_ativacao_hash, nome, so, versao) on agente to fiscal_ativador;
grant insert on agente_evento to fiscal_ativador;

-- Permissivas e só para esse papel: somam-se às políticas por tenant sem afrouxá-las para os demais.
create policy agente_leitura_ativador on agente for select to fiscal_ativador using (true);
create policy agente_ativacao_ativador on agente for update to fiscal_ativador using (true) with check (true);
create policy agente_evento_ativador on agente_evento for insert to fiscal_ativador
    with check (tipo = 'ATIVADO' and ator = 'AGENTE');

do $$
begin
    execute format($f$
        create function ativar_agente(p_codigo_hash text, p_credencial_hash text, p_nome text, p_so text,
                                      p_versao text, p_agora timestamptz)
            returns table (agente_id bigint, tenant_id bigint)
        language sql volatile security definer set search_path = %I, pg_temp
        as 'with ativado as (
                update agente a
                   set status = ''ATIVO'', credencial_hash = p_credencial_hash, ativado_em = p_agora,
                       codigo_ativacao_hash = null, nome = p_nome, so = p_so, versao = p_versao
                 where a.codigo_ativacao_hash = p_codigo_hash and a.status = ''PENDENTE''
                   and a.codigo_expira_em > p_agora
                returning a.id, a.tenant_id
            ), evento as (
                insert into agente_evento (tenant_id, agente_id, tipo, ator, ocorrido_em)
                select tenant_id, id, ''ATIVADO'', ''AGENTE'', p_agora from ativado
            )
            select id, tenant_id from ativado'
    $f$, current_schema());
end;
$$;

alter function ativar_agente(text, text, text, text, text, timestamptz) owner to fiscal_ativador;
revoke execute on function ativar_agente(text, text, text, text, text, timestamptz) from public;
grant execute on function ativar_agente(text, text, text, text, text, timestamptz) to fiscal_app;
