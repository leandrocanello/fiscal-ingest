package br.com.doc.ingest.domain.push;

import java.util.Optional;

/**
 * Porta de autenticação da porta push (§6.4 passo 1; DA-70). Troca o token apresentado pela origem
 * autenticada. Implementações não guardam, não registram e não ecoam o token (inv. 13); quem chama zera o
 * {@code char[]} depois.
 */
public interface AutenticadorIngestao {

    /**
     * @return a origem, ou vazio se o token é desconhecido ou a credencial não está ativa
     * @throws FalhaAutenticacaoException se não foi possível consultar (retentável; não é "token inválido")
     */
    Optional<OrigemAutenticada> autenticar(char[] token);
}
