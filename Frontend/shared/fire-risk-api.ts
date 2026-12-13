import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, firstValueFrom, timeout } from 'rxjs';
import { GatewayApi } from './api';
import { gatewayUrl } from './gateway-url';
import {
  CalculatedRisk, RiskAssessment, RiskAssessmentRequest, RiskThreshold, RiskThresholdRequest,
  WeatherRecord, WeatherRecordRequest
} from './fire-risk-model';

export class FireRiskError extends Error {
  constructor(readonly status: number, message: string) { super(message); }
}

/** Fire Risk CRUD requests go through the API gateway, never to the service port directly. */
@Injectable({ providedIn: 'root' })
export class FireRiskApi {
  private readonly http = inject(HttpClient);
  private readonly gateway = inject(GatewayApi);

  private url(path: string) { return gatewayUrl(this.gateway.base(), 'fire-risk', path); }

  private async call<T>(request: Observable<T>): Promise<T> {
    try {
      return await firstValueFrom(request.pipe(timeout(15000)));
    } catch (error) {
      if (error instanceof HttpErrorResponse) {
        const detail = error.error?.detail ?? error.error?.message ?? error.error?.title;
        const message = typeof detail === 'string' ? detail : this.statusMessage(error.status);
        throw new FireRiskError(error.status, message);
      }
      throw new FireRiskError(0, 'The request timed out. Check the gateway and Fire Risk service.');
    }
  }

  assessments() { return this.call(this.http.get<RiskAssessment[]>(this.url('/risk-assessments'))); }
  createAssessment(body: RiskAssessmentRequest) { return this.call(this.http.post<RiskAssessment>(this.url('/risk-assessments'), body)); }
  calculate(weatherRecordId: number) { return this.call(this.http.post<CalculatedRisk>(this.url('/risk-assessments/calculate'), { weatherRecordId })); }
  updateAssessment(id: number, body: RiskAssessmentRequest) { return this.call(this.http.put<RiskAssessment>(this.url(`/risk-assessments/${id}`), body)); }
  deleteAssessment(id: number) { return this.call(this.http.delete<void>(this.url(`/risk-assessments/${id}`))); }

  weatherRecords() { return this.call(this.http.get<WeatherRecord[]>(this.url('/weather-records'))); }
  createWeatherRecord(body: WeatherRecordRequest) { return this.call(this.http.post<WeatherRecord>(this.url('/weather-records'), body)); }
  updateWeatherRecord(id: number, body: WeatherRecordRequest) { return this.call(this.http.put<WeatherRecord>(this.url(`/weather-records/${id}`), body)); }
  deleteWeatherRecord(id: number) { return this.call(this.http.delete<void>(this.url(`/weather-records/${id}`))); }

  thresholds() { return this.call(this.http.get<RiskThreshold[]>(this.url('/risk-thresholds'))); }
  createThreshold(body: RiskThresholdRequest) { return this.call(this.http.post<RiskThreshold>(this.url('/risk-thresholds'), body)); }
  updateThreshold(id: number, body: RiskThresholdRequest) { return this.call(this.http.put<RiskThreshold>(this.url(`/risk-thresholds/${id}`), body)); }
  deleteThreshold(id: number) { return this.call(this.http.delete<void>(this.url(`/risk-thresholds/${id}`))); }

  private statusMessage(status: number) {
    if (status === 0) return 'Gateway unreachable. Check its address and allowed client origin.';
    if (status === 400) return 'The request was rejected. Choose a forest zone and check every field.';
    if (status === 404) return 'The Fire Risk endpoint or the selected record was not found.';
    if (status === 409) return 'A threshold already exists for this risk level.';
    if (status === 503) return 'No Fire Risk instance is available. Check that the service is registered in Eureka.';
    return `Fire Risk request failed (HTTP ${status}).`;
  }
}
