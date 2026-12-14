import { Component, ElementRef, OnDestroy, OnInit, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { GatewayApi } from '../../../shared/api';
import { IncidentApi } from '../../../shared/incident-api';
import { IncidentPhotos } from '../../../shared/incident-photos';
import { IncidentHistory } from '../../../shared/incident-history';
import { FireRiskCard } from '../../../shared/fire-risk-card';
import { AuthSession, ROLE_LABELS } from '../../../shared/auth-session';
import { LoginPanel } from '../../../shared/login-panel';
import { AccountAdmin } from '../../../shared/account-admin';
import {
  AssessmentDraft, DamageAssessment, FireIncident, INCIDENT_STATUSES, IncidentDraft, IncidentFilter, IncidentForestZone, IncidentStatus,
  assessmentValidation, filterIncidents, FireRiskContext, riskLabel, incidentValidation, localToday, newAssessment, newIncident, nextStatus, statusLabel
} from '../../../shared/incident-model';

type Tab = 'dashboard' | 'incidents' | 'assessments';
type Dialog = { kind: 'incident'; id: number | null } | { kind: 'assessment'; id: number | null } |
  { kind: 'details'; id: number } | { kind: 'confirm'; title: string; message: string; action: string; danger: boolean; run: () => Promise<unknown>; success: string };

@Component({
  selector: 'app-incident-workspace', standalone: true, imports: [CommonModule, FormsModule, IncidentPhotos, IncidentHistory, FireRiskCard, LoginPanel, AccountAdmin],
  templateUrl: './incident-workspace.html', styleUrl: './incident-workspace.css'
})
export class IncidentWorkspace implements OnInit, OnDestroy {
  private readonly api = inject(IncidentApi);
  private readonly gateway = inject(GatewayApi);
  readonly modal = viewChild<ElementRef<HTMLDialogElement>>('modal');
  /** The photo list inside the "report an incident" form. */
  readonly reportPhotos = viewChild(IncidentPhotos);
  readonly statuses = INCIDENT_STATUSES;
  readonly label = statusLabel;
  readonly nextStatus = nextStatus;
  readonly today = localToday();
  readonly tab = signal<Tab>('dashboard');
  readonly loading = signal(false);
  readonly loaded = signal(false);
  readonly saving = signal(false);
  readonly loadError = signal('');
  readonly formError = signal('');
  readonly dialog = signal<Dialog | null>(null);
  readonly incidents = signal<FireIncident[]>([]);
  readonly assessments = signal<DamageAssessment[]>([]);
  readonly forestZones = signal<IncidentForestZone[]>([]);
  readonly zonesLoading = signal(false);
  readonly zonesError = signal('');
  readonly notice = signal<{ tone: 'success' | 'error'; text: string } | null>(null);
  readonly filters = signal<IncidentFilter>({ query: '', status: '', from: '', to: '', sort: 'newest' });
  readonly assessmentFilter = signal({ query: '', incidentId: '', severity: '' });
  readonly page = signal(0);
  readonly assessmentPage = signal(0);
  readonly pageSize = 8;
  /** Current fire risk per forest zone (officers only), for the list badges and the risk sort. */
  readonly zoneRisks = signal<Record<number, FireRiskContext>>({});
  readonly riskLabel = riskLabel;
  readonly filtered = computed(() => filterIncidents(this.incidents(), this.filters(), this.zoneRisks()));
  readonly pageCount = computed(() => Math.max(1, Math.ceil(this.filtered().length / this.pageSize)));
  readonly rows = computed(() => this.filtered().slice(this.page() * this.pageSize, (this.page() + 1) * this.pageSize));
  readonly recent = computed(() => filterIncidents(this.incidents(), { query: '', status: '', from: '', to: '', sort: 'newest' }).slice(0, 5));
  readonly recentAssessments = computed(() => [...this.assessments()].sort((a, b) => b.id - a.id).slice(0, 4));
  readonly counts = computed(() => this.incidents().reduce((all, item) => ({ ...all, [item.status]: all[item.status] + 1 }), { REPORTED: 0, VERIFIED: 0, CLOSED: 0 }));
  readonly severities = computed(() => [...new Set(this.assessments().map(item => item.severity))].sort());
  readonly filteredAssessments = computed(() => {
    const f = this.assessmentFilter(); const query = f.query.trim().toLowerCase();
    return this.assessments().filter(item => (!f.incidentId || String(item.incidentId) === f.incidentId) &&
      (!f.severity || item.severity === f.severity) && (!query || `${item.id} ${item.incidentId} ${item.severity} ${item.notes ?? ''}`.toLowerCase().includes(query)))
      .sort((a, b) => b.id - a.id);
  });
  readonly assessmentPageCount = computed(() => Math.max(1, Math.ceil(this.filteredAssessments().length / this.pageSize)));
  readonly assessmentRows = computed(() => this.filteredAssessments().slice(this.assessmentPage() * this.pageSize, (this.assessmentPage() + 1) * this.pageSize));
  readonly detail = computed(() => { const d = this.dialog(); return d?.kind === 'details' ? this.incidents().find(item => item.id === d.id) : undefined; });
  readonly detailAssessments = computed(() => this.assessments().filter(item => item.incidentId === this.detail()?.id));
  incidentForm: IncidentDraft = newIncident();
  readonly auth = inject(AuthSession);
  readonly roleLabels = ROLE_LABELS;
  readonly accountsOpen = signal(false);
  private lastUser: number | null | undefined = undefined;
  assessmentForm: AssessmentDraft = newAssessment();
  private noticeTimer?: ReturnType<typeof setTimeout>;
  private version = 0;
  private zonesVersion = 0;
  private destroyed = false;
  private lastBase = this.gateway.base();

  constructor() {
    effect(() => {
      const element = this.modal()?.nativeElement;
      if (!element) return;
      if (this.dialog() && !element.open) element.showModal();
      else if (!this.dialog() && element.open) element.close();
    });
    // Signing in or out must not leave another user's records on screen.
    effect(() => {
      const user = this.auth.user()?.id ?? null;
      if (this.lastUser !== undefined && user !== this.lastUser) {
        untracked(() => { this.incidents.set([]); this.assessments.set([]); this.zoneRisks.set({}); this.loaded.set(false); this.dialog.set(null); this.accountsOpen.set(false); if (user !== null) this.refresh(); });
      }
      this.lastUser = user;
    });
    // Changing the gateway must not leave records from the previous environment on screen.
    effect(() => {
      const base = this.gateway.base();
      if (base !== this.lastBase) {
        this.lastBase = base;
        untracked(() => { this.incidents.set([]); this.assessments.set([]); this.forestZones.set([]); this.loaded.set(false); this.dialog.set(null); this.refresh(); });
      }
    });
  }
  /** Officers edit any incident; a reporter only their own, until an officer has verified it. */
  canEdit(item: FireIncident) { return this.auth.canReview() || (item.reportedBy === this.auth.user()?.id && item.status === 'REPORTED'); }
  ngOnInit() { this.refresh(); }
  ngOnDestroy() { this.destroyed = true; ++this.version; ++this.zonesVersion; clearTimeout(this.noticeTimer); this.modal()?.nativeElement.close(); }
  async refresh() {
    if (!this.auth.user()) return;
    void this.loadForestZones();
    const version = ++this.version;
    this.loading.set(true); this.loadError.set('');
    try {
      const [incidents, assessments] = await Promise.all([this.api.incidents(), this.api.assessments()]);
      if (version !== this.version || this.destroyed) return;
      this.incidents.set(incidents); this.assessments.set(assessments); this.loaded.set(true);
      void this.loadZoneRisks(incidents, version);
      this.page.update(page => Math.min(page, this.pageCount() - 1));
      this.assessmentPage.update(page => Math.min(page, this.assessmentPageCount() - 1));
    } catch (error) { if (version === this.version) this.loadError.set(this.message(error)); }
    finally { if (version === this.version) this.loading.set(false); }
  }
  /** Optional: if Fire Risk is down the list simply shows no risk badges. */
  private async loadZoneRisks(incidents: FireIncident[], version: number) {
    const zones = [...new Set(incidents.filter(i => i.status !== 'CLOSED').map(i => i.forestZoneId))].slice(0, 100);
    if (!this.auth.canReview() || !zones.length) { this.zoneRisks.set({}); return; }
    try {
      const risks = await this.api.zoneRisks(zones);
      if (version === this.version && !this.destroyed) this.zoneRisks.set(Object.fromEntries(risks.map(r => [r.forestZoneId, r])));
    } catch { if (version === this.version) this.zoneRisks.set({}); }
  }
  open(tab: Tab) { this.tab.set(tab); }
  async loadForestZones() {
    if (!this.auth.user()) return;
    const version = ++this.zonesVersion;
    this.zonesLoading.set(true); this.zonesError.set('');
    try {
      const zones = await this.api.forestZones();
      if (version !== this.zonesVersion || this.destroyed) return;
      this.forestZones.set(zones);
    } catch (error) {
      if (version === this.zonesVersion && !this.destroyed) {
        this.forestZones.set([]); this.zonesError.set(this.message(error));
      }
    } finally {
      if (version === this.zonesVersion && !this.destroyed) this.zonesLoading.set(false);
    }
  }
  zoneName(id: number) { return this.forestZones().find(zone => zone.id === id)?.name ?? 'Forest zone #' + id; }
  setFilters(patch: Partial<IncidentFilter>) { this.filters.update(f => ({ ...f, ...patch })); this.page.set(0); }
  resetFilters() { this.filters.set({ query: '', status: '', from: '', to: '', sort: 'newest' }); this.page.set(0); }
  setAssessmentFilters(patch: Partial<{ query: string; incidentId: string; severity: string }>) { this.assessmentFilter.update(f => ({ ...f, ...patch })); this.assessmentPage.set(0); }
  showStatus(status: IncidentStatus | '') { this.resetFilters(); this.setFilters({ status }); this.tab.set('incidents'); }
  countAssessments(id: number) { return this.assessments().filter(item => item.incidentId === id).length; }
  showDetails(id: number) { this.formError.set(''); this.dialog.set({ kind: 'details', id }); }
  createIncident() { this.incidentForm = newIncident(); this.openDialog({ kind: 'incident', id: null }); void this.loadForestZones(); }
  editIncident(item: FireIncident) { this.incidentForm = { forestZoneId: item.forestZoneId, fireDate: item.fireDate, latitude: item.latitude, longitude: item.longitude }; this.openDialog({ kind: 'incident', id: item.id }); void this.loadForestZones(); }
  createAssessment(id: number | null = null) { this.assessmentForm = newAssessment(id); this.openDialog({ kind: 'assessment', id: null }); }
  editAssessment(item: DamageAssessment) { this.assessmentForm = { incidentId: item.incidentId, burnedAreaHa: item.burnedAreaHa, severity: item.severity, notes: item.notes ?? '' }; this.openDialog({ kind: 'assessment', id: item.id }); }
  private openDialog(dialog: Dialog) { this.formError.set(''); this.dialog.set(dialog); }
  close(event?: Event) { event?.preventDefault(); if (!this.saving()) { this.dialog.set(null); this.formError.set(''); } }
  backdrop(event: MouseEvent) { if (event.target === this.modal()?.nativeElement) this.close(); }
  saveIncident(id: number | null) {
    if (this.saving()) return;
    if (this.zonesLoading() || this.zonesError() || !this.forestZones().some(zone => zone.id === this.incidentForm.forestZoneId)) {
      this.formError.set('Choose an available forest zone. Reload the list if needed.'); return;
    }
    const problem = incidentValidation(this.incidentForm);
    if (problem) { this.formError.set(problem); return; }
    if (id === null) return this.report();
    return this.mutate(() => this.api.updateIncident(id, this.incidentForm), `Incident #${id} updated.`);
  }
  /** Creates the incident, then sends the photos taken in the form. With photos, the new incident opens so the checks can be seen. */
  private async report() {
    if (this.saving()) return;
    this.saving.set(true); this.formError.set('');
    let incident: FireIncident;
    try { incident = await this.api.createIncident(this.incidentForm); }
    catch (error) { if (!this.destroyed) this.formError.set(this.message(error)); this.saving.set(false); return; }
    const photos = this.reportPhotos();
    const result = photos ? await photos.uploadPending(incident.id) : { sent: 0, failed: 0 };
    this.saving.set(false);
    if (this.destroyed) return;
    await this.refresh();
    if (this.destroyed) return;
    this.dialog.set(result.sent || result.failed ? { kind: 'details', id: incident.id } : null);
    this.notify(result.failed
      ? `Incident #${incident.id} reported, but ${result.failed} photo${result.failed === 1 ? '' : 's'} could not be sent. Take ${result.failed === 1 ? 'it' : 'them'} again in Field photos.`
      : `Incident #${incident.id} reported${result.sent ? ` with ${result.sent} photo${result.sent === 1 ? '' : 's'}` : ''}.`);
  }
  saveAssessment(id: number | null) {
    const problem = assessmentValidation(this.assessmentForm);
    if (problem) { this.formError.set(problem); return; }
    return this.mutate(() => id === null ? this.api.createAssessment(this.assessmentForm) : this.api.updateAssessment(id, this.assessmentForm), id === null ? 'Damage assessment recorded.' : `Assessment #${id} updated.`);
  }
  changeStatus(item: FireIncident) {
    const status = nextStatus(item.status); if (!status) return;
    this.openDialog({ kind: 'confirm', title: `${status === 'VERIFIED' ? 'Verify' : 'Close'} incident #${item.id}?`,
      message: status === 'VERIFIED' ? 'Confirm that this reported fire incident has been verified.' : 'Mark this incident as closed. It cannot be reopened with the current workflow.',
      action: status === 'VERIFIED' ? 'Verify incident' : 'Close incident', danger: false,
      run: () => this.api.updateStatus(item.id, status), success: `Incident #${item.id} ${statusLabel(status).toLowerCase()}.` });
  }
  deleteIncident(item: FireIncident) {
    this.openDialog({ kind: 'confirm', title: `Delete incident #${item.id}?`, message: 'This permanently removes the incident and its field photos. Incidents with damage assessments cannot be deleted; remove their assessments first.', action: 'Delete incident', danger: true,
      run: () => this.api.deleteIncident(item.id), success: `Incident #${item.id} deleted.` });
  }
  deleteAssessment(item: DamageAssessment) {
    this.openDialog({ kind: 'confirm', title: `Delete assessment #${item.id}?`, message: `This permanently removes the assessment linked to incident #${item.incidentId}. The incident will be kept.`, action: 'Delete assessment', danger: true,
      run: () => this.api.deleteAssessment(item.id), success: `Assessment #${item.id} deleted.` });
  }
  confirm(dialog: Extract<Dialog, { kind: 'confirm' }>) { return this.mutate(dialog.run, dialog.success); }
  private async mutate(run: () => Promise<unknown>, success: string) {
    if (this.saving()) return;
    this.saving.set(true); this.formError.set('');
    try {
      await run(); if (this.destroyed) return;
      this.dialog.set(null); this.notify(success); await this.refresh();
    } catch (error) { if (!this.destroyed) this.formError.set(this.message(error)); }
    finally { this.saving.set(false); }
  }
  private notify(text: string) { clearTimeout(this.noticeTimer); this.notice.set({ tone: 'success', text }); this.noticeTimer = setTimeout(() => this.notice.set(null), 6000); }
  private message(error: unknown) { return error instanceof Error ? error.message : 'Something went wrong. Please try again.'; }
  severityTone(value: string) { const severity = value.toLowerCase(); return ['low', 'moderate', 'high', 'critical'].includes(severity) ? severity : 'neutral'; }
  mapLink(item: FireIncident) { return `https://www.openstreetmap.org/?mlat=${item.latitude}&mlon=${item.longitude}#map=13/${item.latitude}/${item.longitude}`; }
}
