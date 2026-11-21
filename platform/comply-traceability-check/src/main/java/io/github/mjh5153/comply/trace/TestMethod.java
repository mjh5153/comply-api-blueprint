package io.github.mjh5153.comply.trace;

import java.util.Set;

public record TestMethod(String file, String className, String name, Set<String> tags) {
    public String key() {
        return className + "#" + name;
    }
}
