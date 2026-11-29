package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.TransientFailure;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Objects;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * Turns a database that is slow, restarting or unreachable into the {@link TransientFailure} the scan path retries,
 * and leaves every other failure alone. The code is fixed and the cause is dropped, so no driver message (which can
 * carry a host name or a value) travels upward (OBS-03).
 */
@Implements({"TEST-08", "OBS-03"})
public final class JdbcFailures {
    public static final String DB_UNAVAILABLE = "DB_UNAVAILABLE";

    private JdbcFailures() {
    }

    /**
     * A TransientFailure for the exceptions Spring raises when the connection or the statement may succeed on a
     * retry; the input unchanged otherwise. CannotCreateTransactionException is the one a failed getConnection raises
     * when the transaction begins, before any statement runs.
     */
    public static RuntimeException translate(RuntimeException failure) {
        Objects.requireNonNull(failure, "failure");
        if (failure instanceof TransientDataAccessException
                || failure instanceof RecoverableDataAccessException
                || failure instanceof DataAccessResourceFailureException
                || failure instanceof CannotGetJdbcConnectionException
                || failure instanceof CannotCreateTransactionException) {
            return new TransientFailure(DB_UNAVAILABLE);
        }
        return failure;
    }

    /** The target behind its interface, with every call's RuntimeException passed through {@link #translate}. */
    public static <T> T translating(Class<T> port, T target) {
        Objects.requireNonNull(port, "port");
        Objects.requireNonNull(target, "target");
        InvocationHandler handler = (proxy, method, args) -> {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException runtime) {
                    throw translate(runtime);
                }
                throw cause;
            }
        };
        return port.cast(Proxy.newProxyInstance(port.getClassLoader(), new Class<?>[] {port}, handler));
    }
}
