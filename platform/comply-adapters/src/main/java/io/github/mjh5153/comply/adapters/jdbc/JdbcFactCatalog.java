package io.github.mjh5153.comply.adapters.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.FactType;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The fact catalog: the highest version of each defined fact (AGT-14). PROVISIONAL until confirmed at the gate. */
@Implements({"AGT-14", "DATA-34"})
public final class JdbcFactCatalog {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<List<String>> VALUES = new TypeReference<>() {
    };
    private final JdbcClient jdbc;

    public JdbcFactCatalog(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    public Map<String, FactDefinition> facts() {
        return load(jdbc);
    }

    public static Map<String, FactDefinition> load(JdbcClient jdbc) {
        Map<String, FactDefinition> facts = new LinkedHashMap<>();
        jdbc.sql("""
                        select distinct on (fact_id) fact_id, version, fact_type, allowed_values::text as allowed, status
                        from comply.fact_definition order by fact_id, version desc""")
                .query((RowCallbackHandler) rs -> facts.put(rs.getString("fact_id"),
                        new FactDefinition(rs.getString("fact_id"), FactType.valueOf(rs.getString("fact_type")),
                                values(rs.getString("allowed")), rs.getInt("version"),
                                rs.getString("status").equals("PROVISIONAL"))));
        return Collections.unmodifiableMap(facts);
    }

    private static List<String> values(String json) {
        try {
            return JSON.readValue(json, VALUES);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("fact_definition.allowed_values is a JSON array by CHECK");
        }
    }
}
