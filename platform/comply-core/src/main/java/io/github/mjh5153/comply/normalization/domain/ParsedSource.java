package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A parser's output as a neutral tree, so the record builders stay pure and framework-free (ARCH-10). JSON values are
 * Map (insertion order kept), List, String, Boolean, java.math.BigDecimal or null.
 */
@Implements({"ARCH-10"})
public sealed interface ParsedSource permits ParsedSource.JsonDocument, ParsedSource.XmlDocument {
    record JsonDocument(Object root) implements ParsedSource {
        public JsonDocument {
            Objects.requireNonNull(root, "root");
        }
    }

    record XmlDocument(XmlElement root) implements ParsedSource {
        public XmlDocument {
            Objects.requireNonNull(root, "root");
        }
    }

    sealed interface XmlNode permits XmlElement, XmlText {
    }

    record XmlElement(String name, Map<String, String> attributes, List<XmlNode> children) implements XmlNode {
        public XmlElement {
            Objects.requireNonNull(name, "name");
            attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
            children = List.copyOf(children);
        }

        public String attribute(String key) {
            return attributes.get(key);
        }

        public List<XmlElement> elements() {
            List<XmlElement> result = new ArrayList<>();
            for (XmlNode child : children) {
                if (child instanceof XmlElement element) {
                    result.add(element);
                }
            }
            return result;
        }
    }

    record XmlText(String text) implements XmlNode {
        public XmlText {
            Objects.requireNonNull(text, "text");
        }
    }
}
