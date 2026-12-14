import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, firstValueFrom, timeout } from 'rxjs';
import { GatewayApi } from './api';
import { gatewayUrl } from './gateway-url';
import { AssessmentDraft, DamageAssessment, FireIncident, IncidentDraft, IncidentForestZone, IncidentPhoto, IncidentStatus, PhotoCapture, SameFire, incidentProblem, IncidentEvent, FireRiskContext } from './incident-model';

@Injectable({ providedIn: 'root' })
export class IncidentApi {
  private readonly http = inject(HttpClient);
  private readonly gateway = inject(GatewayApi);
  private url(path: string) { return gatewayUrl(this.gateway.base(), 'incidents', path); }
  private async call<T>(request: Observable<T>, limit = 15000): Promise<T> {
    try { return await firstValueFrom(request.pipe(timeout(limit))); }
    catch (error) { throw new Error(error instanceof HttpErrorResponse ? incidentProblem(error.status, error.error) : 'The request timed out. Please try again.'); }
  }
  incidents() { return this.call(this.http.get<FireIncident[]>(this.url('/fire-incidents'))); }
  forestZones() { return this.call(this.http.get<IncidentForestZone[]>(this.url('/api/forest-zones'))); }
  incident(id: number) { return this.call(this.http.get<FireIncident>(this.url(`/fire-incidents/${id}`))); }
  createIncident(body: IncidentDraft) { return this.call(this.http.post<FireIncident>(this.url('/fire-incidents'), body)); }
  updateIncident(id: number, body: IncidentDraft) { return this.call(this.http.put<FireIncident>(this.url(`/fire-incidents/${id}`), body)); }
  updateStatus(id: number, status: IncidentStatus) { return this.call(this.http.patch<FireIncident>(this.url(`/fire-incidents/${id}/status`), { status })); }
  deleteIncident(id: number) { return this.call(this.http.delete<void>(this.url(`/fire-incidents/${id}`))); }
  assessments() { return this.call(this.http.get<DamageAssessment[]>(this.url('/damage-assessments'))); }
  createAssessment(body: AssessmentDraft) { return this.call(this.http.post<DamageAssessment>(this.url('/damage-assessments'), { ...body, severity: body.severity.trim(), notes: body.notes.trim() || null })); }
  updateAssessment(id: number, body: AssessmentDraft) { return this.call(this.http.put<DamageAssessment>(this.url(`/damage-assessments/${id}`), { ...body, severity: body.severity.trim(), notes: body.notes.trim() || null })); }
  deleteAssessment(id: number) { return this.call(this.http.delete<void>(this.url(`/damage-assessments/${id}`))); }
  fireRisk(id: number) { return this.call(this.http.get<FireRiskContext>(this.url(`/fire-incidents/${id}/fire-risk`)), 8000); }
  zoneRisks(zoneIds: number[]) { return this.call(this.http.get<FireRiskContext[]>(this.url('/fire-incidents/fire-risk'), { params: { forestZoneIds: zoneIds.join(',') } }), 20000); }
  history(id: number) { return this.call(this.http.get<IncidentEvent[]>(this.url(`/fire-incidents/${id}/history`))); }
  photos(id: number) { return this.call(this.http.get<IncidentPhoto[]>(this.url(`/fire-incidents/${id}/photos`))); }
  /** Saved first, then analysed by analytics-service, which can take a few seconds: allow 40s. */
  uploadPhoto(id: number, file: Blob, name: string, capture: PhotoCapture) {
    const form = new FormData();
    form.append('image', file, name);
    form.append('capturedAt', capture.capturedAt);
    form.append('source', capture.source);
    if (capture.latitude !== null && capture.longitude !== null) {
      form.append('captureLatitude', String(capture.latitude));
      form.append('captureLongitude', String(capture.longitude));
    }
    return this.call(this.http.post<IncidentPhoto>(this.url(`/fire-incidents/${id}/photos`), form), 40000);
  }
  reanalyzePhoto(id: number, photoId: number) { return this.call(this.http.post<IncidentPhoto>(this.url(`/fire-incidents/${id}/photos/${photoId}/analysis`), null), 40000); }
  /** The photo itself. Fetched with the login token (an <img src> could not send it), then shown from a blob: URL. */
  photoBlob(id: number, photoId: number) { return this.call(this.http.get(this.url(`/fire-incidents/${id}/photos/${photoId}/file`), { responseType: 'blob' }), 30000); }
  sameFire(id: number) { return this.call(this.http.get<SameFire>(this.url(`/fire-incidents/${id}/same-fire`)), 20000); }
}
