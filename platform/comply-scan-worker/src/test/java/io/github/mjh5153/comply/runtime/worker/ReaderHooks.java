package io.github.mjh5153.comply.runtime.worker;

import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Test only: decorates the worker's PublishedRulesetReader so a test can pause the scan inside {@code rules()} or make
 * {@code catalogExists} report false. Both hooks are static and reset by {@link #reset()}; the decorator forwards
 * every other call unchanged.
 */
@TestConfiguration(proxyBeanMethods = false)
class ReaderHooks {
    /** Run at the start of every rules() call. */
    static volatile Runnable beforeRules;
    /** When true, catalogExists answers false instead of asking the database. */
    static volatile boolean catalogMissing;

    static void reset() {
        beforeRules = null;
        catalogMissing = false;
    }

    @Bean
    @Primary
    PublishedRulesetReader hookedPublishedRulesetReader(
            @Qualifier("publishedRulesetReader") PublishedRulesetReader real) {
        return (PublishedRulesetReader) Proxy.newProxyInstance(PublishedRulesetReader.class.getClassLoader(),
                new Class<?>[] {PublishedRulesetReader.class}, (proxy, method, args) -> {
                    if (method.getName().equals("rules") && beforeRules != null) {
                        beforeRules.run();
                    }
                    if (method.getName().equals("catalogExists") && catalogMissing) {
                        return false;
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }
}
