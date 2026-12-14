export type IncidentStatus = 'REPORTED' | 'VERIFIED' | 'CLOSED';
export interface IncidentForestZone {
  id: number; name: string; governorate: string; latitude: number | null; longitude: number | null;
}
export interface FireIncident {
  id: number; forestZoneId: number; fireDate: string; latitude: number; longitude: number; status: IncidentStatus;
  /** auth-service user id and name of who reported it; null for reports made before login existed. */
  reportedBy?: number | null; reporterName?: string | null;
}
export interface DamageAssessment {
  id: number; incidentId: number; burnedAreaHa: number; severity: string; notes: string | null;
}
export interface IncidentDraft { forestZoneId: number | null; fireDate: string; latitude: number | null; longitude: number | null; }
export interface AssessmentDraft { incidentId: number | null; burnedAreaHa: number | null; severity: string; notes: string; }
export interface IncidentFilter { query: string; status: IncidentStatus | ''; from: string; to: string; sort: 'newest' | 'oldest' | 'risk'; }
export type RiskLevel = 'LOW' | 'MODERATE' | 'HIGH' | 'VERY_HIGH';
/** Fire risk of a forest zone, from fire-risk-service through incident-service (officers only). */
export interface FireRiskContext {
  forestZoneId: number; status: 'AVAILABLE' | 'STALE' | 'NO_ASSESSMENT' | 'UNAVAILABLE';
  riskLevel: RiskLevel | null; riskScore: number | null; assessedAt: string | null; assessmentId: number | null; message: string | null;
}
const RISK_RANK: Record<RiskLevel, number> = { LOW: 1, MODERATE: 2, HIGH: 3, VERY_HIGH: 4 };
export function riskLabel(level: string | null | undefined): string {
  return level === 'VERY_HIGH' ? 'Very high' : level ? level.charAt(0) + level.slice(1).toLowerCase() : '';
}
/** Higher for more dangerous zones; 0 when Fire Risk has no usable assessment. */
export function riskRank(risk: FireRiskContext | undefined): number { return risk?.riskLevel ? RISK_RANK[risk.riskLevel] ?? 0 : 0; }
export const INCIDENT_STATUSES: IncidentStatus[] = ['REPORTED', 'VERIFIED', 'CLOSED'];
export function localToday(): string {
  const date = new Date();
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 10);
}
export function newIncident(): IncidentDraft { return { forestZoneId: null, fireDate: localToday(), latitude: null, longitude: null }; }
export function newAssessment(incidentId: number | null = null): AssessmentDraft { return { incidentId, burnedAreaHa: null, severity: 'LOW', notes: '' }; }
export function nextStatus(status: IncidentStatus): IncidentStatus | null { return status === 'REPORTED' ? 'VERIFIED' : status === 'VERIFIED' ? 'CLOSED' : null; }
export function statusLabel(status: IncidentStatus): string { return status.charAt(0) + status.slice(1).toLowerCase(); }
export function filterIncidents(items: FireIncident[], filter: IncidentFilter, risks: Record<number, FireRiskContext> = {}): FireIncident[] {
  const query = filter.query.trim().toLowerCase().replace(/^#/, '');
  return items.filter(item => (!query || `${item.id} ${item.forestZoneId}`.includes(query)) &&
    (!filter.status || item.status === filter.status) && (!filter.from || item.fireDate >= filter.from) &&
    (!filter.to || item.fireDate <= filter.to))
    .sort((a, b) => (filter.sort === 'risk' ? riskRank(risks[b.forestZoneId]) - riskRank(risks[a.forestZoneId]) : 0)
      || (filter.sort === 'oldest' ? 1 : -1) * (a.fireDate.localeCompare(b.fireDate) || a.id - b.id));
}
/** ReVerde only covers Tunisian forests: incidents must be inside Tunisia's bounding box (same rule as incident-service). */
export const TUNISIA = { minLatitude: 30.2, maxLatitude: 37.6, minLongitude: 7.5, maxLongitude: 11.6 } as const;
export function incidentValidation(value: IncidentDraft, today = localToday()): string {
  if (!Number.isSafeInteger(value.forestZoneId) || (value.forestZoneId ?? 0) <= 0) return 'Choose a forest zone.';
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value.fireDate) || !Number.isFinite(Date.parse(value.fireDate)) ||
    new Date(value.fireDate).toISOString().slice(0, 10) !== value.fireDate || value.fireDate > today) return 'Choose a valid fire date, today or earlier.';
  if (value.latitude === null || !Number.isFinite(value.latitude) || value.latitude < TUNISIA.minLatitude || value.latitude > TUNISIA.maxLatitude) return 'The location must be in Tunisia: latitude between 30.2 and 37.6.';
  if (value.longitude === null || !Number.isFinite(value.longitude) || value.longitude < TUNISIA.minLongitude || value.longitude > TUNISIA.maxLongitude) return 'The location must be in Tunisia: longitude between 7.5 and 11.6.';
  return '';
}
export function assessmentValidation(value: AssessmentDraft): string {
  if (!Number.isSafeInteger(value.incidentId) || (value.incidentId ?? 0) <= 0) return 'Choose an incident for this assessment.';
  if (value.burnedAreaHa === null || !Number.isFinite(value.burnedAreaHa) || value.burnedAreaHa < 0) return 'Burned area must be zero or greater.';
  if (!value.severity.trim() || value.severity.trim().length > 255) return 'Enter a severity of at most 255 characters.';
  if (value.notes.length > 4000) return 'Notes cannot exceed 4,000 characters.';
  return '';
}
export function incidentProblem(status: number, value: unknown): string {
  const problem = value && typeof value === 'object' ? value as Record<string, unknown> : {};
  if (problem['errors'] && typeof problem['errors'] === 'object') return Object.values(problem['errors']).join(' · ');
  if (typeof problem['detail'] === 'string') return problem['detail'];
  if (typeof problem['message'] === 'string' && problem['message']) return problem['message'];
  if (status === 0) return 'Cannot reach the gateway. Check your connection and try again.';
  if (status === 503) return 'The incident service is unavailable. Start it and check its Eureka registration.';
  if (status === 409) return 'This action conflicts with the current record. Refresh the page and check its status or linked assessments.';
  if (status === 404) return 'This record no longer exists. Refresh to see the latest data.';
  if (status === 400) return 'Check the form values and try again.';
  return 'The request failed. Please try again.';
}

