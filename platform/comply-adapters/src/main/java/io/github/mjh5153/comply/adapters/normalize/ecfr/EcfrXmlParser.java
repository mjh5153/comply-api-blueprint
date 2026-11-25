package io.github.mjh5153.comply.adapters.normalize.ecfr;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.InputBound;
import io.github.mjh5153.comply.normalization.application.port.ArtifactParser;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlElement;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlText;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * eCFR full XML to a neutral element tree (FR-04, ARCH-10), read with {@link HardenedXmlInputFactory} (SEC-17).
 * DTDs and entity references are refused outright (NORM-07); the JDK limits stop deep, wide or oversized input.
 */
@Implements({"SEC-17", "NORM-07", "FR-04", "ARCH-10", "TEST-06"})
public final class EcfrXmlParser implements ArtifactParser {
    private static final String JDK_LIMIT_CODE = "JAXP000";

    private final long maxBytes;

    public EcfrXmlParser() {
        this(InputBound.MAX_INPUT_BYTES);
    }

    EcfrXmlParser(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    @Override
    public ParserId id() {
        return ParserId.ECFR_FULL_XML;
    }

    @Override
    public ParsedSource parse(InputStream in) throws NormalizationException {
        XMLStreamReader reader = null;
        try {
            reader = HardenedXmlInputFactory.create().createXMLStreamReader(InputBound.bounded(in, maxBytes));
            return new ParsedSource.XmlDocument(read(reader));
        } catch (XMLStreamException e) {
            throw new NormalizationException(classify(e));
        } finally {
            close(reader);
        }
    }

    private static XmlElement read(XMLStreamReader reader) throws XMLStreamException, NormalizationException {
        Deque<Frame> open = new ArrayDeque<>();
        XmlElement root = null;
        while (reader.hasNext()) {
            switch (reader.next()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    if (!open.isEmpty()) {
                        open.peek().flushText();
                    }
                    Map<String, String> attributes = new LinkedHashMap<>();
                    for (int i = 0; i < reader.getAttributeCount(); i++) {
                        attributes.put(reader.getAttributeLocalName(i), reader.getAttributeValue(i));
                    }
                    open.push(new Frame(reader.getLocalName(), attributes));
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                    if (!open.isEmpty()) {
                        open.peek().text.append(reader.getText());
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    XmlElement element = open.pop().toElement();
                    if (open.isEmpty()) {
                        root = element;
                    } else {
                        open.peek().children.add(element);
                    }
                }
                case XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE,
                        XMLStreamConstants.ENTITY_DECLARATION, XMLStreamConstants.NOTATION_DECLARATION ->
                        throw new NormalizationException(NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
                default -> {
                    // START_DOCUMENT, END_DOCUMENT, COMMENT, PROCESSING_INSTRUCTION carry no regulatory text
                }
            }
        }
        if (root == null) {
            throw new NormalizationException(NormalizationFailure.PARSE_ERROR);
        }
        return root;
    }

    private static NormalizationFailure classify(XMLStreamException e) {
        if (InputBound.exceeded(e) || InputBound.exceeded(e.getNestedException())) {
            return NormalizationFailure.INPUT_TOO_LARGE;
        }
        String message = e.getMessage();
        if (message != null && message.contains(JDK_LIMIT_CODE)) {
            return NormalizationFailure.INPUT_TOO_LARGE;
        }
        return NormalizationFailure.PARSE_ERROR;
    }

    private static void close(XMLStreamReader reader) {
        if (reader == null) {
            return;
        }
        try {
            reader.close();
        } catch (XMLStreamException ignored) {
            // the result is already decided; closing never changes it
        }
    }

    private static final class Frame {
        final String name;
        final Map<String, String> attributes;
        final List<ParsedSource.XmlNode> children = new ArrayList<>();
        final StringBuilder text = new StringBuilder();

        Frame(String name, Map<String, String> attributes) {
            this.name = name;
            this.attributes = attributes;
        }

        void flushText() {
            if (!text.isEmpty()) {
                children.add(new XmlText(text.toString()));
                text.setLength(0);
            }
        }

        XmlElement toElement() {
            flushText();
            return new XmlElement(name, attributes, children);
        }
    }
}
