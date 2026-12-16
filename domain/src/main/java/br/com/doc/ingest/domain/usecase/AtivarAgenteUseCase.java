package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.push.AgenteAtivado;
import br.com.doc.ingest.domain.push.AtivacaoRegistrada;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.CodigoAtivacao;
import br.com.doc.ingest.domain.push.CredencialAgente;
import br.com.doc.ingest.domain.push.DadosAgente;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * O agente troca o código de uso único por uma credencial própria (§10.4; DA-70, DA-113). Só os hashes vão à
 * porta. Código com formato inválido não chega à porta. O {@code char[]} recebido é sempre zerado, e o token
 * gerado é zerado se a ativação não for aceita (inv. 13).
 */
public final class AtivarAgenteUseCase {

    private final AtivacoesAgente ativacoes;
    private final Supplier<CredencialAgente> geradorCredencial;
    private final Clock clock;

    public AtivarAgenteUseCase(AtivacoesAgente ativacoes, SecureRandom aleatorio, Clock clock) {
        this(ativacoes, geradorDe(aleatorio), clock);
    }

    /** Construtor com o gerador da credencial exposto, para o teste conferir que o token é zerado (DA-120). */
    AtivarAgenteUseCase(AtivacoesAgente ativacoes, Supplier<CredencialAgente> geradorCredencial, Clock clock) {
        this.ativacoes = Objects.requireNonNull(ativacoes, "ativacoes");
        this.geradorCredencial = Objects.requireNonNull(geradorCredencial, "geradorCredencial");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    private static Supplier<CredencialAgente> geradorDe(SecureRandom aleatorio) {
        Objects.requireNonNull(aleatorio, "aleatorio");
        return () -> CredencialAgente.gerar(aleatorio);
    }

    /** @return vazio se o código é inválido, desconhecido, expirado, já usado ou de agente revogado */
    public Optional<AgenteAtivado> ativar(char[] codigo, DadosAgente dados) {
        Objects.requireNonNull(dados, "dados");
        try {
            Optional<CodigoAtivacao> normalizado = CodigoAtivacao.normalizar(codigo);
            if (normalizado.isEmpty()) {
                return Optional.empty();
            }
            CredencialAgente credencial = geradorCredencial.get();
            boolean aceito = false;
            try {
                Optional<AtivacaoRegistrada> registrada = ativacoes.ativar(normalizado.get().hash(),
                        credencial.hash(), dados, clock.instant());
                aceito = registrada.isPresent();
                return registrada.map(r -> new AgenteAtivado(r.tenantId(), r.agenteId(), r.empresas(), credencial));
            } finally {
                if (!aceito) {
                    credencial.zerar();
                }
            }
        } finally {
            if (codigo != null) {
                Arrays.fill(codigo, '\0');
            }
        }
    }
}
