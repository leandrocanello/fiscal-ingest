package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.adapter.BuscarUmResultado;
import br.com.doc.ingest.domain.adapter.ConsultaPontualPort;
import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.PosicaoColeta;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.FaixaNsu;
import br.com.doc.ingest.domain.ledger.NsuLedger;
import br.com.doc.ingest.domain.ledger.PoliticaRecuperacao;
import br.com.doc.ingest.domain.ledger.RegistroRecuperacao;
import br.com.doc.ingest.domain.ledger.RegistroTentativas;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.ledger.TipoConsulta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Documento;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.domain.outbox.CodificadorColetado;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RecuperarGapUseCase (E3-S11): recupera buracos do ledger por consNSU dentro do orçamento, gravando
 * tentativa + ledger + {@code docs.coletados} pela porta atômica {@link RegistroRecuperacao}.
 *
 * <p>Mudança de comportamento em relação à versão anterior (A5 e D4): o {@code Vazio} deixa de fechar o
 * buraco com {@code DESCARTADO} (só a tentativa fica registrada), e a chave da coleta ganha o ambiente
 * ({@link PosicaoColeta} no lugar de {@code (fonte, cnpj)}).
 */
@DisplayName("RecuperarGapUseCase (recuperação de buracos por consNSU)")
class RecuperarGapUseCaseTest {

    private static final Instant AGORA = Instant.parse("2026-12-16T10:00:00Z");
    private static final String SHA = "a".repeat(64);

    private final ChaveColeta chave =
            new ChaveColeta(new FonteId("NFE_AN"), new Cnpj("12345678000195"), Ambiente.HOMOLOGACAO);
    private final PoliticaRecuperacao ligada = PoliticaRecuperacao.PADRAO.comLigada(true);

    private final LedgerFake ledger = new LedgerFake();
    private final ConsultaFake consulta = new ConsultaFake();
    private final TentativasFake tentativas = new TentativasFake();
    private final RegistroFake registro = new RegistroFake();
    private final CodificadorColetado codificador = (c, d) -> new MensagemOutbox(
            "docs.coletados", c.cnpj().valor(), 1, "idem:" + d.nsu().valor(), "{\"nsu\":" + d.nsu().valor() + "}");

    private RecuperarGapUseCase useCase(PoliticaRecuperacao politica) {
        return new RecuperarGapUseCase(ledger, consulta, tentativas, registro, codificador,
                Clock.fixed(AGORA, ZoneOffset.UTC), politica);
    }

    private PosicaoColeta posicao(long ultNsu) {
        return new PosicaoColeta(chave, new Cursor(String.valueOf(ultNsu)), new Nsu(ultNsu), 7);
    }

    @Test
    void okRegistraEntradaComBlobSchemaEStatusEMensagem() {
        ledger.faixas = List.of(faixa(3, 3));
        consulta.responder(3, ok(3, StatusNsu.RESUMO, true));

        ResultadoRecuperacao r = useCase(ligada).executar(posicao(10), "w1");

        assertThat(r.recuperados()).containsExactly(new Nsu(3));
        assertThat(registro.chamadas).hasSize(1);
        Chamada c = registro.chamadas.get(0);
        assertThat(c.tentativa().tipo()).isEqualTo(TipoConsulta.CONS_NSU);
        assertThat(c.tentativa().nsuPedido()).contains(new Nsu(3));
        assertThat(c.tentativa().desfecho()).isEqualTo("Ok");
        assertThat(c.tentativa().qtdDocs()).isEqualTo(1);
        assertThat(c.tentativa().workerId()).isEqualTo("w1");
        assertThat(c.tentativa().chave()).isEqualTo(chave);
        assertThat(c.tentativa().cursorIn()).isEmpty();
        assertThat(c.entrada()).contains(new EntradaLedger(new Nsu(3), StatusNsu.RESUMO,
                Optional.of(new BlobRef("raw/3.xml", SHA)), Optional.of("resNFe_v1.01.xsd")));
        assertThat(c.mensagem()).map(MensagemOutbox::chaveIdempotencia).contains("idem:3");
        assertThat(tentativas.registradas).as("a tentativa vai pela porta atômica, não à parte").isEmpty();
    }

