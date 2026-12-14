import { Injectable, computed, inject, signal } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { firstValueFrom, timeout, tap } from 'rxjs';
import { GatewayApi } from './api';
import { gatewayUrl } from './gateway-url';
import { incidentProblem } from './incident-model';

export type UserRole = 'REPORTER' | 'OFFICER' | 'ADMIN';
export interface AuthUser { id: number; name: string; email: string; role: UserRole; createdAt?: string; }
export interface NewAccount { name: string; email: string; password: string; role: UserRole; }
interface StoredSession { token: string; expiresAt: string; user: AuthUser; }

const STORAGE_KEY = 'reverde.session';
/** Gateway routes that need (or accept) the login token. Other modules' routes never receive it. */
const TOKEN_PATHS = /^\/(incidents|auth)\//;

export const ROLE_LABELS: Record<UserRole, string> = { REPORTER: 'Reporter', OFFICER: 'Officer', ADMIN: 'Administrator' };

/** True when the session exists and has not expired yet. */
export function sessionValid(value: unknown, now = Date.now()): value is StoredSession {
  if (!value || typeof value !== 'object') return false;
  const s = value as Partial<StoredSession>;
  const expires = Date.parse(String(s.expiresAt));
  return typeof s.token === 'string' && s.token.split('.').length === 3 && Number.isFinite(expires) && expires > now
    && !!s.user && typeof s.user.id === 'number' && ['REPORTER', 'OFFICER', 'ADMIN'].includes(String(s.user.role));
}

/** Who is logged in (stored on this device until it expires or they sign out) and the calls to auth-service. */
@Injectable({ providedIn: 'root' })
export class AuthSession {
  private readonly http = inject(HttpClient);
  private readonly gateway = inject(GatewayApi);
  private readonly session = signal<StoredSession | null>(this.restore());
  private expiryTimer?: ReturnType<typeof setTimeout>;

  readonly user = computed(() => this.session()?.user ?? null);
  readonly token = computed(() => this.session()?.token ?? null);
  /** Officers and admins review reports: verify, close, delete, damage assessments, re-analysis. */
  readonly canReview = computed(() => this.user()?.role === 'OFFICER' || this.user()?.role === 'ADMIN');
  readonly isAdmin = computed(() => this.user()?.role === 'ADMIN');
  /** Set when the session ended on its own (expired or refused by the gateway), to explain the login screen. */
  readonly endedReason = signal('');

  constructor() { this.scheduleExpiry(); }

  async login(email: string, password: string) {
    this.save(await this.call<StoredSession>(this.http.post<StoredSession>(this.url('/login'), { email: email.trim(), password })));
  }
  async register(name: string, email: string, password: string) {
    this.save(await this.call<StoredSession>(this.http.post<StoredSession>(this.url('/register'), { name: name.trim(), email: email.trim(), password })));
  }
  logout(reason = '') {
    this.endedReason.set(reason);
    this.session.set(null);
    clearTimeout(this.expiryTimer);
    try { localStorage.removeItem(STORAGE_KEY); } catch { /* storage unavailable */ }
  }

  // ---------------------------------------------------------------- accounts (ADMIN)
  users() { return this.call<AuthUser[]>(this.http.get<AuthUser[]>(this.url('/users'))); }
  createUser(body: NewAccount) {
    return this.call<AuthUser>(this.http.post<AuthUser>(this.url('/users'), { ...body, name: body.name.trim(), email: body.email.trim() }));
  }
  changeRole(id: number, role: UserRole) { return this.call<AuthUser>(this.http.patch<AuthUser>(this.url(`/users/${id}/role`), { role })); }
  changePassword(currentPassword: string, newPassword: string) {
    return this.call<void>(this.http.put<void>(this.url('/me/password'), { currentPassword, newPassword }));
  }

  private url(path: string) { return gatewayUrl(this.gateway.base(), 'auth', path); }
  private async call<T>(request: import('rxjs').Observable<T>): Promise<T> {
    try { return await firstValueFrom(request.pipe(timeout(15000))); }
    catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 503) throw new Error('The login service is unavailable. Start auth-service and check its Eureka registration.');
      if (error instanceof HttpErrorResponse && error.status === 404) throw new Error('The login service was not found. Restart the API gateway (it needs the /auth route) and check the gateway address.');
      throw new Error(error instanceof HttpErrorResponse ? incidentProblem(error.status, error.error) : 'The request timed out. Please try again.');
    }
  }
  private save(value: StoredSession) {
    if (!sessionValid(value)) throw new Error('The login answer was not understood. Please try again.');
    this.endedReason.set('');
    this.session.set(value);
    try { localStorage.setItem(STORAGE_KEY, JSON.stringify(value)); } catch { /* storage unavailable: session lasts until reload */ }
    this.scheduleExpiry();
  }
  private restore(): StoredSession | null {
    try {
      const value = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? 'null');
      if (sessionValid(value)) return value;
      localStorage.removeItem(STORAGE_KEY);
    } catch { /* missing or corrupt */ }
    return null;
  }
  private scheduleExpiry() {
    clearTimeout(this.expiryTimer);
    const expires = Date.parse(this.session()?.expiresAt ?? '');
    if (!Number.isFinite(expires)) return;
    // setTimeout cannot wait longer than ~24.8 days; tokens last hours.
    this.expiryTimer = setTimeout(() => this.logout('Your session expired. Please sign in again.'), Math.min(Math.max(expires - Date.now(), 0), 2 ** 31 - 1));
  }
}

/** Adds the login token to incident and auth calls only, and signs out when the gateway refuses it. */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const session = inject(AuthSession);
  let path = '';
  try { path = new URL(request.url, globalThis.location?.origin ?? 'http://localhost').pathname; } catch { /* leave as is */ }
  if (!TOKEN_PATHS.test(path)) return next(request);
  const token = session.token();
  const sent = token ? request.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : request;
  return next(sent).pipe(tap({
    error: (error: unknown) => {
      if (token && error instanceof HttpErrorResponse && error.status === 401 && path.startsWith('/incidents/')) {
        session.logout('Your session expired. Please sign in again.');
      }
    }
  }));
};
