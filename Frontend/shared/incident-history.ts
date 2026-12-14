import { Component, effect, inject, input, signal, untracked } from '@angular/core';
import { CommonModule } from '@angular/common';
import { IncidentApi } from './incident-api';
import { EVENT_LABELS, FireIncident, IncidentEvent } from './incident-model';
import { ROLE_LABELS, UserRole } from './auth-session';

/** Timeline of one incident: who reported, edited, verified or closed it, added photos or assessments, and when. */
@Component({
  selector: 'app-incident-history', standalone: true, imports: [CommonModule],
  template: `
    <section class="history">
      <header><h3>History</h3><button type="button" class="refresh" (click)="reload()" [disabled]="loading()" aria-label="Refresh the history">↻ Refresh</button></header>
      @if(error()){<p class="error" role="alert">{{error()}}</p>}
      @if(events().length){
        @if(events()[0].type !== 'REPORTED'){<p class="note">Earlier changes were made before the history was recorded.</p>}
        <ol>
          @for(event of events(); track event.id){
            <li [class]="'tone-' + tone(event.type)">
              <span class="dot" aria-hidden="true"></span>
              <div>
                <strong>{{labels[event.type] || event.type}}</strong>
                <span class="who">by {{event.actorName || 'Unknown user'}}@if(role(event.actorRole); as r){ · {{r}}}</span>
                <time [attr.datetime]="event.occurredAt">{{event.occurredAt | date:'d MMM y, HH:mm'}}</time>
                @if(event.details){<p>{{event.details}}</p>}
              </div>
            </li>
          }
        </ol>
      } @else if(!loading() && !error()){
        <p class="note">No history yet: this incident was reported before the history was recorded.</p>
      }
    </section>`,
  styles: [`
    .history{border-top:1px solid var(--line,#dfe6de);margin-top:25px;padding-top:22px}
    header{display:flex;justify-content:space-between;align-items:center;margin-bottom:14px}
    h3{font-size:16px;margin:0}
    .refresh{border:0;background:none;color:var(--leaf,#214e36);font-size:12px;cursor:pointer;padding:4px 0}
    .refresh:disabled{opacity:.5;cursor:default}
    ol{list-style:none;margin:0;padding:0}
    li{display:flex;gap:12px;position:relative;padding-bottom:16px}
    li:not(:last-child)::before{content:'';position:absolute;left:5px;top:16px;bottom:0;width:2px;background:var(--line,#dfe6de)}
    .dot{width:12px;height:12px;border-radius:50%;margin-top:4px;flex-shrink:0;background:#9aa992}
    .tone-report .dot{background:#d29b2c}.tone-verify .dot{background:#416589}.tone-close .dot{background:#447045}
    .tone-photo .dot{background:#c0703a}.tone-assessment .dot{background:#6d874d}.tone-delete .dot{background:#ad4539}
    strong{font-size:13px;display:block}
    .who,time{font-size:11px;color:var(--muted,#77867c)}
    time{display:block;margin-top:2px}
    p{margin:5px 0 0;font-size:12px;line-height:1.6;color:#4e6355;overflow-wrap:anywhere}
    .note{font-size:12px;color:var(--muted,#77867c);background:#f6f8f2;border-radius:8px;padding:10px 12px;margin:0 0 12px}
    .error{color:#a34d2c;font-size:12px;margin:0 0 10px}
  `]
})
export class IncidentHistory {
  private readonly api = inject(IncidentApi);
  /** The incident shown. A new object (after a refresh of the list) reloads the history. */
  readonly incident = input.required<FireIncident>();
  /** Anything that changes when the incident's assessments change, so the history reloads with them. */
  readonly key = input<unknown>(null);
  readonly events = signal<IncidentEvent[]>([]);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly labels = EVENT_LABELS;
  private request = 0;

  constructor() {
    effect(() => { this.incident(); this.key(); untracked(() => void this.reload()); });
  }

  async reload() {
    const id = this.incident().id, mine = ++this.request;
    this.loading.set(true); this.error.set('');
    try {
      const events = await this.api.history(id);
      if (mine === this.request) this.events.set(events);
    } catch {
      if (mine === this.request) this.error.set('The history could not be loaded.');
    } finally {
      if (mine === this.request) this.loading.set(false);
    }
  }

  role(role: string) { return role === 'SERVICE' ? '' : ROLE_LABELS[role as UserRole] ?? role; }

  tone(type: IncidentEvent['type']) {
    switch (type) {
      case 'REPORTED': return 'report';
      case 'VERIFIED': return 'verify';
      case 'CLOSED': return 'close';
      case 'PHOTO_ADDED': case 'PHOTO_REANALYZED': return 'photo';
      case 'ASSESSMENT_ADDED': case 'ASSESSMENT_EDITED': return 'assessment';
      case 'ASSESSMENT_DELETED': return 'delete';
      default: return 'edit';
    }
  }
}
