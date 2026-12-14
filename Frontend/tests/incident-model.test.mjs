import test from 'node:test';
import assert from 'node:assert/strict';
import { assessmentValidation, filterIncidents, incidentProblem, incidentValidation, nextStatus } from '../shared/incident-model.ts';

test('incident forms accept Tunisian locations and reject invalid dates, zones, and locations', () => {
  const valid = { forestZoneId: 1, fireDate: '2026-11-30', latitude: 36.8, longitude: 8.7 };
  assert.equal(incidentValidation(valid, '2026-11-30'), '');
  assert.equal(incidentValidation({ ...valid, latitude: 33.8, longitude: 10.9 }, '2026-11-30'), ''); // Djerba
  for (const patch of [{ latitude: null }, { latitude: 91 }, { longitude: -181 }, { latitude: 0, longitude: 0 },
    { latitude: 90, longitude: 180 }, { latitude: 48.86, longitude: 2.35 }, { latitude: 10, longitude: -5 }, { forestZoneId: 0 },
    { forestZoneId: 1.2 }, { fireDate: '2026-12-01' }, { fireDate: '2026-02-30' }]) {
    assert.notEqual(incidentValidation({ ...valid, ...patch }, '2026-11-30'), '');
  }
});
test('assessments require an incident and nonnegative area, preserving zero area', () => {
  const valid = { incidentId: 1, burnedAreaHa: 0, severity: 'LOW', notes: '' };
  assert.equal(assessmentValidation(valid), '');
  for (const patch of [{ incidentId: null }, { burnedAreaHa: -1 }, { burnedAreaHa: null }, { severity: ' ' }, { notes: 'a'.repeat(4001) }]) {
    assert.notEqual(assessmentValidation({ ...valid, ...patch }), '');
  }
});
test('UI status actions follow the backend workflow without reopening or skipping verification', () => {
  assert.equal(nextStatus('REPORTED'), 'VERIFIED');
  assert.equal(nextStatus('VERIFIED'), 'CLOSED');
  assert.equal(nextStatus('CLOSED'), null);
});
test('incident search combines status, date range, and zone without changing source records', () => {
  const records = [
    { id: 1, forestZoneId: 12, fireDate: '2026-11-01', status: 'REPORTED' },
    { id: 2, forestZoneId: 12, fireDate: '2026-11-20', status: 'VERIFIED' },
    { id: 3, forestZoneId: 8, fireDate: '2026-11-25', status: 'VERIFIED' }
  ];
  assert.deepEqual(filterIncidents(records, { query: '12', status: 'VERIFIED', from: '2026-11-10', to: '2026-11-30', sort: 'newest' }).map(item => item.id), [2]);
  assert.deepEqual(filterIncidents(records, { query: '', status: '', from: '', to: '', sort: 'newest' }).map(item => item.id), [3, 2, 1]);
  assert.deepEqual(records.map(item => item.id), [1, 2, 3]);
});
test('backend conflict and validation details remain readable to the user', () => {
  assert.equal(incidentProblem(409, { detail: 'Cannot delete an incident with damage assessments' }), 'Cannot delete an incident with damage assessments');
  assert.equal(incidentProblem(400, { errors: { latitude: 'Invalid latitude' } }), 'Invalid latitude');
  assert.match(incidentProblem(503, null), /incident service is unavailable/);
});
test('photo capture time comes from the camera file and never lies in the future', async () => {
  const { captureTime } = await import('../shared/incident-model.ts');
  const now = Date.parse('2026-12-13T14:00:00Z');
  assert.equal(captureTime(Date.parse('2026-12-13T13:58:00Z'), now), '2026-12-13T13:58:00.000Z');
  assert.equal(captureTime(Date.parse('2026-12-13T15:00:00Z'), now), '2026-12-13T14:00:00.000Z');
  assert.equal(captureTime(0, now), '2026-12-13T14:00:00.000Z');
});
test('photos must be JPEG, PNG or WEBP up to 10 MB', async () => {
  const { photoValidation } = await import('../shared/incident-model.ts');
  assert.equal(photoValidation({ type: 'image/jpeg', size: 1000 }), '');
  for (const file of [null, { type: 'image/gif', size: 10 }, { type: 'image/png', size: 0 }, { type: 'image/webp', size: 11 * 1024 * 1024 }]) {
    assert.notEqual(photoValidation(file), '');
  }
});
test('photo verdict shows what the model saw and asks for review when unsure', async () => {
  const { photoVerdict } = await import('../shared/incident-model.ts');
  const base = { status: 'DONE', label: 'FIRE', confidence: 0.95, modelVersion: 'v1', analyzedAt: null, error: null };
  assert.deepEqual(photoVerdict({ analysis: { ...base, review: 'FIRE_LIKELY' } }), { text: 'Fire seen · 95%', tone: 'good' });
  assert.equal(photoVerdict({ analysis: { ...base, label: 'NO_FIRE', confidence: 0.8, review: 'NEEDS_REVIEW' } }).tone, 'warn');
  assert.equal(photoVerdict({ analysis: { ...base, status: 'PENDING', review: 'PENDING' } }).text, 'Analysis pending');
});
test('webcam refusals get a message the user can act on', async () => {
  const { webcamProblem } = await import('../shared/incident-model.ts');
  assert.match(webcamProblem('NotAllowedError'), /refused/);
  assert.match(webcamProblem('NotFoundError'), /No camera/);
  assert.match(webcamProblem('NoMediaDevices'), /localhost or https/);
  assert.notEqual(webcamProblem('Weird'), '');
});

test('officers can sort incidents by the fire risk of their zone; unknown risk goes last, newest first', async () => {
  const { filterIncidents: filter, riskLabel } = await import('../shared/incident-model.ts');
  const incident = (id, forestZoneId, fireDate) => ({ id, forestZoneId, fireDate, latitude: 36.8, longitude: 8.7, status: 'REPORTED' });
  const risk = (forestZoneId, riskLevel) => ({ forestZoneId, status: 'AVAILABLE', riskLevel, riskScore: 50, assessedAt: '2026-11-01T00:00:00Z', assessmentId: 1, message: null });
  const items = [incident(1, 1, '2026-11-01'), incident(2, 2, '2026-11-02'), incident(3, 3, '2026-11-03'), incident(4, 2, '2026-11-04')];
  const risks = { 1: risk(1, 'LOW'), 2: risk(2, 'VERY_HIGH') };
  const all = { query: '', status: '', from: '', to: '' };
  assert.deepEqual(filter(items, { ...all, sort: 'risk' }, risks).map(i => i.id), [4, 2, 1, 3]);
  assert.deepEqual(filter(items, { ...all, sort: 'risk' }).map(i => i.id), [4, 3, 2, 1]);
  assert.equal(riskLabel('VERY_HIGH'), 'Very high');
  assert.equal(riskLabel('MODERATE'), 'Moderate');
});
