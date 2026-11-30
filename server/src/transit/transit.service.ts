import { Injectable, OnModuleDestroy } from '@nestjs/common';
import { SeoulArrivalsClient } from './seoul-arrivals.client';
import { TransitReferenceService } from './transit-reference.service';
import type { ArrivalData, ArrivalTarget, BusArrivalTarget, SubwayArrivalTarget } from './transit.dto';

const busCacheMs = 30_000;

function noMatch(status: 'UNSUPPORTED_AREA' | 'MATCH_FAILED'): ArrivalData {
  return { status, source: null, baseTime: null, arrivals: [], retryAfterSeconds: null };
}

@Injectable()
export class TransitService implements OnModuleDestroy {
  private readonly busCache = new Map<string, { value: ArrivalData; expiresAt: number; timer: NodeJS.Timeout }>();
  private readonly busRequests = new Map<string, Promise<ArrivalData>>();

  constructor(
    private readonly reference: TransitReferenceService,
    private readonly seoul: SeoulArrivalsClient,
  ) {}

  onModuleDestroy() {
    for (const entry of this.busCache.values()) clearTimeout(entry.timer);
    this.busCache.clear();
  }

  arrivals(target: ArrivalTarget): Promise<ArrivalData> {
    return target.mode === 'BUS' ? this.bus(target) : this.subway(target);
  }

  private bus(target: BusArrivalTarget): Promise<ArrivalData> {
    const key = JSON.stringify([target.routeId, target.stopId, target.stopSequence]);
    const cached = this.busCache.get(key);
    if (cached && cached.expiresAt > Date.now()) return Promise.resolve(cached.value);
    const pending = this.busRequests.get(key);
    if (pending) return pending;

    const request = this.fetchBus(key, target).finally(() => this.busRequests.delete(key));
    this.busRequests.set(key, request);
    return request;
  }

  private async fetchBus(key: string, target: BusArrivalTarget): Promise<ArrivalData> {
    if (!await this.reference.bus(target)) return noMatch('MATCH_FAILED');
    const value = await this.seoul.bus(target);
    const oldEntry = this.busCache.get(key);
    if (oldEntry) clearTimeout(oldEntry.timer);
    const timer = setTimeout(() => this.busCache.delete(key), busCacheMs);
    timer.unref();
    this.busCache.set(key, { value, expiresAt: Date.now() + busCacheMs, timer });
    return value;
  }

  private async subway(target: SubwayArrivalTarget): Promise<ArrivalData> {
    const reference = await this.reference.subway(target);
    if (reference.status !== 'MATCHED') return noMatch(reference.status);
    return this.seoul.subway(target.lineId, reference);
  }
}
