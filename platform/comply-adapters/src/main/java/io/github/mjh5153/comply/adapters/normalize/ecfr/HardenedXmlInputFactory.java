package io.github.mjh5153.comply.adapters.normalize.ecfr;

import io.github.mjh5153.comply.Implements;
import javax.xml.stream.XMLInputFactory;

/**
 * The only way the platform builds an XML reader (SEC-17). No DTD, no external or replaced entities, and fixed JDK
 * limits. The JDK reader still reports a DOCTYPE as an event instead of failing, so {@link EcfrXmlParser} rejects
 * those events itself.
 */
@Implements({"SEC-17", "NORM-07"})
public final class HardenedXmlInputFactory {
    private HardenedXmlInputFactory() {
    }

    public static XMLInputFactory create() {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty("jdk.xml.entityExpansionLimit", "1");
        factory.setProperty("jdk.xml.maxGeneralEntitySizeLimit", "1000000");
        factory.setProperty("jdk.xml.totalEntitySizeLimit", "209715200");
        factory.setProperty("jdk.xml.elementAttributeLimit", "50");
        factory.setProperty("jdk.xml.maxElementDepth", "64");
        return factory;
    }
}
