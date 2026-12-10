package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.Ator;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.EstadoColeta;
import br.com.doc.ingest.domain.coleta.MaquinaEstadosColeta;
import br.com.doc.ingest.domain.coleta.ResultadoTransicao;
import br.com.doc.ingest.domain.coleta.TransicoesColeta;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link TransicoesColeta} em Postgres. O {@code update ... where estado = :de} e a linha de
 * {@code estado_coleta_transicao} saem na mesma transação. Só a coluna {@code estado} (e {@code atualizado_em})
 * muda: cursor, versão, lease e bloqueio não são tocados.
 */
public final class JdbiTransicoesColeta implements TransicoesColeta {

    private final Jdbi jdbi;
    private final Clock clock;

    public JdbiTransicoesColeta(Jdbi jdbi, Clock clock) {
        this.jdbi = jdbi;
        this.clock = clock;
    }

    @Override
    public ResultadoTransicao transicionar(ChaveColeta chave, EstadoColeta de, EstadoColeta para, String motivo, Ator ator) {
        Objects.requireNonNull(chave, "chave");
        Objects.requireNonNull(de, "de");
        Objects.requireNonNull(para, "para");
        Objects.requireNonNull(ator, "ator");
        if (motivo == null || motivo.isBlank()) {
            throw new IllegalArgumentException("motivo obrigatório");
        }
        if (MaquinaEstadosColeta.ehNoOp(de, para)) {
            return new ResultadoTransicao.SemMudanca();
        }
        if (!MaquinaEstadosColeta.permitida(de, para, ator)) {
            return new ResultadoTransicao.Recusada(de, para);
        }
        Timestamp agora = Timestamp.from(clock.instant());
        return jdbi.inTransaction(h -> {
            int mudou = h.createUpdate("""
                            update estado_coleta set estado = :para, atualizado_em = :agora
                            where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente and estado = :de
                            """)
                    .bind("para", para.name()).bind("de", de.name()).bind("agora", agora)
                    .bind("fonte", chave.fonte().id()).bind("cnpj", chave.cnpj().valor())
                    .bind("ambiente", chave.ambiente().name())
                    .execute();
            if (mudou == 0) {
                return new ResultadoTransicao.Conflito(estadoAtual(h, chave));
            }
            h.createUpdate("""
                            insert into estado_coleta_transicao
                                (fonte, cnpj_consultado, ambiente, de, para, motivo, ator, ocorrido_em)
                            values (:fonte, :cnpj, :ambiente, :de, :para, :motivo, :ator, :agora)
                            """)
                    .bind("fonte", chave.fonte().id()).bind("cnpj", chave.cnpj().valor())
                    .bind("ambiente", chave.ambiente().name())
                    .bind("de", de.name()).bind("para", para.name())
                    .bind("motivo", motivo).bind("ator", ator.name()).bind("agora", agora)
                    .execute();
            return new ResultadoTransicao.Aplicada(de, para);
        });
    }

    private static Optional<EstadoColeta> estadoAtual(Handle h, ChaveColeta chave) {
        return h.createQuery("""
                        select estado from estado_coleta
                        where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente
                        """)
                .bind("fonte", chave.fonte().id()).bind("cnpj", chave.cnpj().valor())
                .bind("ambiente", chave.ambiente().name())
                .mapTo(String.class).findOne().map(EstadoColeta::valueOf);
    }
}
