package br.com.doc.ingest.push;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/**
 * Classifica um XML recebido por push pela raiz (CLAUDE.md §6.4 passo 4–5, §10.2 item 3).
 *
 * <p>Lê o documento <b>inteiro</b> com {@link XmlPushSeguro}, para que erro de sintaxe ou aninhamento
 * excessivo em qualquer ponto seja recusado. Nunca lança por conteúdo ruim e nunca devolve trecho do
 * conteúdo (inv. 13): só a raiz conhecida, um motivo enumerado ou o nome local da raiz desconhecida.
 * Validação de assinatura e de emitente fica para a E5-S03.
 */
public final class ClassificadorPush {

    /** Profundidade máxima padrão de elementos (DA-73). */
    public static final int LIMITE_PROFUNDIDADE_PADRAO = 64;

    static final int TAMANHO_MAXIMO_NOME_RAIZ = 64;

    private final int limiteProfundidade;

    public ClassificadorPush() {
        this(LIMITE_PROFUNDIDADE_PADRAO);
    }

    public ClassificadorPush(int limiteProfundidade) {
        if (limiteProfundidade < 1) {
            throw new IllegalArgumentException("limiteProfundidade deve ser positivo");
        }
        this.limiteProfundidade = limiteProfundidade;
    }

    public ClassificacaoPush classificar(byte[] xml) {
        if (xml == null || xml.length == 0) {
            return new ClassificacaoPush.Rejeitado(MotivoRejeicaoPush.XML_MALFORMADO);
        }
        XMLStreamReader leitor = null;
        try {
            leitor = XmlPushSeguro.novoLeitor(xml);
            return ler(leitor);
        } catch (XMLStreamException | RuntimeException e) {
            // a mensagem do parser pode ecoar trecho do conteúdo: não repassar (inv. 13)
            return new ClassificacaoPush.Rejeitado(MotivoRejeicaoPush.XML_MALFORMADO);
        } finally {
            fechar(leitor);
        }
    }

    private ClassificacaoPush ler(XMLStreamReader r) throws XMLStreamException {
        String raiz = null;
        String versao = null;
        String modelo = null;
        Deque<String> caminho = new ArrayDeque<>();
        boolean lendoModelo = false;
        StringBuilder textoModelo = new StringBuilder();
        while (r.hasNext()) {
            int evento = r.next();
            switch (evento) {
                case XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE -> {
                    return new ClassificacaoPush.Rejeitado(MotivoRejeicaoPush.XML_INSEGURO);
                }
                case XMLStreamConstants.START_ELEMENT -> {
                    if (caminho.size() >= limiteProfundidade) {
                        return new ClassificacaoPush.Rejeitado(MotivoRejeicaoPush.XML_PROFUNDO);
                    }
                    String nome = r.getLocalName();
                    if (raiz == null) {
                        raiz = nome;
                        versao = r.getAttributeValue(null, "versao");
                    } else if (modelo == null && "mod".equals(nome) && "ide".equals(caminho.peek())) {
                        lendoModelo = true;
                    }
                    caminho.push(nome);
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
                    if (lendoModelo) {
                        textoModelo.append(r.getText());
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    if (lendoModelo) {
                        modelo = textoModelo.toString().strip();
                        lendoModelo = false;
                    }
                    caminho.pop();
                }
                default -> {
                    // comentários, instruções de processamento e espaços: irrelevantes
                }
            }
        }
        if (raiz == null) {
            return new ClassificacaoPush.Rejeitado(MotivoRejeicaoPush.XML_MALFORMADO);
        }
        Optional<RaizPush> tipo = reconhecer(raiz, versao, modelo);
        if (tipo.isEmpty()) {
            return new ClassificacaoPush.Desconhecido(truncar(raiz));
        }
        return new ClassificacaoPush.Classificado(tipo.get(), schema(tipo.get(), versao));
    }

    private static Optional<RaizPush> reconhecer(String raiz, String versao, String modelo) {
        if (versao == null || !versaoValida(versao)) {
            return Optional.empty();
        }
        return switch (raiz) {
            case "nfeProc" -> switch (modelo == null ? "" : modelo) {
                case "55" -> Optional.of(RaizPush.NFE_PROC_55);
                case "65" -> Optional.of(RaizPush.NFE_PROC_65);
                default -> Optional.empty();
            };
            case "procEventoNFe" -> Optional.of(RaizPush.PROC_EVENTO_NFE);
            case "resNFe" -> Optional.of(RaizPush.RES_NFE);
            case "resEvento" -> Optional.of(RaizPush.RES_EVENTO);
            case "procInutNFe" -> Optional.of(RaizPush.PROC_INUT_NFE);
            default -> Optional.empty();
        };
    }

    /** A versão entra no schema devolvido: só aceita o formato {@code d.dd} para não carregar conteúdo livre. */
    private static boolean versaoValida(String versao) {
        return versao.matches("\\d{1,2}\\.\\d{2}");
    }

    private static String schema(RaizPush tipo, String versao) {
        return tipo.nomeBaseSchema() + "_v" + versao;
    }

    private static String truncar(String nome) {
        return nome.length() <= TAMANHO_MAXIMO_NOME_RAIZ ? nome : nome.substring(0, TAMANHO_MAXIMO_NOME_RAIZ);
    }

    private static void fechar(XMLStreamReader leitor) {
        if (leitor == null) {
            return;
        }
        try {
            leitor.close();
        } catch (XMLStreamException e) {
            // nada a fazer: o leitor lê de um array em memória
        }
    }
}
