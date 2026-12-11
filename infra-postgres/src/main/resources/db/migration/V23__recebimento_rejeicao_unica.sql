-- No máximo uma rejeição por recebimento (E5-S02; DA-84, DA-85). O processor pode reler a mensagem
-- push.recebidos (outbox pelo menos uma vez); o índice torna a gravação exatamente uma vez.
-- Número 23 porque a V22 está reservada para o feed da E5-S04 (DA-78).
create unique index recebimento_resultado_rejeicao_unica
    on recebimento_resultado (recebimento_id)
    where status = 'REJEITADO';
