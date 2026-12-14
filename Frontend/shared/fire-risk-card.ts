import { Component, effect, inject, input, signal, untracked } from '@angular/core';
import { CommonModule } from '@angular/common';
import { IncidentApi } from './incident-api';
import { FireIncident, FireRiskContext, riskLabel } from './incident-model';

/** Officers only: fire risk of the incident's zone, from Fire Risk (Emna's service) through incident-service. */
@Component({
  selector: 'app-fire-risk-card', standalone: true, imports: [CommonModule],
  template: `
    <section class="risk" [class]="'risk tone-' + tone()" aria-live="polite">
      @if(risk(); as r){
        @if(r.riskLevel){
          <div class="level"><span class="label">Fire risk in this zone</span><strong>{{label(r.riskLevel)}}</strong><span class="score">{{r.riskScore}}/100</span></div>
          <p>Assessed {{r.assessedAt | date:'d MMM y, HH:mm'}} by Fire Risk.@if(r.status === 'STALE'){ <b>Old assessment: it may not reflect the conditions of this fire.</b>}</p>
        } @else {
          <div class="level"><span class="label">Fire risk in this zone</span><strong class="none">{{r.status === 'NO_ASSESSMENT' ? 'No data' : 'Unavailable'}}</strong></div>
          <p>{{r.message}}</p>
        }
      } @else {
        <div class="level"><span class="label">Fire risk in this zone</span><strong class="none">{{failed() ? 'Unavailable' : 'Loading…'}}</strong></div>
      }
    </section>`,
  styles: [`
    .risk{border:1px solid var(--line,#dfe6de);border-left-width:5px;border-radius:9px;padding:14px 16px;margin:0 0 20px;background:#fafbf8}
    .level{display:flex;align-items:baseline;gap:10px;flex-wrap:wrap}
    .label{font-size:11px;color:var(--muted,#77867c);text-transform:uppercase;letter-spacing:1px;font-weight:700}
    strong{font-size:18px}.none{font-size:14px;color:var(--muted,#77867c)}
    .score{font-size:12px;color:var(--muted,#77867c)}
    p{margin:6px 0 0;font-size:12px;line-height:1.6;color:#4e6355}
    b{color:#97701c;font-weight:600}
    .tone-low{border-left-color:#447045}.tone-low strong{color:#447045}
    .tone-moderate{border-left-color:#d29b2c}.tone-moderate strong{color:#97701c}
    .tone-high{border-left-color:#d0762f}.tone-high strong{color:#b56531}
    .tone-very_high{border-left-color:#ad4539;background:#fdf3f1}.tone-very_high strong{color:#ad4539}
    .tone-none{border-left-color:#c3ccc0}
  `]
})
export class FireRiskCard {
  private readonly api = inject(IncidentApi);
  readonly incident = input.required<FireIncident>();
  readonly risk = signal<FireRiskContext | null>(null);
  readonly failed = signal(false);
  readonly label = riskLabel;
  private request = 0;

  constructor() {
    effect(() => {
      const item = this.incident();
      untracked(() => void this.load(item.id));
    });
  }

  tone() { return this.risk()?.riskLevel?.toLowerCase() ?? 'none'; }

  private async load(id: number) {
    const mine = ++this.request;
    this.failed.set(false);
    try {
      const risk = await this.api.fireRisk(id);
      if (mine === this.request) this.risk.set(risk);
    } catch {
      if (mine === this.request) { this.risk.set(null); this.failed.set(true); }
    }
  }
}
