package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.SourceFreshness;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Catalog freshness from comply.source_check, through the api_rw column grant of V11 (DATA-42). */
@Implements({"DATA-42"})
public final class JdbcSourceFreshness implements SourceFreshness {
    private final JdbcClient jdbc;

    public JdbcSourceFreshness(DataSource dataSource) {
        this.jdbc = JdbcClient.create(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public Map<String, Optional<Instant>> lastSuccessBySource() {
        Map<String, Optional<Instant>> result = new TreeMap<>();
        jdbc.sql("""
                select source_id, max(finished_at) filter (where outcome <> 'FAILED') as last_success
                  from comply.source_check
                 group by source_id
                 order by source_id""")
                .query((rs, n) -> {
                    OffsetDateTime last = rs.getObject("last_success", OffsetDateTime.class);
                    result.put(rs.getString("source_id"), Optional.ofNullable(last).map(OffsetDateTime::toInstant));
                    return null;
                })
                .list();
        return Collections.unmodifiableMap(result);
    }
}
