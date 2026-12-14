import { Component, ElementRef, OnDestroy, effect, inject, input, output, signal, untracked, viewChild } from '@angular/core';
import { CommonModule } from '@angular/common';
import { IncidentApi } from './incident-api';
import { AuthSession } from './auth-session';
import { IncidentPhoto, IncidentStatus, PhotoCapture, captureTime, photoValidation, photoVerdict, webcamProblem } from './incident-model';

type Position = { latitude: number | null; longitude: number | null };
/** A photo taken in the report form, kept in the browser until the incident exists. */
type Pending = { blob: Blob; name: string; url: string; capture: PhotoCapture };

/**
 * Photos of one incident, checked by analytics-service. Nobody can pick a file from the internet:
 * - mode "phone" (mobile app): the file input opens the rear camera (capture="environment");
 * - mode "webcam" (website): the computer's camera is shown live in the page and captured there.
 * The app sends when and where each photo was taken, so the backend can warn about old or far-away pictures.
 * Without an incidentId (the "report an incident" form) photos are kept in the browser; the form calls
 * uploadPending(id) once the incident is created.
 */
@Component({
  selector: 'app-incident-photos', standalone: true, imports: [CommonModule],
  template: `
  <div class="photos">
    <header><div><h3>{{draft() ? 'Photos of the fire' : 'Field photos'}}</h3><span class="muted">{{count()}} photo{{count() === 1 ? '' : 's'}} · {{draft() ? 'checked by Analytics after reporting' : 'checked by Analytics'}}</span></div>
      @if(status() !== 'CLOSED' && !cameraOpen()){
        @if(mode() === 'webcam'){
          <button type="button" class="take" (click)="openCamera()" [disabled]="uploading()">{{uploading() ? 'Sending & checking…' : draft() && pending().length ? '📷 Take another' : '📷 Open camera'}}</button>
        } @else {
          <label class="take" [class.busy]="uploading()">
            <input type="file" accept="image/jpeg,image/png,image/webp" capture="environment" (change)="take($event)" [disabled]="uploading()">
            {{uploading() ? 'Sending & checking…' : draft() && pending().length ? '📷 Take another' : '📷 Take photo'}}
          </label>
        }
      }
    </header>
    <p class="hint">{{mode() === 'webcam'
      ? 'Photos are taken live with this computer\\'s camera, at the fire. The time and your location are added so the photo can be trusted.'
      : 'Take the photo at the fire with the camera. The app adds the time and your location so the photo can be trusted.'}}
      @if(draft()){ The photos are sent and checked as soon as you report the incident.}</p>

    @if(cameraOpen()){
      <div class="camera">
        <video #video autoplay playsinline muted [hidden]="!!shot()"></video>
        @if(shot(); as s){<img class="preview" [src]="s.url" alt="Captured photo">}
        @if(starting()){<p class="muted" role="status">Starting the camera… allow access if the browser asks.</p>}
        <div class="camera-actions">
          <button type="button" class="ghost" (click)="closeCamera()" [disabled]="uploading()">Cancel</button>
          @if(shot()){
            <button type="button" class="ghost" (click)="retake()" [disabled]="uploading()">Retake</button>
            <button type="button" class="take" (click)="sendShot()" [disabled]="uploading()">{{uploading() ? 'Sending & checking…' : draft() ? 'Add photo' : 'Send photo'}}</button>
          } @else {
            <button type="button" class="take" (click)="capture()" [disabled]="starting()">● Capture</button>
          }
        </div>
      </div>
    }

    @if(error()){<p class="form-error" role="alert">{{error()}}</p>}
    @if(draft()){
      @for(p of pending(); track p.url; let i = $index){
        <article class="photo">
          <img [src]="p.url" [alt]="'Photo ' + (i + 1) + ' to send'">
          <div class="info">
            <div class="line"><strong>Photo {{i + 1}}</strong><span class="verdict">Checked after reporting</span></div>
            <small class="muted">{{p.capture.source === 'LIVE_CAMERA' ? 'Live camera' : 'Photo file'}} · taken {{p.capture.capturedAt | date:'shortTime'}}{{p.capture.latitude === null ? ' · no location' : ' · location saved'}}</small>
            <div class="row-actions">
              <button type="button" class="text-action danger" (click)="remove(p)" [disabled]="uploading()">Remove</button>
            </div>
          </div>
        </article>
      }
      @empty{<p class="empty-inline">No photo yet. A photo taken at the fire lets the report be checked faster.</p>}
    } @else {
    @if(loading() && !photos().length){<p class="muted" role="status">Loading photos…</p>}
    @for(photo of photos(); track photo.id){
      <article class="photo">
        @if(images()[photo.id]; as src){<a [href]="src" target="_blank" rel="noopener noreferrer"><img [src]="src" [alt]="'Photo ' + photo.id"></a>}
        @else {<div class="thumb" role="img" [attr.aria-label]="'Photo ' + photo.id + ' loading'"></div>}
        <div class="info">
          <div class="line"><strong>Photo #{{photo.id}}</strong><span class="verdict {{verdict(photo).tone}}">{{verdict(photo).text}}</span></div>
          <small class="muted">{{photo.source === 'LIVE_CAMERA' ? 'Live camera' : 'Photo file'}} · sent {{photo.uploadedAt | date:'short'}}@if(photo.camera?.model){ · {{photo.camera?.make}} {{photo.camera?.model}}}</small>
          @if(photo.warnings?.length){
            <ul class="warnings">@for(w of photo.warnings; track w.code){<li [title]="w.code">⚠ {{w.message}}</li>}</ul>
          } @else if(photo.analysis.status === 'DONE' && photo.warnings){<p class="ok">✓ Taken here, just before it was sent.</p>}
          @if(photo.analysis.status !== 'DONE' && auth.canReview()){
            <button type="button" class="text-action" (click)="reanalyze(photo)" [disabled]="uploading()">Analyse again</button>
          }
        </div>
      </article>
    }
    @empty{ @if(!loading()){<p class="empty-inline">No photo yet.</p>} }
    }
  </div>`,
  styles: [`
  .photos{border-top:1px solid #dfe6de;margin-top:25px;padding-top:22px}
  .photos>header{display:flex;justify-content:space-between;align-items:center;gap:12px;margin-bottom:8px}
  h3{font-size:16px;margin:0}.muted{font-size:12px;color:#77867c}.hint{font-size:12px;color:#77867c;margin:4px 0 14px;line-height:1.6}
  .take{border:1px solid #214e36;background:#214e36;color:#fff;border-radius:7px;font-size:12px;font-weight:600;padding:9px 13px;cursor:pointer;white-space:nowrap}
  .take:disabled,.ghost:disabled{opacity:.5;cursor:not-allowed}
  .take.busy{opacity:.6;cursor:progress}.take input{display:none}
  .ghost{border:1px solid #c3d0bf;background:#fff;color:#214e36;border-radius:7px;font-size:12px;font-weight:600;padding:9px 13px;cursor:pointer}
  .camera{border:1px solid #dfe6de;border-radius:10px;padding:10px;background:#10251b;margin-bottom:12px}
  .camera video,.camera .preview{width:100%;max-height:340px;object-fit:contain;border-radius:7px;background:#000;display:block}
  .camera .muted{color:#c9d8c4;margin:8px 2px 0}
  .camera-actions{display:flex;justify-content:flex-end;gap:8px;margin-top:10px}
  .photo{display:flex;gap:14px;border:1px solid #dfe6de;border-radius:9px;padding:12px;margin-top:10px}
  .photo img,.photo .thumb{width:96px;height:96px;object-fit:cover;border-radius:7px;background:#f4f7f0;display:block;flex:none}
  .info{flex:1;min-width:0;display:flex;flex-direction:column;gap:5px}
  .line{display:flex;justify-content:space-between;gap:8px;align-items:center;font-size:13px}
  .verdict{font-size:10px;font-weight:650;padding:4px 8px;border-radius:20px;background:#eef0f2;color:#5d6871;white-space:nowrap}
  .verdict.good{background:#e8f1e6;color:#447045}.verdict.warn{background:#fcf1da;color:#97701c}
  .warnings{margin:4px 0 0;padding:0;list-style:none;font-size:12px;color:#97701c;line-height:1.6}
  .ok{margin:4px 0 0;font-size:12px;color:#447045}
  .text-action{border:0;background:none;color:#214e36;padding:3px 0;font-size:12px;text-align:left;cursor:pointer;align-self:flex-start}
  .text-action.danger{color:#a34d2c}.row-actions{display:flex;flex-wrap:wrap;gap:4px 16px}
  .form-error{background:#fff1eb;border:1px solid #f1d3c5;padding:10px 13px;color:#a34d2c;font-size:12px;border-radius:7px}
  .empty-inline{padding:13px;background:#f6f8f2;border-radius:8px;font-size:12px;color:#77867c}
  @media(max-width:650px){.photo img,.photo .thumb{width:72px;height:72px}}`]
})
export class IncidentPhotos implements OnDestroy {
  private readonly api = inject(IncidentApi);
  readonly auth = inject(AuthSession);
  /** blob: URLs of the loaded photo files, by photo id. */
  readonly images = signal<Record<number, string>>({});
  /** null while the incident is being reported: photos are then kept until uploadPending(id). */
  readonly incidentId = input<number | null>(null);
  readonly status = input<IncidentStatus>('REPORTED');
  /** A photo was added or analysed again on a saved incident (its history changed). */
  readonly changed = output<void>();
  /** "phone" for the mobile app (rear camera), "webcam" for the website (live camera in the page). */
  readonly mode = input<'phone' | 'webcam'>('phone');
  readonly video = viewChild<ElementRef<HTMLVideoElement>>('video');
  readonly photos = signal<IncidentPhoto[]>([]);
  readonly loading = signal(false);
  readonly uploading = signal(false);
  readonly error = signal('');
  readonly cameraOpen = signal(false);
  readonly starting = signal(false);
  readonly shot = signal<{ blob: Blob; url: string; capture: PhotoCapture } | null>(null);
  readonly pending = signal<Pending[]>([]);
  readonly verdict = photoVerdict;
  draft() { return this.incidentId() === null; }
  count() { return this.draft() ? this.pending().length : this.photos().length; }
  private stream: MediaStream | null = null;
  private place: Promise<Position> | null = null;
  private version = 0;

