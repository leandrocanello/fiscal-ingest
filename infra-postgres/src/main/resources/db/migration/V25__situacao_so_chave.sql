-- E3-S12 (DA-103): nota de saída conhecida só pela chave (evento de saída sem XML, ADR-032).
-- SO_CHAVE é a menor situação da ordem (SituacaoDocumento); a fusão nunca regride.
alter table documento
    drop constraint documento_situacao_check,
    add constraint documento_situacao_check
        check (situacao in ('SO_CHAVE', 'SO_RESUMO', 'AUTORIZADA', 'CANCELADA', 'DENEGADA'));
