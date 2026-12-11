-- Certificados vencendo entre tenants (E4-S06, DA-68): a porta vencendoAte lê todos os tenants, mas a
-- certificado tem RLS forçada (V14), que vale até para o dono. Como na V11, a leitura passa por um papel
-- próprio, sem login, com grant só por coluna, e por uma função security definer dele (privilégio mínimo, §13).
-- Papéis são globais no cluster: a criação é idempotente, como na V4/V11.

do $$
begin
    if not exists (select 1 from pg_roles where rolname = 'fiscal_vigia_certificado') then
        create role fiscal_vigia_certificado nologin nosuperuser nobypassrls;
    end if;
    execute format('grant usage on schema %I to fiscal_vigia_certificado', current_schema());
end;
$$;

-- Por coluna (as do CertificadoGuardado): coluna nova não fica legível sem um grant explícito.
grant select (id, tenant_id, titular_empresa_id, cnpj, fingerprint, pfx_cifrado_ref, pfx_cifrado_sha256,
              senha_cifrada_ref, senha_cifrada_sha256, valido_de, valido_ate, enviado_em, enviado_por)
    on certificado to fiscal_vigia_certificado;

-- Permissiva e só para esse papel: soma-se à política por tenant da V14 sem afrouxá-la para os demais.
create policy certificado_leitura_vigia on certificado for select to fiscal_vigia_certificado using (true);

-- search_path fixo (com o schema desta migração) contra sequestro de nomes numa função security definer.
do $$
begin
    execute format($f$
        create function certificados_vencendo_ate(p_limite timestamptz)
        returns table (id bigint, tenant_id bigint, titular_empresa_id bigint, cnpj char(14), fingerprint char(64),
                       pfx_cifrado_ref text, pfx_cifrado_sha256 char(64), senha_cifrada_ref text,
                       senha_cifrada_sha256 char(64), valido_de timestamptz, valido_ate timestamptz,
                       enviado_em timestamptz, enviado_por text)
        language sql stable security definer set search_path = %I, pg_temp
        as 'select c.id, c.tenant_id, c.titular_empresa_id, c.cnpj, c.fingerprint, c.pfx_cifrado_ref,
                   c.pfx_cifrado_sha256, c.senha_cifrada_ref, c.senha_cifrada_sha256, c.valido_de, c.valido_ate,
                   c.enviado_em, c.enviado_por
            from certificado c
            where c.valido_ate <= p_limite
            order by c.valido_ate, c.id'
    $f$, current_schema());
end;
$$;

alter function certificados_vencendo_ate(timestamptz) owner to fiscal_vigia_certificado;
revoke execute on function certificados_vencendo_ate(timestamptz) from public;

-- Condicional, como na V9/V11.
do $$
begin
    if exists (select 1 from pg_roles where rolname = 'fiscal_app') then
        grant execute on function certificados_vencendo_ate(timestamptz) to fiscal_app;
    end if;
end
$$;
