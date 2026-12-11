package br.com.doc.ingest.push;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class ClassificadorPushTest {

    private final ClassificadorPush classificador = new ClassificadorPush();

    @ParameterizedTest(name = "{0} → {1} / {2}")
    @CsvSource({
            "nfeProc-55.xml,     NFE_PROC_55,      procNFe_v4.00",
            "nfeProc-65.xml,     NFE_PROC_65,      procNFe_v4.00",
            "procEventoNFe.xml,  PROC_EVENTO_NFE,  procEventoNFe_v1.00",
            "resNFe.xml,         RES_NFE,          resNFe_v1.01",
            "resEvento.xml,      RES_EVENTO,       resEvento_v1.01",
            "procInutNFe.xml,    PROC_INUT_NFE,    procInutNFe_v4.00",
    })
    void classificaPelaRaizEDevolveOSchemaDoDocZip(String fixture, RaizPush raiz, String schema) {
        assertThat(classificador.classificar(fixture(fixture)))
                .isEqualTo(new ClassificacaoPush.Classificado(raiz, schema));
    }

    @Test
    void aceitaUtf8ComBom() {
        assertThat(classificador.classificar(fixture("nfeProc-55-bom.xml")))
                .isEqualTo(new ClassificacaoPush.Classificado(RaizPush.NFE_PROC_55, "procNFe_v4.00"));
    }

    @Test
    void aceitaIso88591Declarado() {
        assertThat(classificador.classificar(fixture("nfeProc-55-iso.xml")))
                .isEqualTo(new ClassificacaoPush.Classificado(RaizPush.NFE_PROC_55, "procNFe_v4.00"));
    }

    @Test
    void doctypeERejeitadoComoInseguro() {
        String xml = """
                <?xml version="1.0"?>
                <!DOCTYPE nfeProc>
                <nfeProc versao="4.00"><NFe><infNFe><ide><mod>55</mod></ide></infNFe></NFe></nfeProc>
                """;
        assertThat(classificar(xml)).isEqualTo(rejeitado(MotivoRejeicaoPush.XML_INSEGURO));
    }

    @Test
    void entidadeExternaXxeERejeitadaSemLerOArquivo() {
        String xml = """
                <?xml version="1.0"?>
                <!DOCTYPE resNFe [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <resNFe versao="1.01"><xNome>&xxe;</xNome></resNFe>
                """;
        ClassificacaoPush r = classificar(xml);
        assertThat(r).isEqualTo(rejeitado(MotivoRejeicaoPush.XML_INSEGURO));
        assertThat(r.toString()).doesNotContain("root:");
    }

    @Test
    void billionLaughsERejeitado() {
        StringBuilder dtd = new StringBuilder("<!DOCTYPE resNFe [<!ENTITY lol0 \"lol\">");
        for (int i = 1; i <= 10; i++) {
            dtd.append("<!ENTITY lol").append(i).append(" \"");
            dtd.append(("&lol" + (i - 1) + ";").repeat(10)).append("\">");
        }
        dtd.append("]>");
        String xml = "<?xml version=\"1.0\"?>" + dtd + "<resNFe versao=\"1.01\"><xNome>&lol10;</xNome></resNFe>";
        assertThat(classificar(xml)).isEqualTo(rejeitado(MotivoRejeicaoPush.XML_INSEGURO));
    }

    @Test
    void entidadeNaoDeclaradaSemDoctypeERejeitada() {
        String xml = "<resNFe versao=\"1.01\"><xNome>&xxe;</xNome></resNFe>";
        assertThat(classificar(xml)).isInstanceOf(ClassificacaoPush.Rejeitado.class);
    }

    @Test
    void profundidadeAcimaDoLimiteERejeitada() {
        String xml = "<resNFe versao=\"1.01\">" + "<a>".repeat(64) + "</a>".repeat(64) + "</resNFe>";
        assertThat(classificar(xml)).isEqualTo(rejeitado(MotivoRejeicaoPush.XML_PROFUNDO));
    }

    @Test
    void profundidadeNoLimiteEAceita() {
        String xml = "<resNFe versao=\"1.01\">" + "<a>".repeat(63) + "</a>".repeat(63) + "</resNFe>";
        assertThat(classificar(xml)).isInstanceOf(ClassificacaoPush.Classificado.class);
    }

    @Test
    void limiteDeProfundidadeEConfiguravel() {
        var raso = new ClassificadorPush(3);
        String xml = "<resNFe versao=\"1.01\"><a><b><c/></b></a></resNFe>";
        assertThat(raso.classificar(xml.getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(rejeitado(MotivoRejeicaoPush.XML_PROFUNDO));
    }

    @Test
    void xmlMalformadoERejeitadoSemLancar() {
        assertThat(classificar("<resNFe versao=\"1.01\"><xNome>SEGREDO-123</resNFe>"))
                .isEqualTo(rejeitado(MotivoRejeicaoPush.XML_MALFORMADO));
        assertThat(classificar("")).isEqualTo(rejeitado(MotivoRejeicaoPush.XML_MALFORMADO));
        assertThat(classificador.classificar(new byte[]{(byte) 0xFF, 0x00, 0x13, 0x37}))
                .isEqualTo(rejeitado(MotivoRejeicaoPush.XML_MALFORMADO));
    }

    @Test
    void erroNoMeioDoDocumentoTambemERejeitado() {
        String xml = fixtureTexto("resNFe.xml").replace("</resNFe>", "<x></resNFe>");
        assertThat(classificar(xml)).isEqualTo(rejeitado(MotivoRejeicaoPush.XML_MALFORMADO));
    }

    @Test
    void motivoNaoEcoaConteudo() {
        ClassificacaoPush r = classificar("<resNFe><xNome>SEGREDO-123</resNFe>");
        assertThat(r).isInstanceOf(ClassificacaoPush.Rejeitado.class);
        assertThat(r.toString()).doesNotContain("SEGREDO").doesNotContain("xNome");
    }

    @Test
    void raizDesconhecidaDevolveSoONomeLocal() {
        String xml = "<?xml version=\"1.0\"?><x:cteProc xmlns:x=\"http://www.portalfiscal.inf.br/cte\""
                + " versao=\"4.00\"><dado>SEGREDO-123</dado></x:cteProc>";
        ClassificacaoPush r = classificar(xml);
        assertThat(r).isEqualTo(new ClassificacaoPush.Desconhecido("cteProc"));
        assertThat(r.toString()).doesNotContain("SEGREDO");
    }

    @Test
    void nomeDaRaizDesconhecidaETruncadoEm64() {
        String nome = "r" + "a".repeat(100);
        ClassificacaoPush r = classificar("<" + nome + "/>");
        assertThat(r).isEqualTo(new ClassificacaoPush.Desconhecido(nome.substring(0, 64)));
    }

    @Test
    void nfeProcSemModeloOuComModeloDesconhecidoEDesconhecido() {
        String semMod = "<nfeProc versao=\"4.00\"><NFe><infNFe><ide/></infNFe></NFe></nfeProc>";
        String mod59 = "<nfeProc versao=\"4.00\"><NFe><infNFe><ide><mod>59</mod></ide></infNFe></NFe></nfeProc>";
        assertThat(classificar(semMod)).isEqualTo(new ClassificacaoPush.Desconhecido("nfeProc"));
        assertThat(classificar(mod59)).isEqualTo(new ClassificacaoPush.Desconhecido("nfeProc"));
    }

    @Test
    void entradaNulaERejeitada() {
        assertThat(classificador.classificar(null)).isEqualTo(rejeitado(MotivoRejeicaoPush.XML_MALFORMADO));
    }

    private ClassificacaoPush classificar(String xml) {
        return classificador.classificar(xml.getBytes(StandardCharsets.UTF_8));
    }

    private static ClassificacaoPush.Rejeitado rejeitado(MotivoRejeicaoPush motivo) {
        return new ClassificacaoPush.Rejeitado(motivo);
    }

    private static String fixtureTexto(String nome) {
        return new String(fixture(nome), StandardCharsets.UTF_8);
    }

    private static byte[] fixture(String nome) {
        try (InputStream in = ClassificadorPushTest.class.getResourceAsStream("/push/" + nome)) {
            if (in == null) {
                throw new IllegalStateException("fixture ausente: " + nome);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
