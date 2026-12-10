-- Autenticação do agente na porta push (E5-S02; DA-70). O filtro HTTP ainda não sabe o tenant, mas agente
-- tem RLS forçada (V20). Mesmo molde da V11: papel próprio sem login, que só vê as colunas necessárias, e uma
-- função security definer dele que recebe o SHA-256 do token e devolve só (agente_id, tenant_id) de agente
-- ATIVO e não revogado. O token em claro nunca chega ao banco.

do $$
begin
    if not exists (select 1 from pg_roles where rolname = 'fiscal_autenticador') then
        create role fiscal_autenticador nologin nosuperuser nobypassrls;
    end if;
    execute format('grant usage on schema %I to fiscal_autenticador', current_schema());
end;
$$;

grant select (id, tenant_id, status, credencial_hash, revogado_em) on agente to fiscal_autenticador;

-- Permissiva e só para esse papel: soma-se à política por tenant da V20 sem afrouxá-la para os demais.
create policy agente_leitura_autenticador on agente for select to fiscal_autenticador using (true);

do $$
begin
    execute format($f$
        create function autenticar_agente(p_hash text)
            returns table (agente_id bigint, tenant_id bigint)
        language sql stable security definer set search_path = %I, pg_temp
        as 'select a.id, a.tenant_id from agente a
            where a.credencial_hash = p_hash and a.status = ''ATIVO'' and a.revogado_em is null'
    $f$, current_schema());
end;
$$;

alter function autenticar_agente(text) owner to fiscal_autenticador;
revoke execute on function autenticar_agente(text) from public;
grant execute on function autenticar_agente(text) to fiscal_app;