    @Test
    void okSemBlobNaoRegistraNoLedger() {
        ledger.faixas = List.of(faixa(3, 4));
        consulta.responder(3, ok(3, StatusNsu.BAIXADO, false));
        consulta.responder(4, ok(4, StatusNsu.BAIXADO, true));

        ResultadoRecuperacao r = useCase(ligada).executar(posicao(10), "w1");

        Chamada c3 = registro.chamadas.get(0);
        assertThat(c3.tentativa().nsuPedido()).contains(new Nsu(3));
        assertThat(c3.entrada()).as("inv. 5: sem bruto gravado, nada no ledger").isEmpty();
        assertThat(c3.mensagem()).isEmpty();
        assertThat(r.recuperados()).containsExactly(new Nsu(4));
        assertThat(r.pendentes()).as("o NSU volta a ser buraco aberto").containsExactly(new Nsu(3));
    }

    @Test
    void vazioSoRegistraTentativa() {
        ledger.faixas = List.of(faixa(5, 5));
        consulta.responder(5, new BuscarUmResultado(Optional.empty(), new Desfecho.Vazio()));

        ResultadoRecuperacao r = useCase(ligada).executar(posicao(10), "w1");

        assertThat(registro.chamadas).singleElement().satisfies(c -> {
            assertThat(c.tentativa().desfecho()).isEqualTo("Vazio");
            assertThat(c.tentativa().qtdDocs()).isZero();
            assertThat(c.entrada()).as("D4: Vazio não fecha o buraco").isEmpty();
            assertThat(c.mensagem()).isEmpty();
        });
        assertThat(r.recuperados()).isEmpty();
        assertThat(r.pendentes()).containsExactly(new Nsu(5));
    }

    @Test
    void indisponivelDefinitivoGravaForaPrazo() {
        ledger.faixas = List.of(faixa(2, 2));
        consulta.responder(2, new BuscarUmResultado(Optional.empty(),
                new Desfecho.IndisponivelDefinitivo("fora do prazo")));

        ResultadoRecuperacao r = useCase(ligada).executar(posicao(10), "w1");

        assertThat(r.foraDoPrazo()).containsExactly(new Nsu(2));
        Chamada c = registro.chamadas.get(0);
        assertThat(c.entrada()).contains(new EntradaLedger(new Nsu(2), StatusNsu.FORA_PRAZO));
        assertThat(c.mensagem()).isEmpty();
        assertThat(c.tentativa().desfecho()).isEqualTo("IndisponivelDefinitivo");
    }

    @Test
    void limiteAtingidoParaEDevolveRetryApos() {
        ledger.faixas = List.of(faixa(2, 4));
        consulta.responder(2, ok(2, StatusNsu.BAIXADO, true));
        consulta.responder(3, new BuscarUmResultado(Optional.empty(),
                new Desfecho.LimiteAtingido(Duration.ofMinutes(60))));

        ResultadoRecuperacao r = useCase(ligada).executar(posicao(10), "w1");

        assertThat(consulta.chamados).containsExactly(new Nsu(2), new Nsu(3));
        assertThat(r.recuperados()).containsExactly(new Nsu(2));
        assertThat(r.pendentes()).containsExactly(new Nsu(3), new Nsu(4));
        assertThat(r.limiteAtingido()).contains(Duration.ofMinutes(60));
        assertThat(registro.chamadas).hasSize(2);
        assertThat(registro.chamadas.get(1).tentativa().desfecho()).isEqualTo("LimiteAtingido");
        assertThat(registro.chamadas.get(1).entrada()).isEmpty();
    }

