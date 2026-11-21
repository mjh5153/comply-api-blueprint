package io.github.mjh5153.comply.trace;

public record RequirementRow(String id, String phase, String quote, String specSections, String verification,
                             String status) {

    public String flatId() {
        return id.replace("-", "");
    }

    public boolean isSessionDecision() {
        return quote.equals("(session decision)");
    }

    public boolean isDeferredOrRejected() {
        return status.startsWith("DEFERRED") || status.startsWith("REJECTED");
    }

    public boolean isImplemented() {
        return status.equals("IMPLEMENTED");
    }
}
