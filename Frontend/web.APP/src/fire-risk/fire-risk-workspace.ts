import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { FireRiskApi, FireRiskError } from '../../../shared/fire-risk-api';
import { ForestApi } from '../../../shared/forest-api';
import { ForestZone } from '../../../shared/forest-model';
import {
  RISK_LEVELS, RiskAssessment, RiskAssessmentRequest, RiskLevel, RiskThreshold, RiskThresholdRequest,
  WeatherRecord, WeatherRecordRequest
} from '../../../shared/fire-risk-model';

type Tab = 'dashboard' | 'assessments' | 'weather' | 'thresholds';
type FormTab = Exclude<Tab, 'dashboard'>;

@Component({
  selector: 'app-fire-risk-workspace',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './fire-risk-workspace.html',
  styleUrl: './fire-risk-workspace.css'
})
export class FireRiskWorkspace implements OnInit {
  private readonly api = inject(FireRiskApi);
  private readonly forest = inject(ForestApi);
  readonly riskLevels = RISK_LEVELS;
  readonly tabs: { id: Tab; label: string }[] = [
    { id: 'dashboard', label: 'Dashboard' }, { id: 'assessments', label: 'Risk assessments' },
    { id: 'weather', label: 'Weather records' }, { id: 'thresholds', label: 'Risk thresholds' }
  ];

  readonly tab = signal<Tab>('dashboard');
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly loadError = signal('');
  readonly formError = signal('');
  readonly notice = signal('');
  readonly zonesError = signal('');
  readonly zones = signal<ForestZone[]>([]);
  readonly assessments = signal<RiskAssessment[]>([]);
  readonly weatherRecords = signal<WeatherRecord[]>([]);
  readonly thresholds = signal<RiskThreshold[]>([]);
  readonly formTab = signal<FormTab | null>(null);
  readonly editingId = signal<number | null>(null);

  readonly orderedAssessments = computed(() => [...this.assessments()].sort((a, b) => Date.parse(b.assessedAt) - Date.parse(a.assessedAt)));
  readonly orderedWeather = computed(() => [...this.weatherRecords()].sort((a, b) => Date.parse(b.recordedAt) - Date.parse(a.recordedAt)));
  readonly severeCount = computed(() => this.assessments().filter(a => a.riskLevel === 'HIGH' || a.riskLevel === 'VERY_HIGH').length);
  readonly averageScore = computed(() => {
    const rows = this.assessments();
    return rows.length ? Math.round(rows.reduce((sum, row) => sum + row.riskScore, 0) / rows.length) : 0;
  });
  readonly levelCounts = computed(() => Object.fromEntries(RISK_LEVELS.map(level => [level.value,
    this.assessments().filter(row => row.riskLevel === level.value).length])) as Record<RiskLevel, number>);
  readonly maxLevelCount = computed(() => Math.max(1, ...Object.values(this.levelCounts())));

  assessmentForm: RiskAssessmentRequest = this.emptyAssessment();
  weatherForm: WeatherRecordRequest = this.emptyWeather();
  thresholdForm: RiskThresholdRequest = { riskLevel: 'LOW', minimumScore: 0, maximumScore: 25 };

  async ngOnInit() { await this.refresh(); }

  async open(tab: Tab) {
    this.tab.set(tab);
    this.closeForm();
    await this.refresh();
  }

  async refresh() {
    this.loading.set(true);
    this.loadError.set('');
    try {
      const [assessments, weather, thresholds] = await Promise.all([
        this.api.assessments(), this.api.weatherRecords(), this.api.thresholds()
      ]);
      this.assessments.set(assessments);
      this.weatherRecords.set(weather);
      this.thresholds.set(thresholds);
    } catch (error) {
      this.loadError.set(this.message(error));
    } finally {
      this.loading.set(false);
    }
    await this.loadZones();
  }

  /** Forest zones come from Biodiversity; Fire Risk stores only their numeric id. */
  private async loadZones() {
    try {
      this.zones.set(await this.forest.zones());
      this.zonesError.set('');
    } catch {
      this.zones.set([]);
      this.zonesError.set('Forest zones could not be loaded. Check that the Biodiversity service is running.');
    }
  }

  zoneName(id: number | null) {
    if (id === null) return '';
    return this.zones().find(zone => zone.id === id)?.name ?? `Zone #${id}`;
  }

  /** Asks Analytics (through Fire Risk) for a score and saves the assessment (contract C17). */
  async calculate(row: WeatherRecord) {
    this.saving.set(true);
    this.loadError.set('');
    this.notice.set('');
    try {
      const result = await this.api.calculate(row.id);
      this.notice.set(`Risk calculated for ${this.zoneName(row.forestZoneId)}: score ${result.assessment.riskScore} (${this.levelLabel(result.assessment.riskLevel)}), source ${result.source}.`);
      await this.refresh();
    } catch (error) {
      this.loadError.set(this.message(error));
    } finally { this.saving.set(false); }
  }

