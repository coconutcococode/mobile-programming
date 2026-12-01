import { HttpService } from '@nestjs/axios';
import { HttpStatus, Injectable } from '@nestjs/common';
import { isAxiosError } from 'axios';
import { firstValueFrom } from 'rxjs';
import { ApiHttpException } from '../common/http/api-exception.filter';
import type { SubwayReference } from './transit-reference.service';
import type { ArrivalData, BusArrivalTarget } from './transit.dto';

const busUrl = 'http://ws.bus.go.kr/api/rest/arrive/getArrInfoByRoute';
const subwayUrl = 'http://swopenapi.seoul.go.kr/api/subway';
const maxSubwayAgeMs = 120_000;
const seoulOffsetMs = 9 * 60 * 60 * 1000;

type RecordData = Record<string, unknown>;
type RealtimePattern = Extract<SubwayReference, { status: 'MATCHED' }>;

function object(value: unknown): RecordData | undefined {
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? value as RecordData : undefined;
}

function digits(value: unknown): string | undefined {
  if (typeof value === 'number' && Number.isSafeInteger(value) && value >= 0) return String(value);
  return typeof value === 'string' && /^\d+$/.test(value.trim()) ? value.trim() : undefined;
}

function seconds(value: unknown): number | undefined {
  const raw = digits(value);
  if (raw === undefined) return undefined;
  const count = Number(raw);
  return count < 86_400 ? count : undefined;
}

function text(value: unknown): string | undefined {
  return typeof value === 'string' ? value.trim() || undefined : undefined;
}

function providerError(status = HttpStatus.BAD_GATEWAY, code = 'UPSTREAM_UNAVAILABLE') {
  return new ApiHttpException(status, { code, message: '실시간 정보를 불러올 수 없습니다.' });
}

function serviceKey(name: 'SEOUL_BUS_SERVICE_KEY' | 'SEOUL_SUBWAY_API_KEY'): string {
  const value = process.env[name]?.trim();
  if (!value) throw providerError(HttpStatus.SERVICE_UNAVAILABLE, 'SERVICE_UNAVAILABLE');
  return value;
}

function realtimeResult(source: 'SEOUL_BUS' | 'SEOUL_SUBWAY', baseTime: number | null, arrivals: number[]): ArrivalData {
  return {
    status: arrivals.length === 0 ? 'NO_ARRIVALS' : 'REALTIME',
    source,
    baseTime: baseTime === null ? null : new Date(baseTime).toISOString(),
    arrivals: arrivals.map((time) => new Date(time).toISOString()),
    retryAfterSeconds: 30,
  };
}

function parseSeoulTimestamp(value: unknown): number | undefined {
  const timestamp = text(value);
  if (!timestamp || !/^\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}:\d{2}(?:\.\d{1,3})?$/.test(timestamp)) return undefined;
  const local = timestamp.replace(' ', 'T');
  const date = Date.parse(local + '+09:00');
  if (!Number.isFinite(date) || new Date(date + seoulOffsetMs).toISOString().slice(0, 19) !== local.slice(0, 19)) return undefined;
  return date;
}

@Injectable()
export class SeoulArrivalsClient {
  constructor(private readonly http: HttpService) {}

  async bus({ stopId, routeId, stopSequence }: BusArrivalTarget): Promise<ArrivalData> {
    const data = await this.get(busUrl, {
      serviceKey: serviceKey('SEOUL_BUS_SERVICE_KEY'), resultType: 'json', stId: stopId, busRouteId: routeId, ord: stopSequence,
    });
    const receivedAt = Date.now();
    const reply = object(data.ServiceResult) ?? data;
    const header = object(reply.msgHeader);
    const code = digits(header?.headerCd);
    if (code === '4') return realtimeResult('SEOUL_BUS', receivedAt, []);
    if (code !== '0') throw providerError();

    const list = object(reply.msgBody)?.itemList;
    if (list == null && digits(header?.itemCount) === '0') return realtimeResult('SEOUL_BUS', receivedAt, []);
    if (!Array.isArray(list)) throw providerError();
    const arrivals: number[] = [];
    for (const value of list) {
      const row = object(value);
      if (!row) throw providerError();
      const returnedRoute = digits(row.busRouteId ?? row.rtId);
      const returnedStop = digits(row.stId);
      const returnedSequence = digits(row.staOrd);
      if ((returnedRoute && returnedRoute !== routeId) || (returnedStop && returnedStop !== stopId) ||
          (returnedSequence && Number(returnedSequence) !== stopSequence)) throw providerError();

      for (const index of [1, 2]) {
        const delay = seconds(row[`exps${index}`]);
        const message = text(row[`arrmsg${index}`]);
        // An untracked vehicle is reported with a placeholder zero instead of an ETA.
        if (delay !== undefined && (delay > 0 || (message && /^(?:곧\s*도착|도착(?:예정)?)(?:\s|$)/.test(message)))) {
          arrivals.push(receivedAt + delay * 1000);
        }
      }
    }
    return realtimeResult('SEOUL_BUS', receivedAt, arrivals.sort((a, b) => a - b).slice(0, 2));
  }

