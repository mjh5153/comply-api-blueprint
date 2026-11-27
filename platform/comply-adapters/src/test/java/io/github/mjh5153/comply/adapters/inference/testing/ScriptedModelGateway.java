package io.github.mjh5153.comply.adapters.inference.testing;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/** A scripted ModelGateway for API ITs: answers per prompt version, 100/50 tokens per answer. No network. */
@Implements({"TEST-04"})
public final class ScriptedModelGateway implements ModelGateway {
    public static final String PASS = "{\"schemaVersion\":\"verifier-findings/1\",\"outcome\":\"PASS\",\"findings\":[]}";
    private final Map<String, Deque<Object>> answers = new HashMap<>();
    private final List<ModelRequest> requests = new ArrayList<>();

    public synchronized ScriptedModelGateway answer(AgentStage stage, Object jsonOrException) {
        answers.computeIfAbsent(stage.promptVersion(), k -> new ArrayDeque<>()).add(jsonOrException);
        return this;
    }

    public synchronized void reset() {
        answers.clear();
        requests.clear();
    }

    public synchronized List<ModelRequest> requests() {
        return List.copyOf(requests);
    }

    @Override
    public synchronized ModelResponse invoke(ModelRequest request) {
        requests.add(request);
        Deque<Object> queue = answers.get(request.promptVersion());
        if (queue == null || queue.isEmpty()) {
            throw new ModelCallException(ModelCallException.Kind.UNAVAILABLE);
        }
        Object next = queue.remove();
        if (next instanceof RuntimeException e) {
            throw e;
        }
        return new ModelResponse((String) next, 100, 50);
    }

    public static String impact(String... locatorAndImpact) {
        StringJoiner units = new StringJoiner(",");
        for (int i = 0; i < locatorAndImpact.length; i += 2) {
            units.add("{\"locator\":\"" + locatorAndImpact[i] + "\",\"impact\":\"" + locatorAndImpact[i + 1] + "\"}");
        }
        return "{\"schemaVersion\":\"change-impact/1\",\"units\":[" + units + "]}";
    }

    /** A proposal for a NIST control unit, predicated on nist.system_in_scope (a seeded fact). */
    public static String proposal(String locator) {
        return "{\"schemaVersion\":\"rule-proposal/1\",\"operation\":\"stage_rule_proposal\",\"unitLocator\":\""
                + locator + "\",\"predicate\":{\"schemaVersion\":\"predicate/1\",\"root\":{\"op\":\"fact.equals\","
                + "\"fact\":\"nist.system_in_scope\",\"value\":true}},\"requiredFacts\":[\"nist.system_in_scope\"],"
                + "\"ambiguities\":[],\"confidence\":{\"predicate\":\"HIGH\",\"citation\":\"HIGH\"},"
                + "\"supportingLocators\":[\"" + locator + "\"]}";
    }

    public static String fail(String code, String locator) {
        return "{\"schemaVersion\":\"verifier-findings/1\",\"outcome\":\"FAIL\",\"findings\":[{\"code\":\"" + code
                + "\",\"locator\":\"" + locator + "\"}]}";
    }
}
