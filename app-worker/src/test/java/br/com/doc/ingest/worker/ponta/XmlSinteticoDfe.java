package br.com.doc.ingest.worker.ponta;

import br.com.doc.ingest.domain.model.Cnpj;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** XML e chaves sintéticos (CNPJs fictícios) para os testes de ponta a ponta. */
final class XmlSinteticoDfe {

    private XmlSinteticoDfe() {
    }

    /** Chave sintética: UF 35, AAMM 2610, CNPJ do emitente, mod 55, série 001. */
    static String chave(Cnpj emitente, int numero) {
        return "352610" + emitente.valor() + "55001" + String.format("%09d", numero) + "1" + "12345678" + "0";
    }

    static byte[] resNFe(String chave, Cnpj emitente) {
        return ("<resNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"1.01\">"
                + "<chNFe>" + chave + "</chNFe><CNPJ>" + emitente.valor() + "</CNPJ><xNome>Emitente</xNome>"
                + "<dhEmi>2026-10-20T10:30:00-03:00</dhEmi><tpNF>1</tpNF><vNF>1234.56</vNF>"
                + "<cSitNFe>1</cSitNFe></resNFe>").getBytes(StandardCharsets.UTF_8);
    }

    static byte[] procNFe(String chave, Cnpj emitente, Cnpj destinatario, List<Cnpj> autorizados) {
        StringBuilder autXml = new StringBuilder();
        autorizados.forEach(c -> autXml.append("<autXML><CNPJ>").append(c.valor()).append("</CNPJ></autXML>"));
        return ("<nfeProc xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\"><NFe><infNFe Id=\"NFe" + chave
                + "\" versao=\"4.00\">"
                + "<ide><cUF>35</cUF><mod>55</mod><serie>1</serie><nNF>" + Integer.parseInt(chave.substring(25, 34))
                + "</nNF><dhEmi>2026-10-20T10:30:00-03:00</dhEmi></ide>"
                + "<emit><CNPJ>" + emitente.valor() + "</CNPJ><xNome>Emitente</xNome></emit>"
                + "<dest><CNPJ>" + destinatario.valor() + "</CNPJ><xNome>Destinatario</xNome></dest>"
                + "<total><ICMSTot><vNF>1234.56</vNF></ICMSTot></total>"
                + autXml
                + "</infNFe></NFe><protNFe versao=\"4.00\"><infProt><chNFe>" + chave + "</chNFe>"
                + "<cStat>100</cStat></infProt></protNFe></nfeProc>").getBytes(StandardCharsets.UTF_8);
    }

    /** Evento autorizado (ex.: 110110 CC-e) de uma nota; o AN devolve à emitente o evento, mas não o XML (ADR-032). */
    static byte[] procEventoNFe(String chave, Cnpj autor, String tpEvento) {
        return ("<procEventoNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"1.00\"><evento versao=\"1.00\">"
                + "<infEvento Id=\"ID" + tpEvento + chave + "01\"><cOrgao>91</cOrgao><CNPJ>" + autor.valor()
                + "</CNPJ><chNFe>" + chave + "</chNFe><dhEvento>2026-10-21T09:00:00-03:00</dhEvento>"
                + "<tpEvento>" + tpEvento + "</tpEvento><nSeqEvento>1</nSeqEvento>"
                + "<verEvento>1.00</verEvento></infEvento></evento>"
                + "<retEvento versao=\"1.00\"><infEvento><cStat>135</cStat></infEvento></retEvento></procEventoNFe>")
                .getBytes(StandardCharsets.UTF_8);
    }
}
