-- Consentimento da coleta sem tenant (E4-S03, D1 (a) e D2 (a)): a coleta é por (fonte, cnpj_consultado, ambiente),
-- sem tenant (§8.1); o consentimento COLETA_DFE é por empresa, com tenant e RLS forçada. A leitura passa pelo papel
-- fiscal_roteador (o mesmo da V11, criado aqui se ainda não existir), que só vê as colunas necessárias, e por uma
-- função security definer dele que devolve só um booleano (privilégio mínimo, §13).
-- Regra: basta um tenant ativo, com empresa ativa do (cnpj, ambiente), com COLETA_DFE vigente — inclusive o
-- escritório. Vigência igual à do domínio: concedido_em <= agora < valido_ate e sem revogação com revogado_em <= agora.

do $$
begin
    if not exists (select 1 from pg_roles where rolname = 'fiscal_roteador') then
        create role fiscal_roteador nologin nosuperuser nobypassrls;
    end if;
    execute format('grant usage on schema %I to fiscal_roteador', current_schema());
end;
$$;

grant select (id, tenant_id, cnpj, ambiente, ativo) on empresa to fiscal_roteador;
grant select (id, ativo) on tenant to fiscal_roteador;
grant select (id, tenant_id, empresa_id, finalidade, concedido_em, valido_ate, revogado_em, revoga_id)
    on consentimento to fiscal_roteador;

-- Permissivas e só para esse papel: somam-se às políticas por tenant sem afrouxá-las para os demais.
-- (Se a V11 já criou a de empresa, esta é só a do consentimento; a de empresa vem de lá.)
do $$
begin
    if not exists (select 1 from pg_policies where schemaname = current_schema()
                   and tablename = 'empresa' and policyname = 'empresa_leitura_roteador') then
        create policy empresa_leitura_roteador on empresa for select to fiscal_roteador using (true);
    end if;
end;
$$;
create policy tenant_leitura_roteador on tenant for select to fiscal_roteador using (true);
create policy consentimento_leitura_roteador on consentimento for select to fiscal_roteador using (true);

-- search_path fixo (com o schema desta migração) contra sequestro de nomes numa função security definer.
do $$
begin
    execute format($f$
        create function coleta_consentida(p_cnpj text, p_ambiente text, p_agora timestamptz) returns boolean
        language sql stable security definer set search_path = %I, pg_temp
        as 'select exists (
                select 1
                from empresa e
                join tenant t on t.id = e.tenant_id and t.ativo
                join consentimento c on c.tenant_id = e.tenant_id and c.empresa_id = e.id
                where e.cnpj = p_cnpj and e.ambiente = p_ambiente and e.ativo
                  and c.finalidade = ''COLETA_DFE'' and c.revoga_id is null
                  and c.concedido_em <= p_agora
                  and (c.valido_ate is null or c.valido_ate > p_agora)
                  and not exists (select 1 from consentimento r
                                  where r.revoga_id = c.id and r.tenant_id = c.tenant_id
                                    and r.revogado_em <= p_agora))'
    $f$, current_schema());
end;
$$;

alter function coleta_consentida(text, text, timestamptz) owner to fiscal_roteador;
revoke execute on function coleta_consentida(text, text, timestamptz) from public;

do $$
begin
    if exists (select 1 from pg_roles where rolname = 'fiscal_app') then
        grant execute on function coleta_consentida(text, text, timestamptz) to fiscal_app;
    end if;
end
$$;
