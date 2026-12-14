import { Component, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthSession } from './auth-session';

/** Sign in, or create a reporter account. Officer accounts are created by an administrator. */
@Component({
  selector: 'app-login-panel', standalone: true, imports: [FormsModule],
  template: `
  <section class="login" aria-labelledby="login-title">
    <div class="eyebrow">{{eyebrow()}}</div>
    <h1 id="login-title">{{mode() === 'login' ? 'Sign in' : 'Create an account'}}</h1>
    <p class="muted">{{mode() === 'login'
      ? 'Sign in to report fires and follow your reports. Officers sign in to review them.'
      : 'Anyone can create an account to report a fire. Officer accounts are given by an administrator.'}}</p>
    @if(auth.endedReason() && mode() === 'login'){<p class="info" role="status">{{auth.endedReason()}}</p>}
    <form #f="ngForm" (ngSubmit)="submit()">
      @if(mode() === 'register'){
        <label>Full name<input name="name" required maxlength="100" autocomplete="name" [(ngModel)]="name" [disabled]="busy()"></label>
      }
      <label>Email<input name="email" type="email" required email maxlength="254" autocomplete="username" [(ngModel)]="email" [disabled]="busy()"></label>
      <label>Password
        <input name="password" type="password" required [minlength]="mode() === 'register' ? 8 : 1" maxlength="72"
               [attr.autocomplete]="mode() === 'login' ? 'current-password' : 'new-password'" [(ngModel)]="password" [disabled]="busy()">
        @if(mode() === 'register'){<small>At least 8 characters.</small>}
      </label>
      @if(error()){<p class="form-error" role="alert">{{error()}}</p>}
      <button class="primary" type="submit" [disabled]="f.invalid || busy()">{{busy() ? 'Please wait…' : mode() === 'login' ? 'Sign in' : 'Create account'}}</button>
    </form>
    <p class="switch">{{mode() === 'login' ? 'No account yet?' : 'Already have an account?'}}
      <button type="button" class="link" (click)="switchMode()" [disabled]="busy()">{{mode() === 'login' ? 'Create one' : 'Sign in'}}</button></p>
  </section>`,
  styles: [`
  .login{max-width:420px;margin:48px auto;padding:30px;border:1px solid #dfe6de;border-radius:14px;background:#fff;box-shadow:0 10px 30px rgba(16,37,27,.06)}
  .eyebrow{font-size:11px;letter-spacing:.12em;color:#77867c;font-weight:650}
  h1{font-size:26px;margin:8px 0 6px;color:#10251b}.muted{font-size:13px;color:#77867c;line-height:1.6;margin:0 0 18px}
  form{display:flex;flex-direction:column;gap:14px}
  label{display:flex;flex-direction:column;gap:6px;font-size:12px;font-weight:600;color:#33463a}
  input{border:1px solid #c3d0bf;border-radius:8px;padding:11px 12px;font-size:14px;font-weight:400}
  input:focus{outline:2px solid #214e36;outline-offset:1px}
  small{font-weight:400;color:#77867c}
  .primary{border:0;background:#214e36;color:#fff;border-radius:8px;padding:12px;font-size:14px;font-weight:650;cursor:pointer;margin-top:4px}
  .primary:disabled{opacity:.55;cursor:not-allowed}
  .form-error{background:#fff1eb;border:1px solid #f1d3c5;padding:10px 13px;color:#a34d2c;font-size:12px;border-radius:7px;margin:0}
  .info{background:#f3f6ee;border:1px solid #dfe6de;padding:10px 13px;color:#33463a;font-size:12px;border-radius:7px}
  .switch{font-size:13px;color:#77867c;margin:18px 0 0;text-align:center}
  .link{border:0;background:none;color:#214e36;font-weight:650;cursor:pointer;padding:0 0 0 4px;font-size:13px}`]
})
export class LoginPanel {
  readonly auth = inject(AuthSession);
  readonly eyebrow = input('FIRE INCIDENTS · REVERDE');
  readonly mode = signal<'login' | 'register'>('login');
  readonly busy = signal(false);
  readonly error = signal('');
  name = ''; email = ''; password = '';

  switchMode() { this.mode.update(m => m === 'login' ? 'register' : 'login'); this.error.set(''); this.password = ''; }

  async submit() {
    if (this.busy()) return;
    this.busy.set(true); this.error.set('');
    try {
      if (this.mode() === 'login') await this.auth.login(this.email, this.password);
      else await this.auth.register(this.name, this.email, this.password);
      this.password = '';
    } catch (e) { this.error.set(e instanceof Error ? e.message : 'Something went wrong. Please try again.'); }
    finally { this.busy.set(false); }
  }
}