    @Test
    void temporarioServicoForaEAutenticacaoParam() {
        for (Desfecho falha : List.of(new Desfecho.IndisponivelTemporario(Duration.ofMinutes(5)),
                new Desfecho.ServicoFora("parado"), new Desfecho.ErroAutenticacao("cert"))) {
            LedgerFake l = new LedgerFake();
            l.faixas = List.of(faixa(2, 3));
            ConsultaFake c = new ConsultaFake();
            c.responder(2, new BuscarUmResultado(Optional.empty(), falha));
            RegistroFake reg = new RegistroFake();

            ResultadoRecuperacao r = new RecuperarGapUseCase(l, c, tentativas, reg, codificador,
                    Clock.fixed(AGORA, ZoneOffset.UTC), ligada).executar(posicao(10), "w1");

            assertThat(c.chamados).as(Tentativa.nomeDe(falha)).containsExactly(new Nsu(2));
            assertThat(r.pendentes()).containsExactly(new Nsu(2), new Nsu(3));
            assertThat(r.limiteAtingido()).isEmpty();
            assertThat(reg.chamadas).singleElement().satisfies(ch -> {
                assertThat(ch.tentativa().desfecho()).isEqualTo(Tentativa.nomeDe(falha));
                assertThat(ch.entrada()).isEmpty();
            });
        }
    }

    @Test
    void naoConsultaForaDoPlano() {
        // orçamento por CNPJ esgotado: nada é consultado
        ledger.faixas = List.of(faixa(2, 4));
        tentativas.usadosCnpj = 10;
        ResultadoRecuperacao semOrcamento = useCase(ligada).executar(posicao(10), "w1");
        assertThat(consulta.chamados).isEmpty();
        assertThat(semOrcamento.pendentes()).isEmpty();

        // orçamento global quase esgotado + NSU 2 com Vazio recente + NSU 3 esgotado
        tentativas.usadosCnpj = 0;
        tentativas.usadosGlobal = 19;
        tentativas.vazios = Map.of(
                new Nsu(2), List.of(AGORA.minus(Duration.ofHours(1))),
                new Nsu(3), List.of(AGORA.minus(Duration.ofDays(3)), AGORA.minus(Duration.ofDays(2)),
                        AGORA.minus(Duration.ofDays(1))));
        consulta.responder(4, ok(4, StatusNsu.BAIXADO, true));
        ResultadoRecuperacao r = useCase(ligada).executar(posicao(10), "w1");

        assertThat(consulta.chamados).containsExactly(new Nsu(4));
        assertThat(r.esgotados()).containsExactly(new Nsu(3));
        assertThat(tentativas.desdeCnpj).isEqualTo(AGORA.minus(Duration.ofHours(1)));
        assertThat(tentativas.desdeGlobal).isEqualTo(AGORA.minus(Duration.ofHours(1)));
        assertThat(tentativas.ambienteGlobal).isEqualTo(Ambiente.HOMOLOGACAO);

        // desligada: nem olha o ledger
        LedgerFake l = new LedgerFake();
        ConsultaFake c = new ConsultaFake();
        ResultadoRecuperacao desligada = new RecuperarGapUseCase(l, c, tentativas, registro, codificador,
                Clock.fixed(AGORA, ZoneOffset.UTC), PoliticaRecuperacao.PADRAO).executar(posicao(10), "w1");
        assertThat(c.chamados).isEmpty();
        assertThat(l.tetosPedidos).isEmpty();
        assertThat(desligada).isEqualTo(ResultadoRecuperacao.vazio());
    }

    @Test
    void naoTocaNaPosicao() {
        ledger.faixas = List.of(faixa(2, 2), faixa(8, 12));
        consulta.responder(2, ok(2, StatusNsu.BAIXADO, true));

        PosicaoColeta antes = posicao(9);
        useCase(ligada).executar(antes, "w1");

        assertThat(ledger.tetosPedidos).as("inv. 1: buracos só até o ultNsu").containsOnly(new Nsu(9));
        assertThat(consulta.chamados).allMatch(n -> !n.ehMaiorQue(new Nsu(9)));
        assertThat(consulta.chamados).containsExactly(new Nsu(2), new Nsu(8), new Nsu(9));
        assertThat(ledger.registrarChamado).as("nada fora da porta atômica").isFalse();
        assertThat(antes).isEqualTo(posicao(9));
    }