  async subway(lineId: string, pattern: RealtimePattern): Promise<ArrivalData> {
    const key = encodeURIComponent(serviceKey('SEOUL_SUBWAY_API_KEY'));
    const station = encodeURIComponent(pattern.stationName);
    const data = await this.get(`${subwayUrl}/${key}/json/realtimeStationArrival/0/100/${station}`);
    const now = Date.now();
    const code = object(data.errorMessage)?.code ?? data.code;
    if (code === 'INFO-200') return realtimeResult('SEOUL_SUBWAY', null, []);
    if (code !== 'INFO-000' || !Array.isArray(data.realtimeArrivalList)) throw providerError();

    const byTrain = new Map<string, { generatedAt: number; arrival: number }>();
    for (const value of data.realtimeArrivalList) {
      const row = object(value);
      if (!row) throw providerError();
      if (digits(row.subwayId) !== lineId || digits(row.statnId) !== pattern.stationId ||
          text(row.updnLine) !== pattern.direction || text(row.btrainSttus) !== pattern.serviceKind) continue;
      if (pattern.terminalId && digits(row.bstatnId) !== pattern.terminalId) continue;
      if (!pattern.terminalId && pattern.terminalName && text(row.bstatnNm) !== pattern.terminalName) continue;

      const stopStatus = digits(row.arvlCd);
      if (stopStatus === '2') continue;
      const generatedAt = parseSeoulTimestamp(row.recptnDt);
      const delay = seconds(row.barvlDt);
      if (generatedAt === undefined || delay === undefined) throw providerError();
      if (generatedAt > now || now - generatedAt > maxSubwayAgeMs ||
          (delay === 0 && stopStatus !== '0' && stopStatus !== '1')) continue;

      // An arriving or stopped train is present as of this response.
      const arrival = delay === 0 ? now : generatedAt + delay * 1000;
      const train = digits(row.btrainNo) ?? `${generatedAt}:${delay}`;
      const previous = byTrain.get(train);
      if (!previous || previous.generatedAt < generatedAt) byTrain.set(train, { generatedAt, arrival });
    }
    const trains = [...byTrain.values()].filter(({ arrival }) => arrival >= now)
      .sort((a, b) => a.arrival - b.arrival).slice(0, 2);
    const baseTime = trains.length ? Math.min(...trains.map((train) => train.generatedAt)) : null;
    return realtimeResult('SEOUL_SUBWAY', baseTime, trains.map((train) => train.arrival));
  }

  private async get(url: string, params?: Record<string, string | number>): Promise<RecordData> {
    let data: unknown;
    try {
      const response = await firstValueFrom(this.http.get<unknown>(url, {
        params, responseType: 'json',
        headers: { Accept: 'application/json' },
      }));
      data = response.data;
    } catch (error) {
      if (isAxiosError(error)) {
        if (error.response?.status === 429) throw providerError(HttpStatus.SERVICE_UNAVAILABLE, 'UPSTREAM_QUOTA_EXCEEDED');
        if (error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT') {
          throw providerError(HttpStatus.GATEWAY_TIMEOUT, 'UPSTREAM_TIMEOUT');
        }
      }
      throw providerError();
    }

    const reply = object(data);
    if (!reply) throw providerError();
    return reply;
  }
}