  newAssessment() { this.assessmentForm = this.emptyAssessment(); this.showForm('assessments'); }
  editAssessment(row: RiskAssessment) {
    this.assessmentForm = { forestZoneId: row.forestZoneId, riskScore: row.riskScore, riskLevel: row.riskLevel,
      assessedAt: this.toLocalDateTime(row.assessedAt), weatherRecordId: row.weatherRecordId };
    this.showForm('assessments', row.id);
  }
  newWeather() { this.weatherForm = this.emptyWeather(); this.showForm('weather'); }
  editWeather(row: WeatherRecord) {
    this.weatherForm = { forestZoneId: row.forestZoneId, temperatureCelsius: row.temperatureCelsius,
      humidityPercent: row.humidityPercent, windSpeedKph: row.windSpeedKph, rainfallMm: row.rainfallMm,
      recordedAt: this.toLocalDateTime(row.recordedAt) };
    this.showForm('weather', row.id);
  }
  newThreshold() { this.thresholdForm = { riskLevel: this.firstUnusedLevel(), minimumScore: 0, maximumScore: 25 }; this.showForm('thresholds'); }
  editThreshold(row: RiskThreshold) {
    this.thresholdForm = { riskLevel: row.riskLevel, minimumScore: row.minimumScore, maximumScore: row.maximumScore };
    this.showForm('thresholds', row.id);
  }

  async saveAssessment() {
    const body = { ...this.assessmentForm, forestZoneId: Number(this.assessmentForm.forestZoneId), assessedAt: this.toInstant(this.assessmentForm.assessedAt),
      weatherRecordId: this.assessmentForm.weatherRecordId ? Number(this.assessmentForm.weatherRecordId) : null };
    const id = this.editingId();
    await this.submit(id === null ? this.api.createAssessment(body) : this.api.updateAssessment(id, body), 'Risk assessment saved.');
  }
  async saveWeather() {
    const body = { ...this.weatherForm, forestZoneId: Number(this.weatherForm.forestZoneId), recordedAt: this.toInstant(this.weatherForm.recordedAt) };
    const id = this.editingId();
    await this.submit(id === null ? this.api.createWeatherRecord(body) : this.api.updateWeatherRecord(id, body), 'Weather record saved.');
  }
  async saveThreshold() {
    const id = this.editingId();
    await this.submit(id === null ? this.api.createThreshold(this.thresholdForm) : this.api.updateThreshold(id, this.thresholdForm), 'Risk threshold saved.');
  }

  async deleteAssessment(row: RiskAssessment) {
    if (!window.confirm(`Delete the ${this.levelLabel(row.riskLevel).toLowerCase()} assessment for ${this.zoneName(row.forestZoneId)}?`)) return;
    await this.mutate(this.api.deleteAssessment(row.id));
  }
  async deleteWeather(row: WeatherRecord) {
    if (!window.confirm(`Delete the weather record for ${this.zoneName(row.forestZoneId)}?`)) return;
    await this.mutate(this.api.deleteWeatherRecord(row.id));
  }
  async deleteThreshold(row: RiskThreshold) {
    if (!window.confirm(`Delete the ${this.levelLabel(row.riskLevel).toLowerCase()} risk threshold?`)) return;
    await this.mutate(this.api.deleteThreshold(row.id));
  }

  private async submit(request: Promise<unknown>, success: string) {
    this.saving.set(true);
    this.formError.set('');
    try {
      await request;
      this.formTab.set(null);
      await this.refresh();
    } catch (error) {
      this.formError.set(this.message(error));
    } finally { this.saving.set(false); }
  }

  private async mutate(request: Promise<unknown>) {
    this.loadError.set('');
    try { await request; await this.refresh(); }
    catch (error) { this.loadError.set(this.message(error)); }
  }

  private showForm(tab: FormTab, id: number | null = null) {
    this.formError.set('');
    this.editingId.set(id);
    this.formTab.set(tab);
  }
  closeForm() { this.formTab.set(null); this.editingId.set(null); this.formError.set(''); }
  private emptyAssessment(): RiskAssessmentRequest {
    return { forestZoneId: this.zones()[0]?.id ?? null, riskScore: 0, riskLevel: 'LOW', assessedAt: this.nowLocal(), weatherRecordId: null };
  }
  private emptyWeather(): WeatherRecordRequest {
    return { forestZoneId: this.zones()[0]?.id ?? null, temperatureCelsius: 25, humidityPercent: 50, windSpeedKph: 0, rainfallMm: 0, recordedAt: this.nowLocal() };
  }
  private nowLocal() { const date = new Date(); date.setMinutes(date.getMinutes() - date.getTimezoneOffset()); return date.toISOString().slice(0, 16); }
  private toLocalDateTime(value: string) { const date = new Date(value); date.setMinutes(date.getMinutes() - date.getTimezoneOffset()); return date.toISOString().slice(0, 16); }
  private toInstant(value: string) { return new Date(value).toISOString(); }
  private firstUnusedLevel(): RiskLevel { return RISK_LEVELS.find(level => !this.thresholds().some(row => row.riskLevel === level.value))?.value ?? 'LOW'; }
  private message(error: unknown) { return error instanceof FireRiskError || error instanceof Error ? error.message : 'Unexpected error.'; }

  levelLabel(level: RiskLevel) { return RISK_LEVELS.find(option => option.value === level)?.label ?? level; }
  scoreWidth(score: number) { return Math.max(0, Math.min(100, score)); }
  scoreClass(score: number) { return score >= 81 ? 'very-high' : score >= 61 ? 'high' : score >= 26 ? 'moderate' : 'low'; }
  levelWidth(level: RiskLevel) { return Math.round(this.levelCounts()[level] * 100 / this.maxLevelCount()); }
  weatherFor(id: number | null) { return id === null ? null : this.weatherRecords().find(row => row.id === id) ?? null; }
  weatherInUse(id: number) { return this.assessments().some(row => row.weatherRecordId === id); }
}
