-- Certificado de uma coleta (E4-S07, DA-90): depois do claim, o worker precisa de (tenant_id, certificado_id)
-- para abrir o cofre, mas a coleta não tem tenant (§8.1) e a certificado tem RLS forçada (V17). Como na V18,
-- a leitura passa pelo papel fiscal_vigia_certificado e por uma função security definer dele, que devolve
-- só os dois ids (privilégio mínimo, §13). O cofre continua conferindo o tenant ao abrir.
-- V22 fica reservada ao feed (DA-78).

-- Por coluna: só as que a função usa. estado_coleta não tem RLS (não tem tenant).
grant select (fonte, cnpj_consultado, ambiente, certificado_id) on estado_coleta to fiscal_vigia_certificado;

-- search_path fixo (com o schema desta migração) contra sequestro de nomes numa função security definer.
do $$
begin
    execute format($f$
        create function certificado_da_coleta(p_fonte text, p_cnpj text, p_ambiente text)
        returns table (tenant_id bigint, certificado_id bigint)
        language sql stable security definer set search_path = %I, pg_temp
        as 'select c.tenant_id, c.id
            from estado_coleta e join certificado c on c.id = e.certificado_id
            where e.fonte = p_fonte and e.cnpj_consultado = p_cnpj and e.ambiente = p_ambiente'
    $f$, current_schema());
end;
$$;

alter function certificado_da_coleta(text, text, text) owner to fiscal_vigia_certificado;
revoke execute on function certificado_da_coleta(text, text, text) from public;

-- Condicional, como na V9/V11/V18.
do $$
begin
    if exists (select 1 from pg_roles where rolname = 'fiscal_app') then
        grant execute on function certificado_da_coleta(text, text, text) to fiscal_app;
    end if;
end
$$;
