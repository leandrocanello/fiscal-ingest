package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.model.Nsu;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Auditoria de NSU de um CNPJ consultado (E3-S11, §20 "Coleta"). Só números, NSUs, instantes e nomes de
 * desfecho: nada de {@code BlobRef}, chave de acesso ou XML (inv. 3 e 13).
 *
 * @param chave              o {@code (fonte, cnpj_consultado, ambiente)} do relatório
 * @param desde              início da janela das tentativas com erro
 * @param menorNsu           menor NSU no ledger (vazio se o ledger estiver vazio)
 * @param maiorNsu           maior NSU no ledger
 * @param ultNsuCursor       {@code ult_nsu} do {@code estado_coleta}
 * @param bloqueadoAte       {@code bloqueado_ate} do {@code estado_coleta}
 * @param porStatus          quantidade de NSUs no ledger por {@link StatusNsu}
 * @param buracosAbertos     faixas sem linha no ledger entre NSUs conhecidos, em ordem, limitadas a N
 * @param esgotados          NSUs de buraco com o máximo de Vazios no consNSU: esperam decisão humana (D4)
 * @param recuperados        NSUs cuja linha no ledger veio de uma tentativa consNSU
 * @param tentativasComErro  tentativas na janela por nome de desfecho (tudo que não é {@code Ok}/{@code Vazio})
 * @param ultimoSucesso      instante da última tentativa {@code Ok}
 * @param idadeUltimoSucesso tempo desde o último {@code Ok} até a geração do relatório
 */
public record RelatorioNsu(ChaveColeta chave,
                           Instant desde,
                           Optional<Nsu> menorNsu,
                           Optional<Nsu> maiorNsu,
                           Optional<Nsu> ultNsuCursor,
                           Optional<Instant> bloqueadoAte,
                           Map<StatusNsu, Long> porStatus,
                           List<BuracoAberto> buracosAbertos,
                           List<Nsu> esgotados,
                           List<Nsu> recuperados,
                           Map<String, Long> tentativasComErro,
                           Optional<Instant> ultimoSucesso,
                           Optional<Duration> idadeUltimoSucesso) {

    /**
     * Faixa de buraco ainda aberta, com as consultas consNSU que responderam Vazio dentro dela.
     *
     * @param faixa        os NSUs sem linha no ledger
     * @param vazios       quantidade de tentativas consNSU com Vazio para NSUs da faixa
     * @param ultimoVazio  instante do Vazio mais recente
     */
    public record BuracoAberto(FaixaNsu faixa, int vazios, Optional<Instant> ultimoVazio) {
        public BuracoAberto {
            Objects.requireNonNull(faixa, "faixa");
            Objects.requireNonNull(ultimoVazio, "ultimoVazio");
            if (vazios < 0) {
                throw new IllegalArgumentException("vazios negativo: " + vazios);
            }
        }
    }

    public RelatorioNsu {
        Objects.requireNonNull(chave, "chave");
        Objects.requireNonNull(desde, "desde");
        Objects.requireNonNull(menorNsu, "menorNsu");
        Objects.requireNonNull(maiorNsu, "maiorNsu");
        Objects.requireNonNull(ultNsuCursor, "ultNsuCursor");
        Objects.requireNonNull(bloqueadoAte, "bloqueadoAte");
        Objects.requireNonNull(ultimoSucesso, "ultimoSucesso");
        Objects.requireNonNull(idadeUltimoSucesso, "idadeUltimoSucesso");
        EnumMap<StatusNsu, Long> status = new EnumMap<>(StatusNsu.class);
        status.putAll(porStatus);
        porStatus = Collections.unmodifiableMap(status);
        buracosAbertos = List.copyOf(buracosAbertos);
        esgotados = List.copyOf(esgotados);
        recuperados = List.copyOf(recuperados);
        tentativasComErro = Collections.unmodifiableMap(new TreeMap<>(tentativasComErro));
    }
}
