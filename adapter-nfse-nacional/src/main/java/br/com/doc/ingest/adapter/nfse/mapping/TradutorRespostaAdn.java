package br.com.doc.ingest.adapter.nfse.mapping;

import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn;
import br.com.doc.ingest.adapter.nfse.transporte.ResultadoHttp;
import br.com.doc.ingest.domain.adapter.Desfecho;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Único ponto em que transporte, status HTTP e códigos {@code E*} do ADN viram {@link Desfecho} (DA-125; FONTES §16.1).
 *
 * <ul>
 *   <li>falha de transporte, 408, 429, 5xx, 3xx, 1xx → {@code IndisponivelTemporario(5 min)}</li>
 *   <li>401/403 → {@code ErroAutenticacao}</li>
 *   <li>2xx e demais 4xx → o corpo decide: no ADN, 404/400 é resultado de negócio</li>
 *   <li>corpo {@code Invalida} → {@code IndisponivelTemporario(5 min)}</li>
 *   <li>corpo com erros → tabela abaixo; havendo vários, vence o mais grave
 *       (Autenticação &gt; Definitivo &gt; Temporário &gt; Vazio)</li>
 *   <li>corpo sem erros: 2xx com itens → {@code Ok}; 2xx sem itens → {@code Vazio};
 *       4xx sem código (ex.: 404 de rota) → {@code IndisponivelTemporario}</li>
 * </ul>
 *
 * <p>Nenhum código leva a {@code LimiteAtingido}: o ADN não documenta análogo ao {@code 656}. Os motivos são textos
 * fixos com o código da tabela; nunca a {@code Descricao} do servidor nem um código desconhecido (inv. 4 e 13).
 */
public final class TradutorRespostaAdn {

    private static final Logger LOG = LoggerFactory.getLogger(TradutorRespostaAdn.class);
    private static final Duration RETRY_TEMP = Duration.ofMinutes(5);
    private static final Pattern CODIGO_LOGAVEL = Pattern.compile("[A-Za-z0-9]{1,10}");

    /** Gravidade crescente: o maior vence. */
    private enum Classe { VAZIO, TEMPORARIO, DEFINITIVO, AUTENTICACAO }

    private record Regra(Classe classe, String motivo) {}

    private static final Map<String, Regra> TABELA = Map.ofEntries(
            Map.entry("E2220", new Regra(Classe.VAZIO, "ADN sem documentos a partir do NSU (E2220)")),
            Map.entry("E2210", new Regra(Classe.AUTENTICACAO, "ADN recusou o certificado (E2210)")),
            Map.entry("E2211", new Regra(Classe.AUTENTICACAO, "ADN recusou o certificado (E2211)")),
            Map.entry("E2212", new Regra(Classe.AUTENTICACAO, "ADN recusou o certificado (E2212)")),
            Map.entry("E2213", new Regra(Classe.AUTENTICACAO, "ADN recusou o certificado (E2213)")),
            Map.entry("E2214", new Regra(Classe.TEMPORARIO, "ADN com erro de LCR (E2214)")),
            Map.entry("E999", new Regra(Classe.TEMPORARIO, "ADN com falha não tratada (E999)")),
            Map.entry("E2243", new Regra(Classe.DEFINITIVO, "ADN: CNPJ consultado com base diferente (E2243)")),
            Map.entry("E2244", new Regra(Classe.DEFINITIVO, "ADN: cnpjConsulta e cpfConsulta juntos (E2244)")),
            Map.entry("E2245", new Regra(Classe.DEFINITIVO, "ADN: consulta sem procuração (E2245)")),
            Map.entry("E2246", new Regra(Classe.DEFINITIVO, "ADN: CNPJ com DV inválido (E2246)")),
            Map.entry("E2247", new Regra(Classe.DEFINITIVO, "ADN: CPF com DV inválido (E2247)")),
            Map.entry("E2230", new Regra(Classe.DEFINITIVO, "ADN: código inesperado na consulta em lote (E2230)")),
            Map.entry("E2240", new Regra(Classe.DEFINITIVO, "ADN: código inesperado na consulta em lote (E2240)")),
            Map.entry("E2241", new Regra(Classe.DEFINITIVO, "ADN: código inesperado na consulta em lote (E2241)")));

    private static final Regra DESCONHECIDO = new Regra(Classe.TEMPORARIO, "ADN com código desconhecido");

    /** Desfecho decidido só pelo transporte/HTTP, ou vazio quando o corpo deve ser lido (2xx e 4xx exceto 401/403/408/429). */
    public Optional<Desfecho> deTransporte(ResultadoHttp resultado) {
        Objects.requireNonNull(resultado, "resultado");
        return switch (resultado) {
            case ResultadoHttp.FalhaTransporte f -> Optional.of(temporario());
            case ResultadoHttp.RespostaHttp r -> deStatus(r.status());
        };
    }

    /** Desfecho a partir do corpo lido; {@code status} é o HTTP da mesma resposta (já passou por {@link #deTransporte}). */
    public Desfecho deLeitura(int status, LeitorRespostaAdn.Resultado leitura) {
        Objects.requireNonNull(leitura, "leitura");
        return switch (leitura) {
            case LeitorRespostaAdn.Invalida i -> temporario();
            case LeitorRespostaAdn.Valida v -> deValida(status, v);
        };
    }

    private static Desfecho deValida(int status, LeitorRespostaAdn.Valida v) {
        if (!v.erros().isEmpty()) {
            return deErros(v.erros());
        }
        if (status >= 200 && status < 300) {
            return v.itens().isEmpty() ? new Desfecho.Vazio() : new Desfecho.Ok();
        }
        // 4xx legível mas sem código E*: não é o "nenhum documento" do ADN (ex.: 404 de rota)
        return temporario();
    }

    private static Desfecho deErros(List<String> codigos) {
        Regra pior = null;
        for (String codigo : codigos) {
            Regra regra = TABELA.get(codigo);
            if (regra == null) {
                regra = DESCONHECIDO;
                // ALERTA: só o código (e só se tiver formato de código), nunca a Descricao (inv. 13)
                LOG.warn("código de retorno do ADN desconhecido: {}",
                        CODIGO_LOGAVEL.matcher(codigo).matches() ? codigo : "<fora do formato>");
            }
            if (pior == null || regra.classe().compareTo(pior.classe()) > 0) {
                pior = regra;
            }
        }
        return switch (pior.classe()) {
            case VAZIO -> new Desfecho.Vazio();
            case TEMPORARIO -> temporario();
            case DEFINITIVO -> new Desfecho.IndisponivelDefinitivo(pior.motivo());
            case AUTENTICACAO -> new Desfecho.ErroAutenticacao(pior.motivo());
        };
    }

    private static Optional<Desfecho> deStatus(int status) {
        if (status == 401 || status == 403) {
            return Optional.of(new Desfecho.ErroAutenticacao("HTTP " + status + " na distribuição do ADN"));
        }
        if (status == 408 || status == 429) {
            return Optional.of(temporario());
        }
        if (status >= 200 && status < 300 || status >= 400 && status < 500) {
            return Optional.empty();
        }
        return Optional.of(temporario());
    }

    private static Desfecho temporario() {
        return new Desfecho.IndisponivelTemporario(RETRY_TEMP);
    }
}