  constructor() {
    effect(() => { const id = this.incidentId(); untracked(() => { this.closeCamera(); if (id === null) this.photos.set([]); else this.load(id); }); });
  }
  ngOnDestroy() { ++this.version; this.closeCamera(); this.pending().forEach(p => URL.revokeObjectURL(p.url)); this.clearImages(); }

  private clearImages() { Object.values(this.images()).forEach(url => URL.revokeObjectURL(url)); this.images.set({}); }
  private async loadImages(list: IncidentPhoto[]) {
    const version = this.version;
    for (const photo of list) {
      if (this.images()[photo.id]) continue;
      try {
        const blob = await this.api.photoBlob(photo.incidentId, photo.id);
        if (version !== this.version) return;
        const url = URL.createObjectURL(blob);
        this.images.update(all => ({ ...all, [photo.id]: url }));
      } catch { /* the card still shows the analysis; the picture stays a placeholder */ }
    }
  }

  async load(id: number) {
    const version = ++this.version;
    this.loading.set(true); this.error.set(''); this.photos.set([]); this.clearImages();
    try {
      const photos = await this.api.photos(id);
      if (version === this.version) { this.photos.set(photos); void this.loadImages(photos); }
    } catch (e) { if (version === this.version) this.error.set(this.message(e)); }
    finally { if (version === this.version) this.loading.set(false); }
  }