// ---------------------------------------------------------------- photos checked by analytics-service

export type IncidentEventType = 'REPORTED' | 'FIRE_RISK_AT_REPORT' | 'EDITED' | 'VERIFIED' | 'CLOSED' | 'PHOTO_ADDED' | 'PHOTO_REANALYZED'
  | 'ASSESSMENT_ADDED' | 'ASSESSMENT_EDITED' | 'ASSESSMENT_DELETED';
/** One line of an incident's history (GET /fire-incidents/{id}/history). actorRole SERVICE = another microservice. */
export interface IncidentEvent {
  id: number; incidentId: number; type: IncidentEventType; occurredAt: string;
  actorId: number | null; actorName: string | null; actorRole: string; details: string | null;
}
export const EVENT_LABELS: Record<IncidentEventType, string> = {
  REPORTED: 'Fire reported', FIRE_RISK_AT_REPORT: 'Fire risk when reported', EDITED: 'Report edited', VERIFIED: 'Verified by an officer', CLOSED: 'Incident closed',
  PHOTO_ADDED: 'Photo added', PHOTO_REANALYZED: 'Photo analysed again',
  ASSESSMENT_ADDED: 'Damage assessment added', ASSESSMENT_EDITED: 'Damage assessment edited', ASSESSMENT_DELETED: 'Damage assessment removed',
};
export type PhotoAnalysisStatus = 'PENDING' | 'DONE' | 'FAILED';
export type PhotoReview = 'FIRE_LIKELY' | 'NEEDS_REVIEW' | 'PENDING' | 'FAILED';
/** LIVE_CAMERA: captured by the in-page webcam. FILE: a phone camera picture or a picked file. */
export type PhotoSource = 'LIVE_CAMERA' | 'FILE';
export interface PhotoWarning { code: string; message: string; }
export interface IncidentPhoto {
  id: number; incidentId: number; originalName: string | null; contentType: string; sizeBytes: number;
  uploadedAt: string; capturedAt: string | null; captureLatitude: number | null; captureLongitude: number | null;
  source: PhotoSource;
  analysis: { status: PhotoAnalysisStatus; label: string | null; confidence: number | null; modelVersion: string | null;
    analyzedAt: string | null; review: PhotoReview; error: string | null; };
  camera: { takenAt: string | null; make: string | null; model: string | null; latitude: number | null;
    longitude: number | null; hasCameraData: boolean; } | null;
  possibleDuplicates: { photoId: number; incidentId: number; match: 'SAME_FILE' | 'SAME_PICTURE'; distance: number; }[];
  warnings: PhotoWarning[];
}
export interface PhotoCapture { capturedAt: string; latitude: number | null; longitude: number | null; source: PhotoSource; }
export interface SameFire { incidentId: number; possibleSameFire: FireIncident[]; maxSpreadKm: number; reportsCompared: number; maxDistanceKm: number; }
export const PHOTO_TYPES = ['image/jpeg', 'image/png', 'image/webp'];
export const MAX_PHOTO_BYTES = 10 * 1024 * 1024;

