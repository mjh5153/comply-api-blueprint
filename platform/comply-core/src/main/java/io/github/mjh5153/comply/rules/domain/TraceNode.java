package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.Objects;

/** One evaluated node: JSON-path-like position, op name, value, facts the node itself read, children in order. */
@Implements({"INV-08", "FR-11"})
public record TraceNode(String path, String op, Kleene value, List<String> factsRead, List<TraceNode> children) {
    public TraceNode {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(op, "op");
        Objects.requireNonNull(value, "value");
        factsRead = List.copyOf(factsRead);
        children = List.copyOf(children);
    }
}
