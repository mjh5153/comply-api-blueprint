package io.github.mjh5153.comply.runtime.api.testing;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.mjh5153.comply.Implements;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.logstash.logback.marker.ObjectAppendingMarker;
import org.slf4j.LoggerFactory;

/** Test only: collects the structured fields of every log event in this JVM while started. */
@Implements({"FR-14", "GCP-12"})
public final class LogCapture {
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final ch.qos.logback.classic.Logger root =
            (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);

    public static LogCapture start() {
        LogCapture capture = new LogCapture();
        capture.appender.start();
        capture.root.addAppender(capture.appender);
        return capture;
    }

    public List<Map<String, Object>> events(String event) {
        List<Map<String, Object>> found = new ArrayList<>();
        for (ILoggingEvent e : List.copyOf(appender.list)) {
            Map<String, Object> fields = new LinkedHashMap<>(e.getMDCPropertyMap());
            Object[] args = e.getArgumentArray();
            if (args != null) {
                for (Object arg : args) {
                    if (arg instanceof ObjectAppendingMarker marker) {
                        fields.put(marker.getFieldName(), valueOf(marker));
                    }
                }
            }
            if (event.equals(fields.get("event"))) {
                found.add(fields);
            }
        }
        return found;
    }

    public void stop() {
        root.detachAppender(appender);
        appender.stop();
    }

    /** getFieldValue is protected in the encoder version on the classpath, so it is read reflectively. */
    private static Object valueOf(ObjectAppendingMarker marker) {
        try {
            Method method = ObjectAppendingMarker.class.getDeclaredMethod("getFieldValue");
            method.setAccessible(true);
            return method.invoke(marker);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
