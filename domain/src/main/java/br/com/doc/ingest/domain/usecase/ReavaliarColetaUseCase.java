package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.coleta.Ator;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.EstadoColeta;
import br.com.doc.ingest.domain.coleta.EstadoColetaRepositorio;
import br.com.doc.ingest.domain.coleta.FatosColeta;
import br.com.doc.ingest.domain.coleta.MaquinaEstadosColeta;
import br.com.doc.ingest.domain.coleta.ResultadoTransicao;
import br.com.doc.ingest.domain.coleta.SituacaoCertificado;
import br.com.doc.ingest.domain.coleta.TransicoesColeta;
import br.com.doc.ingest.domain.consentimento.ConsentimentoColeta;

import java.util.Objects;
import java.util.Optional;

/**
 * Reavalia o estado de uma chave de coleta a partir dos fatos (consentimento, certificado, pausa) e, se o estado
 * pedido pela {@link MaquinaEstadosColeta#decidir} for outro, transiciona com auditoria (ator {@code SISTEMA}).
 * Em conflito (alguém mudou o estado no meio) relê uma vez e tenta de novo; persistindo, devolve o conflito.
 * A situação do certificado vem do chamador: o cofre fica fora.
 */
public final class ReavaliarColetaUseCase {

    private static final String MOTIVO = "reavaliação automática por consentimento/certificado";

    private final ConsentimentoColeta consentimento;
    private final TransicoesColeta transicoes;
    private final EstadoColetaRepositorio estados;

    public ReavaliarColetaUseCase(ConsentimentoColeta consentimento, TransicoesColeta transicoes,
                                  EstadoColetaRepositorio estados) {
        this.consentimento = Objects.requireNonNull(consentimento, "consentimento");
        this.transicoes = Objects.requireNonNull(transicoes, "transicoes");
        this.estados = Objects.requireNonNull(estados, "estados");
    }

    public ResultadoTransicao reavaliar(ChaveColeta chave, SituacaoCertificado certificado, boolean pausado) {
        Objects.requireNonNull(chave, "chave");
        Objects.requireNonNull(certificado, "certificado");
        var fatos = new FatosColeta(consentimento.consentida(chave), certificado, pausado);
        ResultadoTransicao resultado = tentar(chave, fatos);
        if (resultado instanceof ResultadoTransicao.Conflito) {
            resultado = tentar(chave, fatos);
        }
        return resultado;
    }

    private ResultadoTransicao tentar(ChaveColeta chave, FatosColeta fatos) {
        Optional<EstadoColeta> atual = estados.estadoAtual(chave);
        if (atual.isEmpty()) {
            return new ResultadoTransicao.Conflito(Optional.empty());
        }
        EstadoColeta pedido = MaquinaEstadosColeta.decidir(atual.get(), fatos);
        if (MaquinaEstadosColeta.ehNoOp(atual.get(), pedido)) {
            return new ResultadoTransicao.SemMudanca();
        }
        return transicoes.transicionar(chave, atual.get(), pedido, MOTIVO, Ator.SISTEMA);
    }
}
