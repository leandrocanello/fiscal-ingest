package br.com.doc.ingest.cli;

import br.com.doc.ingest.certvault.ConfiancaIcp;
import br.com.doc.ingest.certvault.EnvelopeCifrado;
import br.com.doc.ingest.certvault.CofreLocal;
import br.com.doc.ingest.certvault.ProvedorKek;
import br.com.doc.ingest.certvault.ValidadorPfx;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.cofre.CertificadoGuardado;
import br.com.doc.ingest.domain.cofre.PedidoGuarda;
import br.com.doc.ingest.domain.cofre.ResultadoGuarda;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.usecase.RotacionarCertificadoUseCase;
import br.com.doc.ingest.infra.postgres.JdbiEstadoColeta;
import br.com.doc.ingest.infra.postgres.JdbiRepositorioCertificados;
import br.com.doc.ingest.infra.postgres.TransacaoPorTenant;
import org.jdbi.v3.core.Jdbi;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * {@code certificado}: guarda o A1 no cofre (validado e cifrado), garante o {@code estado_coleta} do CNPJ da
 * empresa e aponta-o para o certificado vigente (DA-53). A senha vem de um {@code Supplier} (variável de ambiente
 * ou console; nunca do argv, DA-99). Nada de segredo vai para a saída (inv. 13); reexecutar não mexe em cursor
 * nem em versão (inv. 1).
 */
final class ComandoCertificado implements Comando {

    static final FonteId FONTE_NFE_AN = new FonteId("NFE_AN");

    private final Jdbi jdbi;
    private final CofreLocal cofre;
    private final Clock clock;
    private final Supplier<char[]> leitorSenha;
    private final PrintStream saida;
    private final PrintStream erro;

    ComandoCertificado(DataSource dono, ConfiancaIcp confianca, ProvedorKek kek, BlobStore blobs, Clock clock,
                       Supplier<char[]> leitorSenha, PrintStream saida, PrintStream erro) {
        this.jdbi = Jdbi.create(dono);
        this.clock = clock;
        this.leitorSenha = leitorSenha;
        this.saida = saida;
        this.erro = erro;
        this.cofre = new CofreLocal(new ValidadorPfx(confianca, clock, ValidadorPfx.LIMITE_PADRAO_BYTES),
                new EnvelopeCifrado(), kek, blobs, new JdbiRepositorioCertificados(jdbi), clock);
    }

    private record DadosEmpresa(Cnpj cnpj, Ambiente ambiente) {
    }

    @Override
    public int executar(Argumentos a) {
        long tenant;
        long empresa;
        try {
            tenant = Long.parseLong(a.valor("tenant").orElseThrow());
            empresa = Long.parseLong(a.valor("empresa").orElseThrow());
        } catch (NumberFormatException e) {
            erro.println("--tenant e --empresa devem ser numéricos");
            return 2;
        }
        String operador = a.valor("operador").orElseThrow();
        if (operador.isBlank()) {
            erro.println("--operador não pode ser vazio");
            return 2;
        }
        byte[] pfx = null;
        char[] senha = null;
        PedidoGuarda pedido = null;
        try {
            Optional<DadosEmpresa> dados = new TransacaoPorTenant(jdbi).emTransacao(tenant, h ->
                    h.createQuery("select cnpj, ambiente from empresa where id = :e and tenant_id = :t")
                            .bind("e", empresa).bind("t", tenant)
                            .map((rs, c) -> new DadosEmpresa(new Cnpj(rs.getString("cnpj")),
                                    Ambiente.valueOf(rs.getString("ambiente")))).findOne());
            if (dados.isEmpty()) {
                erro.println("Empresa inexistente para o tenant informado");
                return 1;
            }
            try {
                pfx = Files.readAllBytes(Path.of(a.valor("pfx").orElseThrow()));
            } catch (IOException | RuntimeException e) {
                erro.println("Não foi possível ler o arquivo --pfx");
                return 1;
            }
            senha = leitorSenha.get();
            if (senha == null) {
                erro.println("Senha do .pfx não informada (FISCAL_CLI_PFX_SENHA ou console)");
                return 2;
            }
            pedido = new PedidoGuarda(tenant, empresa, dados.get().cnpj(), pfx, senha, operador);
            ResultadoGuarda resultado = cofre.guardar(pedido);
            if (resultado instanceof ResultadoGuarda.Recusado r) {
                erro.println("Certificado recusado: " + r.motivo());
                return 1;
            }
            CertificadoGuardado c = ((ResultadoGuarda.Guardado) resultado).certificado();
            var estados = new JdbiEstadoColeta(jdbi, clock);
            estados.criarSeAusente(new ChaveColeta(FONTE_NFE_AN, dados.get().cnpj(), dados.get().ambiente()));
            var rotacao = new RotacionarCertificadoUseCase(new JdbiRepositorioCertificados(jdbi), estados, clock)
                    .executar(tenant, empresa);
            saida.println("Certificado id=" + c.id());
            saida.println("Fingerprint: " + c.fingerprint());
            saida.println("Validade: " + c.validoDe() + " até " + c.validoAte());
            saida.println("Rotação: " + rotacao.porChave().values());
            return 0;
        } catch (RuntimeException e) {
            erro.println("Falha ao cadastrar o certificado (" + e.getClass().getSimpleName() + ")");
            return 1;
        } finally {
            if (pedido != null) {
                pedido.limpar();
            }
            if (pfx != null) {
                Arrays.fill(pfx, (byte) 0);
            }
            if (senha != null) {
                Arrays.fill(senha, '\0');
            }
        }
    }
}