/** When the photo was taken: the file's own time from the camera, never later than now (phone clocks drift). */
export function captureTime(lastModified: number, now = Date.now()): string {
  const time = Number.isFinite(lastModified) && lastModified > 0 ? Math.min(lastModified, now) : now;
  return new Date(time).toISOString();
}
export function photoValidation(file: { type: string; size: number } | null): string {
  if (!file) return 'Take a photo first.';
  if (file.type && !PHOTO_TYPES.includes(file.type)) return 'Only JPEG, PNG or WEBP photos are accepted.';
  if (file.size <= 0) return 'The photo is empty. Take it again.';
  if (file.size > MAX_PHOTO_BYTES) return 'The photo is larger than 10 MB.';
  return '';
}
/** Short text for the officer; the model judges the picture only, never whether the incident is real. */
export function photoVerdict(photo: Pick<IncidentPhoto, 'analysis'>): { text: string; tone: 'good' | 'warn' | 'neutral' } {
  const a = photo.analysis;
  if (a.status === 'PENDING') return { text: 'Analysis pending', tone: 'neutral' };
  if (a.status === 'FAILED') return { text: 'Could not be analysed', tone: 'warn' };
  const percent = a.confidence === null ? '' : ` · ${Math.round(a.confidence * 100)}%`;
  const label = a.label === 'NO_FIRE' ? 'No fire seen' : a.label === 'SMOKE' ? 'Smoke seen' : 'Fire seen';
  return { text: label + percent, tone: a.review === 'FIRE_LIKELY' ? 'good' : 'warn' };
}
/** A clear message for each reason the browser can refuse the webcam. */
export function webcamProblem(errorName: string): string {
  switch (errorName) {
    case 'NotAllowedError': case 'SecurityError': return 'Camera access was refused. Allow the camera with the icon in the browser\'s address bar, then try again.';
    case 'NotFoundError': case 'OverconstrainedError': return 'No camera was found on this computer.';
    case 'NotReadableError': case 'AbortError': return 'The camera is used by another app. Close it, then try again.';
    case 'NoMediaDevices': return 'The camera only works when the site is opened on localhost or https.';
    default: return 'The camera could not be started. Try again.';
  }
}
