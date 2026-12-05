/**
 * GET /v1/me. This route is not in admin-catalog.yaml; the type mirrors
 * platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/dto/MeResponse.java.
 */
export interface Me {
  readonly tenantId: string;
  readonly subjectRef: string;
  readonly roles: readonly string[];
  readonly tenantStatus: string;
}