  // ---------------------------------------------------------------- phone: rear camera through the file input

  async take(event: Event) {
    const field = event.target as HTMLInputElement;
    const file = field.files?.[0] ?? null;
    field.value = '';
    const problem = photoValidation(file);
    if (problem || !file) { this.error.set(problem); return; }
    await this.send(file, file.name || 'photo.jpg',
      { capturedAt: captureTime(file.lastModified), ...(await this.position()), source: 'FILE' });
  }

  // ---------------------------------------------------------------- website: live webcam in the page

  async openCamera() {
    this.error.set('');
    const media = typeof navigator === 'undefined' ? undefined : navigator.mediaDevices;
    if (!media?.getUserMedia) { this.error.set(webcamProblem('NoMediaDevices')); return; }
    this.cameraOpen.set(true); this.starting.set(true);
    this.place = this.position(); // ask for the location now, so it is ready when the photo is taken
    try {
      this.stream = await media.getUserMedia({ video: { facingMode: 'environment', width: { ideal: 1280 }, height: { ideal: 720 } }, audio: false });
      if (!this.cameraOpen()) { this.stopStream(); return; }
      await this.attach();
    } catch (e) {
      this.closeCamera();
      this.error.set(webcamProblem(e instanceof Error ? e.name : ''));
    } finally { this.starting.set(false); }
  }

