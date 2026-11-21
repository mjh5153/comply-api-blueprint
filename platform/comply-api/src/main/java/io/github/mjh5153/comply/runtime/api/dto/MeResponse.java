package io.github.mjh5153.comply.runtime.api.dto;

import java.util.Set;

public record MeResponse(String tenantId, String subjectRef, Set<String> roles, String tenantStatus) {
}
