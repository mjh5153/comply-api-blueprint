package io.github.mjh5153.comply.adapters.normalize.ecfr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.Fixtures;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlElement;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlText;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SEC-17", "NORM-07", "TEST-06"})
class EcfrXmlParserTest {
    private static NormalizationFailure failureOf(EcfrXmlParser parser, byte[] input) {
        NormalizationException e = catchThrowableOfType(NormalizationException.class,
                () -> parser.parse(new ByteArrayInputStream(input)));
        assertThat(e).as("the parser must fail").isNotNull();
        assertThat(e.getCause()).isNull();
        return e.failure();
    }

    private static NormalizationFailure failureOf(String xml) {
        return failureOf(new EcfrXmlParser(), xml.getBytes(StandardCharsets.UTF_8));
    }

    private static XmlElement root(String xml) throws NormalizationException {
        ParsedSource source = new EcfrXmlParser().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        return ((ParsedSource.XmlDocument) source).root();
    }

    @Test
    @Tag("TEST-06")
    @Tag("SEC-17")
    @Tag("NORM-07")
    void TEST06_SEC17_NORM07_anExternalFileEntityIsRejectedAndNeverRead() {
        assertThat(failureOf("<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><r>&x;</r>"))
                .isEqualTo(NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
    }

    @Test
    @Tag("TEST-06")
    @Tag("SEC-17")
    @Tag("NORM-07")
    void TEST06_SEC17_NORM07_anExternalNetworkEntityIsRejectedWithoutAConnection() throws Exception {
        try (ServerSocket listener = new ServerSocket(0)) {
            listener.setSoTimeout(200);
            AtomicBoolean connected = new AtomicBoolean();
            Thread watcher = new Thread(() -> {
                try (var ignored = listener.accept()) {
                    connected.set(true);
                } catch (IOException expected) {
                    // no connection within the timeout
                }
            });
            watcher.start();
            String xml = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"http://127.0.0.1:"
                    + listener.getLocalPort() + "/x\">]><r>&x;</r>";

            assertThat(failureOf(xml)).isEqualTo(NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
            watcher.join();
            assertThat(connected).as("the parser must not open the entity URL").isFalse();
        }
    }

    @Test
    @Tag("TEST-06")
    @Tag("SEC-17")
    @Tag("NORM-07")
    void TEST06_SEC17_NORM07_nestedEntityExpansionIsRejected() {
        String laughs = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY a \"aaaaaaaaaa\">"
                + "<!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;\"><!ENTITY c \"&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;\">]><r>&c;</r>";
        assertThat(failureOf(laughs)).isEqualTo(NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
    }

    @Test
    @Tag("TEST-06")
    @Tag("SEC-17")
    @Tag("NORM-07")
    void TEST06_SEC17_NORM07_anExternalDtdIsRejected() {
        assertThat(failureOf("<?xml version=\"1.0\"?><!DOCTYPE r SYSTEM \"http://127.0.0.1:1/r.dtd\"><r/>"))
                .isEqualTo(NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
    }

    @Test
    @Tag("TEST-06")
    @Tag("SEC-17")
    void TEST06_SEC17_oversizedDeepWideOrMalformedXmlFailsWithAFixedReason() throws Exception {
        assertThat(failureOf(new EcfrXmlParser(1024), Fixtures.bytes("ecfr/part-164.xml")))
                .isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf("<a>".repeat(65) + "</a>".repeat(65))).isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(root("<a>".repeat(64) + "</a>".repeat(64)).name()).isEqualTo("a");
        StringBuilder wide = new StringBuilder("<r");
        for (int i = 0; i < 51; i++) {
            wide.append(" a").append(i).append("=\"x\"");
        }
        assertThat(failureOf(wide.append("/>").toString())).isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf("<r><x></r>")).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf("<r/><s/>")).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf("")).isEqualTo(NormalizationFailure.PARSE_ERROR);

        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("disk gone");
            }
        };
        NormalizationException unreadable = catchThrowableOfType(NormalizationException.class,
                () -> new EcfrXmlParser().parse(broken));
        assertThat(unreadable.failure()).isEqualTo(NormalizationFailure.PARSE_ERROR);
    }

    @Test
    @Tag("NORM-07")
    void NORM07_theTreeKeepsNamesAttributesAndMergedTextInDocumentOrder() throws Exception {
        assertThat(new EcfrXmlParser().id()).isEqualTo(ParserId.ECFR_FULL_XML);

        XmlElement root = root("<?xml version=\"1.0\"?><!-- c --><DIV5 N=\"164\" TYPE=\"PART\">"
                + "<P>(a) <I>Standard</I>&#x2014;x &amp; <![CDATA[y]]><?pi z?> end</P></DIV5>");

        assertThat(root.name()).isEqualTo("DIV5");
        assertThat(root.attributes()).containsExactly(Map.entry("N", "164"), Map.entry("TYPE", "PART"));
        XmlElement p = root.elements().get(0);
        assertThat(p.children()).hasSize(3);
        assertThat(p.children().get(0)).isEqualTo(new XmlText("(a) "));
        assertThat(((XmlElement) p.children().get(1)).children()).isEqualTo(List.of(new XmlText("Standard")));
        assertThat(p.children().get(2)).isEqualTo(new XmlText("—x & y end"));

        XmlElement part164 = ((ParsedSource.XmlDocument) new EcfrXmlParser().parse(
                new ByteArrayInputStream(Fixtures.bytes("ecfr/part-164.xml")))).root();
        assertThat(part164.name()).isEqualTo("DIV5");
        assertThat(part164.attribute("N")).isEqualTo("164");
        assertThat(part164.attribute("TYPE")).isEqualTo("PART");
    }
}