    // --- Helpers e dublês ---

    private static FaixaNsu faixa(long de, long ate) {
        return new FaixaNsu(new Nsu(de), new Nsu(ate));
    }

    private BuscarUmResultado ok(long nsu, StatusNsu status, boolean comBlob) {
        Documento d = new Documento(UUID.randomUUID(), chave.fonte(), chave.cnpj(), "55", new Nsu(nsu), AGORA,
                "RESUMO", "resNFe_v1.01.xsd", status, Optional.empty(),
                comBlob ? Optional.of(new BlobRef("raw/" + nsu + ".xml", SHA)) : Optional.empty());
        return new BuscarUmResultado(Optional.of(d), new Desfecho.Ok());
    }

    record Chamada(Tentativa tentativa, Optional<EntradaLedger> entrada, Optional<MensagemOutbox> mensagem) {
    }

    static final class RegistroFake implements RegistroRecuperacao {
        final List<Chamada> chamadas = new ArrayList<>();

        @Override
        public void registrar(Tentativa tentativa, Optional<EntradaLedger> entrada, Optional<MensagemOutbox> mensagem) {
            chamadas.add(new Chamada(tentativa, entrada, mensagem));
        }
    }

    static final class LedgerFake implements NsuLedger {
        List<FaixaNsu> faixas = List.of();
        final List<Nsu> tetosPedidos = new ArrayList<>();
        boolean registrarChamado;

        @Override
        public void registrar(FonteId fonte, Cnpj cnpj, EntradaLedger entrada) {
            registrarChamado = true;
        }

        @Override
        public List<EntradaLedger> listarEntradas(FonteId fonte, Cnpj cnpj) {
            return List.of();
        }

        @Override
        public List<FaixaNsu> buracos(ChaveColeta chave, Nsu teto, int limite) {
            tetosPedidos.add(teto);
            // como o banco: corta no teto
            return faixas.stream().filter(f -> !f.de().ehMaiorQue(teto))
                    .map(f -> f.ate().ehMaiorQue(teto) ? new FaixaNsu(f.de(), teto) : f)
                    .limit(limite).toList();
        }
    }

    static final class ConsultaFake implements ConsultaPontualPort {
        final List<Nsu> chamados = new ArrayList<>();
        final Map<Nsu, BuscarUmResultado> respostas = new HashMap<>();

        void responder(long nsu, BuscarUmResultado r) {
            respostas.put(new Nsu(nsu), r);
        }

        @Override
        public BuscarUmResultado buscarUm(FonteId fonte, Cnpj cnpj, Nsu nsu) {
            chamados.add(nsu);
            return respostas.getOrDefault(nsu, new BuscarUmResultado(Optional.empty(), new Desfecho.Vazio()));
        }
    }

    static final class TentativasFake implements RegistroTentativas {
        final List<Tentativa> registradas = new ArrayList<>();
        int usadosCnpj;
        int usadosGlobal;
        Map<Nsu, List<Instant>> vazios = Map.of();
        Instant desdeCnpj;
        Instant desdeGlobal;
        Ambiente ambienteGlobal;

        @Override
        public long registrar(Tentativa tentativa) {
            registradas.add(tentativa);
            return registradas.size();
        }

        @Override
        public int pontuaisDesde(ChaveColeta chave, Instant desde) {
            desdeCnpj = desde;
            return usadosCnpj;
        }

        @Override
        public int pontuaisGlobaisDesde(Ambiente ambiente, Instant desde) {
            ambienteGlobal = ambiente;
            desdeGlobal = desde;
            return usadosGlobal;
        }

        @Override
        public Map<Nsu, List<Instant>> vaziosPorNsu(ChaveColeta chave) {
            return vazios;
        }
    }
}
