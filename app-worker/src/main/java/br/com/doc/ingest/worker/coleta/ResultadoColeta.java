package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.model.Nsu;

import java.time.Instant;

/** Desfecho de {@link ColetorDeCnpj#coletar}: o que aconteceu com o CNPJ neste ciclo. */
public sealed interface ResultadoColeta {

    /** Chegou ao fim das páginas; lease liberado com a pausa padrão. */
    record Concluida(int paginas, int documentos) implements ResultadoColeta { }

    /** Parou no máximo de páginas com mais por buscar; reagendado para já. */
    record LimiteDePaginas(int paginas, int documentos) implements ResultadoColeta { }

    /** Documento sem blob gravado (inv. 5): nada foi confirmado. */
    record FalhaGravacao(Nsu nsu) implements ResultadoColeta { }

    /** O lease não é mais deste dono: outro worker assumiu; nada foi consultado. */
    record PerdeuLease() implements ResultadoColeta { }

    /** Fonte sem novidade: bloqueio registrado até o fim da janela (≈1h). */
    record Vazia(Instant bloqueadoAte) implements ResultadoColeta { }

    /** Fonte recusou por consumo (656): ALERTA CRÍTICO; bloqueado até o instante indicado. */
    record LimiteAtingido(Instant bloqueadoAte) implements ResultadoColeta { }

    /** Indisponibilidade temporária: cursor intacto; reagendado para {@code reagendadoPara}. */
    record IndisponivelTemporario(Instant reagendadoPara) implements ResultadoColeta { }

    /** Serviço fora: cursor intacto; reagendado (circuit breaker é da E4-S05). */
    record ServicoFora(Instant reagendadoPara) implements ResultadoColeta { }

    /** Falha de autenticação: o estado CERT_* é decidido por quem chama (E4-S03). */
    record ErroAutenticacao(String motivo) implements ResultadoColeta { }

    /** Falha definitiva: o estado ERRO_DEFINITIVO é decidido por quem chama (E4-S03). */
    record IndisponivelDefinitivo(String motivo) implements ResultadoColeta { }

    /** Outro fetcher confirmou antes (CAS): parou sem repetir a consulta. */
    record ConflitoDeVersao(long versaoAtual) implements ResultadoColeta { }

    /** CAS recusou por retrocesso de NSU (inv. 1): nada gravado; ALERTA. */
    record RetrocessoRecusado(Nsu ultNsuAtual) implements ResultadoColeta { }

    /** Sem credencial utilizável para o CNPJ: lease solto com a pausa de falha; adapter não chamado. */
    record SemCredencial(MotivoSemCredencial motivo) implements ResultadoColeta { }

    /** Fonte ou ambiente sem adapter configurado neste worker: lease solto com a pausa de falha. */
    record SemAdapter() implements ResultadoColeta { }

    /** Por que não houve credencial (sem segredo, sem ids). */
    enum MotivoSemCredencial { SEM_CERTIFICADO, NAO_ENCONTRADO, VENCIDO, INDISPONIVEL }
}
