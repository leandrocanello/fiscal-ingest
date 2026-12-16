package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.domain.model.Ambiente;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Endpoints do Ambiente Nacional por ambiente, em {@code fiscal.nfe.ambientes.<ambiente>.*}. Nenhuma URL
 * no código nem no {@code application.yml}: só por variável de ambiente (inv. 14, DA-7). Ambiente ligado
 * sem URL absoluta impede a subida.
 */
@ConfigurationProperties(prefix = "fiscal.nfe")
public record PropriedadesNfe(@DefaultValue Ambientes ambientes) {

    /** Um bloco por {@link Ambiente}. */
    public record Ambientes(@DefaultValue AmbienteAn homologacao, @DefaultValue AmbienteAn producao) {
    }

    /**
     * @param ligado          se o worker coleta neste ambiente
     * @param distribuicaoUrl endpoint do {@code NFeDistribuicaoDFe}; obrigatório quando ligado
     */
    public record AmbienteAn(boolean ligado, URI distribuicaoUrl) {
    }

    public PropriedadesNfe {
        for (Ambiente a : Ambiente.values()) {
            validar(a, bloco(ambientes, a));
        }
    }

    /** URL de distribuição do ambiente, se ele estiver ligado. */
    public Optional<URI> distribuicaoUrl(Ambiente ambiente) {
        AmbienteAn b = bloco(ambientes, ambiente);
        return b.ligado() ? Optional.of(b.distribuicaoUrl()) : Optional.empty();
    }

    public Set<Ambiente> ambientesLigados() {
        Set<Ambiente> ligados = EnumSet.noneOf(Ambiente.class);
        for (Ambiente a : Ambiente.values()) {
            if (bloco(ambientes, a).ligado()) {
                ligados.add(a);
            }
        }
        return ligados;
    }

    private static AmbienteAn bloco(Ambientes ambientes, Ambiente a) {
        return switch (a) {
            case HOMOLOGACAO -> ambientes.homologacao();
            case PRODUCAO -> ambientes.producao();
        };
    }

    private static void validar(Ambiente a, AmbienteAn b) {
        if (!b.ligado()) {
            return;
        }
        String nome = a.name().toLowerCase(Locale.ROOT);
        URI url = b.distribuicaoUrl();
        if (url == null || !url.isAbsolute() || url.getHost() == null) {
            throw new IllegalArgumentException("fiscal.nfe.ambientes." + nome + ".distribuicao-url ausente ou "
                    + "sem esquema/host com o ambiente ligado; defina FISCAL_NFE_" + a.name()
                    + "_DISTRIBUICAO_URL ou desligue o ambiente");
        }
    }
}
