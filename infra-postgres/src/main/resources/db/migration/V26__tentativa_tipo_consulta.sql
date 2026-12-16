-- E3-S11: ledger_tentativa registra toda consulta à fonte, com o tipo (distribuição ou pontual) e o NSU
-- pedido no consNSU. É a base do orçamento persistente dos pontuais (consNSU + consChNFe somam; D2) e do
-- relatório de NSU. Continua append-only (trigger da V2) e o fiscal_app só tem select/insert (V4).

alter table ledger_tentativa
    add column tipo text not null default 'DISTRIBUICAO'
        check (tipo in ('DISTRIBUICAO', 'CONS_NSU', 'CONS_CHAVE')),
    add column nsu_pedido bigint;

create index ledger_tentativa_tipo_idx
    on ledger_tentativa (fonte, cnpj_consultado, ambiente, tipo, iniciada_em);
