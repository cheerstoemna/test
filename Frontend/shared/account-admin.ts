import { Component, OnInit, inject, output, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { AuthSession, AuthUser, NewAccount, ROLE_LABELS, UserRole } from './auth-session';

/** For administrators: list accounts, create officer accounts, change roles. */
@Component({
  selector: 'app-account-admin', standalone: true, imports: [CommonModule, FormsModule],
  template: `
  <section class="accounts" aria-labelledby="accounts-title">
    <header><div><h2 id="accounts-title">Accounts</h2><p class="muted">Anyone can sign up as a reporter. Create officer accounts here.</p></div>
      <button type="button" class="ghost" (click)="closed.emit()">Close</button></header>
    @if(error()){<p class="form-error" role="alert">{{error()}}</p>}
    @if(notice()){<p class="ok" role="status">{{notice()}}</p>}
    <form #f="ngForm" (ngSubmit)="create(f)" class="create">
      <input name="name" required maxlength="100" placeholder="Full name" [(ngModel)]="draft.name" [disabled]="busy()">
      <input name="email" type="email" required email maxlength="254" placeholder="Email" autocomplete="off" [(ngModel)]="draft.email" [disabled]="busy()">
      <input name="password" type="password" required minlength="8" maxlength="72" placeholder="Temporary password (8+)" autocomplete="new-password" [(ngModel)]="draft.password" [disabled]="busy()">
      <select name="role" [(ngModel)]="draft.role" [disabled]="busy()">@for(r of roles; track r){<option [ngValue]="r">{{label[r]}}</option>}</select>
      <button class="primary" type="submit" [disabled]="f.invalid || busy()">Create account</button>
    </form>
    <table>
      <thead><tr><th>Name</th><th>Email</th><th>Role</th><th>Since</th></tr></thead>
      <tbody>
        @for(u of users(); track u.id){
          <tr><td>{{u.name}}@if(u.id === auth.user()?.id){ <small>(you)</small>}</td><td>{{u.email}}</td>
            <td><select [ngModel]="u.role" (ngModelChange)="changeRole(u, $event)" [disabled]="busy()" [attr.aria-label]="'Role of ' + u.name">
              @for(r of roles; track r){<option [ngValue]="r">{{label[r]}}</option>}</select></td>
            <td>{{u.createdAt | date:'mediumDate'}}</td></tr>
        } @empty { <tr><td colspan="4" class="muted">{{busy() ? 'Loading…' : 'No accounts.'}}</td></tr> }
      </tbody>
    </table>
    <p class="muted">A new role applies the next time that person signs in.</p>
  </section>`,
  styles: [`
  .accounts{border:1px solid #dfe6de;border-radius:12px;padding:20px;margin:16px 0;background:#fff}
  header{display:flex;justify-content:space-between;align-items:flex-start;gap:12px}
  h2{margin:0;font-size:18px}.muted{font-size:12px;color:#77867c}
  .create{display:grid;grid-template-columns:1.2fr 1.4fr 1.3fr .9fr auto;gap:8px;margin:14px 0}
  input,select{border:1px solid #c3d0bf;border-radius:7px;padding:9px 10px;font-size:13px;background:#fff}
  .primary{border:0;background:#214e36;color:#fff;border-radius:7px;padding:9px 13px;font-size:12px;font-weight:650;cursor:pointer}
  .primary:disabled{opacity:.55;cursor:not-allowed}
  .ghost{border:1px solid #c3d0bf;background:#fff;color:#214e36;border-radius:7px;font-size:12px;font-weight:600;padding:8px 12px;cursor:pointer}
  table{width:100%;border-collapse:collapse;font-size:13px}th{text-align:left;font-size:11px;color:#77867c;font-weight:650;padding:8px 6px;border-bottom:1px solid #dfe6de}
  td{padding:8px 6px;border-bottom:1px solid #eef2ec}
  .form-error{background:#fff1eb;border:1px solid #f1d3c5;padding:10px 13px;color:#a34d2c;font-size:12px;border-radius:7px}
  .ok{background:#e8f1e6;color:#447045;padding:10px 13px;font-size:12px;border-radius:7px}
  @media(max-width:820px){.create{grid-template-columns:1fr}}`]
})
export class AccountAdmin implements OnInit {
  readonly auth = inject(AuthSession);
  readonly closed = output<void>();
  readonly users = signal<AuthUser[]>([]);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly notice = signal('');
  readonly roles: UserRole[] = ['REPORTER', 'OFFICER', 'ADMIN'];
  readonly label = ROLE_LABELS;
  draft: NewAccount = { name: '', email: '', password: '', role: 'OFFICER' };

  ngOnInit() { void this.load(); }

  async load() {
    this.busy.set(true); this.error.set('');
    try { this.users.set(await this.auth.users()); }
    catch (e) { this.error.set(this.message(e)); }
    finally { this.busy.set(false); }
  }
  async create(form: { resetForm: (value?: unknown) => void }) {
    this.busy.set(true); this.error.set(''); this.notice.set('');
    try {
      const created = await this.auth.createUser(this.draft);
      this.notice.set(`${created.name} can now sign in as ${this.label[created.role].toLowerCase()}. Give them the temporary password privately.`);
      this.draft = { name: '', email: '', password: '', role: 'OFFICER' };
      form.resetForm(this.draft);
      this.users.set(await this.auth.users());
    } catch (e) { this.error.set(this.message(e)); }
    finally { this.busy.set(false); }
  }
  async changeRole(user: AuthUser, role: UserRole) {
    if (role === user.role) return;
    this.busy.set(true); this.error.set(''); this.notice.set('');
    try {
      const updated = await this.auth.changeRole(user.id, role);
      this.users.update(list => list.map(u => u.id === updated.id ? updated : u));
      this.notice.set(`${updated.name} is now ${this.label[updated.role].toLowerCase()} (from their next sign-in).`);
    } catch (e) {
      this.error.set(this.message(e));
      this.users.update(list => list.map(u => u.id === user.id ? { ...user } : u)); // put the select back
    } finally { this.busy.set(false); }
  }
  private message(e: unknown) { return e instanceof Error ? e.message : 'Something went wrong. Please try again.'; }
}
