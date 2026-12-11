package br.com.doc.ingest.push;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;

/**
 * Fábrica de leitores StAX para XML não confiável recebido por push (CLAUDE.md §13, inv. 9):
 * sem DTD, sem entidades externas, sem substituição de entidades, e com os limites {@code jdk.xml.*}
 * como segunda linha de defesa. Modelada no {@code XmlSeguro} do adapter da NF-e, sem depender dele.
 * Quem lê deve recusar os eventos {@code DTD} e {@code ENTITY_REFERENCE}.
 */
final class XmlPushSeguro {

    private static final XMLInputFactory FABRICA = criarFabrica();

    private XmlPushSeguro() {
    }

    private static XMLInputFactory criarFabrica() {
        // Implementação do JDK, fixa: com outra no classpath (ex.: Woodstox), newFactory() a escolheria
        // e as propriedades jdk.xml.* abaixo seriam recusadas ou ignoradas.
        XMLInputFactory f = XMLInputFactory.newDefaultFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        f.setProperty(XMLInputFactory.IS_COALESCING, true);
        f.setProperty("jdk.xml.entityExpansionLimit", "1");
        f.setProperty("jdk.xml.totalEntitySizeLimit", "1");
        f.setProperty("jdk.xml.maxGeneralEntitySizeLimit", "1");
        f.setProperty("jdk.xml.maxParameterEntitySizeLimit", "1");
        f.setProperty("jdk.xml.maxElementDepth", "1000");
        return f;
    }

    static XMLStreamReader novoLeitor(byte[] xml) throws XMLStreamException {
        return FABRICA.createXMLStreamReader(new ByteArrayInputStream(xml));
    }
}
