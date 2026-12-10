package br.com.doc.ingest.worker.ponta;

import br.com.doc.ingest.domain.catalogo.Direcao;
import br.com.doc.ingest.domain.catalogo.SituacaoDocumento;
import br.com.doc.ingest.domain.catalogo.VinculoEmpresa;
import br.com.doc.ingest.domain.model.ChaveAcesso;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.infra.blob.S3BlobStore;
import br.com.doc.ingest.infra.blob.SeaweedFsTestBase;
import br.com.doc.ingest.worker.coleta.ResultadoColeta;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.chave;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.procNFe;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.resNFe;
import static org.assertj.core.api.Assertions.assertThat;

/** O cenário do ponta a ponta local, com o bruto num S3 compatível real (SeaweedFS) em vez da memória. */
class PontaAPontaS3Test extends SeaweedFsTestBase {

    private static final Cnpj EMPRESA = new Cnpj("55555555000191");
    private static final Cnpj ESCRITORIO = new Cnpj("44444444000191");
    private static final Cnpj CLIENTE = new Cnpj("11111111000191");
    private static final Cnpj FORNECEDOR = new Cnpj("66666666000191");
    private static final Cnpj TERCEIRO = new Cnpj("77777777000191");

    @Test
    void cenarioCompletoComSeaweedFs() {
        var s3 = novoCliente();
        var blobs = new S3BlobStore(s3, novoBucket(s3));
        var m = new MontagemPontaAPonta(blobs);
        long tenant = m.tenant();
        long idEmpresa = m.empresa(tenant, EMPRESA, "EMPRESA");
        m.empresa(tenant, ESCRITORIO, "ESCRITORIO");
        m.cadastrarColeta(EMPRESA);
        m.cadastrarColeta(ESCRITORIO);

        String n1 = chave(FORNECEDOR, 1);
        String n2 = chave(EMPRESA, 2);
        String n3 = chave(CLIENTE, 3);
        m.fake.preCarregarXml(EMPRESA, new Nsu(1), "resNFe_v1.01.xsd", resNFe(n1, FORNECEDOR));
        m.fake.preCarregarXml(EMPRESA, new Nsu(2), "procNFe_v4.00.xsd", procNFe(n1, FORNECEDOR, EMPRESA, List.of()));
        m.fake.preCarregarXml(ESCRITORIO, new Nsu(1), "procNFe_v4.00.xsd",
                procNFe(n2, EMPRESA, TERCEIRO, List.of(ESCRITORIO)));
        m.fake.preCarregarXml(ESCRITORIO, new Nsu(2), "procNFe_v4.00.xsd",
                procNFe(n3, CLIENTE, TERCEIRO, List.of(ESCRITORIO)));

        assertThat(m.ciclo()).hasSize(2).allSatisfy(r -> assertThat(r).isInstanceOf(ResultadoColeta.Concluida.class));
        m.relay.publicarPendentes();

        var f1 = m.catalogo.consultar(tenant, new ChaveAcesso(n1)).orElseThrow();
        assertThat(f1.estado().situacao()).isEqualTo(SituacaoDocumento.AUTORIZADA);
        assertThat(f1.arquivos()).hasSize(2);
        assertThat(f1.vinculos()).containsExactly(new VinculoEmpresa(idEmpresa, Direcao.ENTRADA));
        assertThat(m.catalogo.consultar(tenant, new ChaveAcesso(n2)).orElseThrow().vinculos())
                .containsExactly(new VinculoEmpresa(idEmpresa, Direcao.SAIDA));
        assertThat(m.escalar("select count(*) from quarentena where motivo = 'SEM_EMPRESA'")).isEqualTo(1);
        assertThat(m.escalar("select count(*) from outbox where publicado_em is null")).isZero();

        m.clock.avancar(Duration.ofMinutes(2));
        assertThat(m.ciclo()).hasSize(2).allSatisfy(r -> assertThat(r).isInstanceOf(ResultadoColeta.Vazia.class));
        assertThat(m.contar("ledger_nsu")).isEqualTo(4);
        assertThat(m.contar("documento")).isEqualTo(3);
    }
}
