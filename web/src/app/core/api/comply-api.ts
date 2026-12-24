// implements: RGW-WEB-02, RGW-UX-01, RGW-UX-03, RGW-UX-04, RGW-UX-07, RKG-10
import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import type { Observable } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import type {
  AcceptAiProposalData,
  AcceptRequest,
  ApproveDraftData,
  CarryDecision,
  CarryDecisionRequest,
  CarryForward,
  DecideCarryData,
  DraftDetail,
  GetAiProposalData,
  GetCarryForwardData,
  GetDraftData,
  ListAiProposalsData,
  ListDraftsData,
  ListDraftsResponse,
  ProposalDecisionResponse,
  ProposalDetail,
  ProposalSummaryPage,
  PublishDraftData,
  RejectAiProposalData,
  RejectDraftData,
  RejectRequest,
  ReviewResponse,
  ValidateDraftData,
} from './generated';
import type { Me } from './me';

export type ProposalStatus = ProposalSummaryPage['items'][number]['status'];
export type RejectReason = RejectRequest['reason'];
export type AcceptReason = AcceptRequest['reason'];
export type CarryReason = CarryDecisionRequest['reason'];
export type CarryChoice = CarryDecisionRequest['decision'];
export type DraftState = ReviewResponse['state'];
export type ValidationFinding = ReviewResponse['findings'][number];

/** The summary view's filters; view=summary is always sent, so the server never returns whole documents here. */
export type ProposalQuery = Omit<NonNullable<ListAiProposalsData['query']>, 'view'>;

/**
 * Typed calls to comply-api. Paths and shapes come from the generated types (src/app/core/api/generated), so a
 * changed path or field in admin-catalog.yaml fails compilation here. Only this class builds API URLs.
 */
@Injectable({ providedIn: 'root' })
export class ComplyApi {
  private readonly http = inject(HttpClient);
  private readonly origin = inject(APP_CONFIG).apiOrigin;

  me(): Observable<Me> {
    return this.http.get<Me>(`${this.origin}/v1/me`);
  }

  listDrafts(query: NonNullable<ListDraftsData['query']> = {}): Observable<ListDraftsResponse> {
    const path: ListDraftsData['url'] = '/v1/admin/catalog-drafts';
    return this.http.get<ListDraftsResponse>(this.origin + path, { params: toParams(query) });
  }

  getDraft(draftId: string): Observable<DraftDetail> {
    const path: GetDraftData['url'] = '/v1/admin/catalog-drafts/{draftId}';
    return this.http.get<DraftDetail>(this.origin + expand(path, { draftId }));
  }

  getCarryForward(draftId: string): Observable<CarryForward> {
    const path: GetCarryForwardData['url'] = '/v1/admin/catalog-drafts/{draftId}/carry-forward';
    return this.http.get<CarryForward>(this.origin + expand(path, { draftId }));
  }

  decideCarry(draftId: string, body: CarryDecisionRequest): Observable<CarryDecision> {
    const path: DecideCarryData['url'] = '/v1/admin/catalog-drafts/{draftId}/carry-decisions';
    return this.http.post<CarryDecision>(this.origin + expand(path, { draftId }), body);
  }

  listProposals(draftId: string, query: ProposalQuery = {}): Observable<ProposalSummaryPage> {
    const path: ListAiProposalsData['url'] = '/v1/admin/catalog-drafts/{draftId}/ai-proposals';
    return this.http.get<ProposalSummaryPage>(this.origin + expand(path, { draftId }), {
      params: toParams({ view: 'summary', ...query }),
    });
  }

  getProposal(draftId: string, proposalId: string): Observable<ProposalDetail> {
    const path: GetAiProposalData['url'] = '/v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}';
    return this.http.get<ProposalDetail>(this.origin + expand(path, { draftId, proposalId }));
  }

  acceptProposal(draftId: string, proposalId: string, reason: AcceptReason): Observable<ProposalDecisionResponse> {
    const path: AcceptAiProposalData['url'] = '/v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}/accept';
    const body: AcceptAiProposalData['body'] = { reason };
    return this.http.post<ProposalDecisionResponse>(this.origin + expand(path, { draftId, proposalId }), body);
  }

  rejectProposal(draftId: string, proposalId: string, reason: RejectReason): Observable<ProposalDecisionResponse> {
    const path: RejectAiProposalData['url'] = '/v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}/reject';
    const body: RejectAiProposalData['body'] = { reason };
    return this.http.post<ProposalDecisionResponse>(this.origin + expand(path, { draftId, proposalId }), body);
  }

  /** Answers 200 with outcome FAILED and the findings when the draft does not pass; the state is then unchanged. */
  validateDraft(draftId: string): Observable<ReviewResponse> {
    const path: ValidateDraftData['url'] = '/v1/admin/catalog-drafts/{draftId}/validate';
    return this.http.post<ReviewResponse>(this.origin + expand(path, { draftId }), null);
  }

  approveDraft(draftId: string): Observable<ReviewResponse> {
    const path: ApproveDraftData['url'] = '/v1/admin/catalog-drafts/{draftId}/approve';
    return this.http.post<ReviewResponse>(this.origin + expand(path, { draftId }), null);
  }

  rejectDraft(draftId: string, reason: RejectReason): Observable<ReviewResponse> {
    const path: RejectDraftData['url'] = '/v1/admin/catalog-drafts/{draftId}/reject';
    const body: RejectDraftData['body'] = { reason };
    return this.http.post<ReviewResponse>(this.origin + expand(path, { draftId }), body);
  }

  publishDraft(draftId: string): Observable<ReviewResponse> {
    const path: PublishDraftData['url'] = '/v1/admin/catalog-drafts/{draftId}/publish';
    return this.http.post<ReviewResponse>(this.origin + expand(path, { draftId }), null);
  }
}

function toParams(query: Record<string, string | number | undefined>): HttpParams {
  let params = new HttpParams();
  for (const [key, value] of Object.entries(query)) {
    if (value !== undefined) {
      params = params.set(key, String(value));
    }
  }
  return params;
}

/** Fills {name} segments; each value is percent-encoded, so an ID can never add a path segment or a query. */
function expand(template: string, values: Record<string, string>): string {
  return template.replace(/\{(\w+)\}/g, (_match, name: string) => {
    const value = values[name];
    if (value === undefined) {
      throw new Error(`missing path value ${name}`);
    }
    return encodeURIComponent(value);
  });
}
