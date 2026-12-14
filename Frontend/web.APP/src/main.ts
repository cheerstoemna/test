import { bootstrapApplication } from '@angular/platform-browser';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { authInterceptor } from '../../shared/auth-session';
import { Component, computed, inject, signal, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { GatewayApi, ModuleInfo } from '../../shared/api';
import { FireRiskWorkspace } from './fire-risk/fire-risk-workspace';
import { PlantingRecord, RecoveryApi, RecoveryProject, RecoveryIncidentContext } from './recovery-api';
import { HttpErrorResponse } from '@angular/common/http';
import { incidentProblem } from '../../shared/incident-model';
import { ResourceWorkspace } from './resources/resource-workspace';
import { IncidentWorkspace } from './incidents/incident-workspace';
import { ForestWorkspace } from './forest/forest-workspace';
import { VolunteerWorkspace } from './volunteers/volunteer-workspace';

type View = 'overview' | 'recovery' | 'resources' | 'fire-risk' | 'incidents' | 'forest' | 'volunteers';
/** Modules that already ship a business workspace, keyed by service id. */
const WORKSPACES: Record<string, View> = {
  'fire-risk-service': 'fire-risk',
  'recovery-service': 'recovery',
  'resource-service': 'resources',
  'incident-service': 'incidents',
  'forest-biodiversity-service': 'forest',
  'volunteer-service': 'volunteers'
};

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, FormsModule, FireRiskWorkspace, ResourceWorkspace, IncidentWorkspace, ForestWorkspace, VolunteerWorkspace],
  templateUrl: './app.html'
})
class App implements OnInit {
  readonly api = inject(GatewayApi);
  readonly recoveryApi = inject(RecoveryApi);
  readonly recovery = this.api.modules.find(module => module.id === 'recovery-service')!;
  readonly selected = signal<ModuleInfo>(this.api.modules[2]);
  readonly view = signal<View>('overview');
  readonly recoveryProjects = signal<RecoveryProject[]>([]);
  readonly activeRecoveryProject = signal<RecoveryProject | null>(null);
  readonly plantingRecords = signal<PlantingRecord[]>([]);
  readonly recoveryIncidentContext = signal<RecoveryIncidentContext | null>(null);
  readonly recoveryContextLoading = signal(false);
  readonly recoveryContextError = signal('');
  private recoveryContextVersion = 0;
  readonly recoveryLoading = signal(false);
  readonly plantingsLoading = signal(false);
  readonly recoveryError = signal('');
  readonly totalPlanted = computed(() => this.plantingRecords().reduce((total, record) => total + record.quantity, 0));
  address = '';

  async ngOnInit() {
    await this.api.configure();
    this.address = this.api.base();
    this.route();
    window.addEventListener('hashchange', () => this.route());
  }

  select(module: ModuleInfo) { this.selected.set(module); }
  hasWorkspace(module: ModuleInfo) { return module.id in WORKSPACES; }

  openWorkspace(module: ModuleInfo) {
    this.selected.set(module);
    const hash = `#/${module.prefix}`;
    if (location.hash === hash) this.route();
    else location.hash = `/${module.prefix}`;
  }

  openRecovery() { this.openWorkspace(this.recovery); }

  overview() {
    if (location.hash) location.hash = '';
    else this.route();
  }

  navigate(module: ModuleInfo) {
    if (this.hasWorkspace(module)) this.openWorkspace(module);
    else {
      this.select(module);
      this.overview();
    }
  }

  save() { this.api.setBase(this.address); }

  private route() {
    const prefix = location.hash.replace(/^#\/?/, '');
    const module = this.api.modules.find(item => item.prefix === prefix && item.id in WORKSPACES);
    if (module) {
      this.selected.set(module);
      this.view.set(WORKSPACES[module.id]);
      if (module.id === 'recovery-service') void this.loadRecoveryProjects();
    } else {
      this.view.set('overview');
    }
    window.scrollTo({ top: 0 });
  }

  async loadRecoveryProjects() {
    this.recoveryLoading.set(true);
    this.recoveryError.set('');
    try {
      const projects = await this.recoveryApi.listProjects();
      this.recoveryProjects.set(projects);
      const previousId = this.activeRecoveryProject()?.id;
      const active = projects.find(project => project.id === previousId) ?? projects[0] ?? null;
      this.activeRecoveryProject.set(active);
      if (active) await Promise.all([this.loadPlantings(active), this.loadIncidentContext(active)]);
      else { this.plantingRecords.set([]); this.recoveryIncidentContext.set(null); ++this.recoveryContextVersion; this.recoveryContextLoading.set(false); this.recoveryContextError.set(''); }
    } catch (error) {
      this.recoveryError.set(error instanceof Error ? error.message : 'Could not load Recovery projects. Check the Gateway and Recovery service.');
    } finally {
      this.recoveryLoading.set(false);
    }
  }

  async selectRecoveryProject(project: RecoveryProject) {
    this.activeRecoveryProject.set(project);
    await Promise.all([this.loadPlantings(project), this.loadIncidentContext(project)]);
  }

  async loadIncidentContext(project: RecoveryProject) {
    const version = ++this.recoveryContextVersion;
    const base = this.api.base();
    this.recoveryIncidentContext.set(null); this.recoveryContextError.set(''); this.recoveryContextLoading.set(true);
    try {
      const context = await this.recoveryApi.incidentContext(project.id);
      if (version === this.recoveryContextVersion && base === this.api.base()) this.recoveryIncidentContext.set(context);
    } catch (error) {
      if (version === this.recoveryContextVersion && base === this.api.base()) this.recoveryContextError.set(
        error instanceof HttpErrorResponse ? incidentProblem(error.status, error.error) : 'Could not load the incident forest details.');
    } finally {
      if (version === this.recoveryContextVersion) this.recoveryContextLoading.set(false);
    }
  }

  private async loadPlantings(project: RecoveryProject) {
    this.plantingsLoading.set(true);
    this.recoveryError.set('');
    try {
      this.plantingRecords.set(await this.recoveryApi.listPlantings(project.id));
    } catch (error) {
      this.recoveryError.set(error instanceof Error ? error.message : 'Could not load planting records for this project.');
    } finally {
      this.plantingsLoading.set(false);
    }
  }
}

bootstrapApplication(App, { providers: [provideHttpClient(withInterceptors([authInterceptor]))] }).catch(console.error);