  async capture() {
    const video = this.video()?.nativeElement;
    if (!video || !video.videoWidth) { this.error.set('The camera is not ready yet. Wait a second and try again.'); return; }
    const capturedAt = new Date().toISOString();
    const canvas = document.createElement('canvas');
    canvas.width = video.videoWidth; canvas.height = video.videoHeight;
    canvas.getContext('2d')!.drawImage(video, 0, 0);
    const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/jpeg', 0.9));
    if (!blob) { this.error.set('Could not capture the photo. Try again.'); return; }
    const position = await (this.place ?? this.position());
    this.shot.set({ blob, url: URL.createObjectURL(blob), capture: { capturedAt, ...position, source: 'LIVE_CAMERA' } });
    this.stopStream();
  }

  async retake() {
    this.clearShot();
    this.starting.set(true);
    try {
      this.stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment', width: { ideal: 1280 }, height: { ideal: 720 } }, audio: false });
      this.place = this.position();
      await this.attach();
    } catch (e) { this.closeCamera(); this.error.set(webcamProblem(e instanceof Error ? e.name : '')); }
    finally { this.starting.set(false); }
  }

  async sendShot() {
    const shot = this.shot();
    if (!shot) return;
    if (await this.send(shot.blob, 'webcam.jpg', shot.capture)) this.closeCamera();
  }

  closeCamera() { this.stopStream(); this.clearShot(); this.cameraOpen.set(false); this.place = null; }

  private async attach() {
    // The <video> appears once cameraOpen is true; wait a tick for Angular to render it.
    for (let i = 0; i < 20 && !this.video(); i++) await new Promise(resolve => setTimeout(resolve, 25));
    const video = this.video()?.nativeElement;
    if (video && this.stream) { video.srcObject = this.stream; await video.play().catch(() => undefined); }
  }
  private stopStream() { this.stream?.getTracks().forEach(track => track.stop()); this.stream = null; }
  private clearShot() { const s = this.shot(); if (s) URL.revokeObjectURL(s.url); this.shot.set(null); }

  // ---------------------------------------------------------------- shared

  private async send(file: Blob, name: string, capture: PhotoCapture): Promise<boolean> {
    const id = this.incidentId();
    this.error.set('');
    if (id === null) { // reporting: keep it until the incident exists
      this.pending.update(list => [...list, { blob: file, name, url: URL.createObjectURL(file), capture }]);
      return true;
    }
    this.uploading.set(true);
    try {
      const photo = await this.api.uploadPhoto(id, file, name, capture);
      if (id === this.incidentId()) { this.photos.update(list => [...list, photo]); void this.loadImages([photo]); }
      this.changed.emit();
      return true;
    } catch (e) { this.error.set(this.message(e)); return false; }
    finally { this.uploading.set(false); }
  }

  /** Sends the photos taken while reporting to the new incident. Photos that fail stay in the list. */
  async uploadPending(incidentId: number): Promise<{ sent: number; failed: number }> {
    this.closeCamera();
    this.uploading.set(true); this.error.set('');
    const left: Pending[] = [];
    let sent = 0;
    for (const p of this.pending()) {
      try { await this.api.uploadPhoto(incidentId, p.blob, p.name, p.capture); sent++; URL.revokeObjectURL(p.url); }
      catch { left.push(p); }
    }
    this.pending.set(left); this.uploading.set(false);
    return { sent, failed: left.length };
  }
  remove(p: Pending) { URL.revokeObjectURL(p.url); this.pending.update(list => list.filter(item => item !== p)); }

  async reanalyze(photo: IncidentPhoto) {
    this.uploading.set(true); this.error.set('');
    try {
      const updated = await this.api.reanalyzePhoto(photo.incidentId, photo.id);
      this.photos.update(list => list.map(p => p.id === updated.id ? updated : p));
      this.changed.emit();
    } catch (e) { this.error.set(this.message(e)); }
    finally { this.uploading.set(false); }
  }

  /** The device's position; null if location is off or refused (the photo is still sent, with a warning). */
  private position(): Promise<Position> {
    const none = { latitude: null, longitude: null };
    if (typeof navigator === 'undefined' || !navigator.geolocation) return Promise.resolve(none);
    return new Promise(resolve => navigator.geolocation.getCurrentPosition(
      p => resolve({ latitude: p.coords.latitude, longitude: p.coords.longitude }),
      () => resolve(none), { enableHighAccuracy: true, timeout: 10000, maximumAge: 60000 }));
  }
  private message(e: unknown) { return e instanceof Error ? e.message : 'Something went wrong. Please try again.'; }
}
