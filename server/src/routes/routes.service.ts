import { Injectable } from '@nestjs/common';
import { mapKakaoRoutes } from './kakao-route-mapper';
import { KakaoRoutesClient } from './kakao-routes.client';
import { distanceBetween } from './route-request';
import { maxCandidates, maxSegments, maxTransfers } from './route.dto';
import type { RouteMode, RouteSearchData, RouteSearchRequest } from './route.dto';
import { RouteMatcherService } from './route-matcher.service';

@Injectable()
export class RoutesService {
  constructor(private readonly kakao: KakaoRoutesClient, private readonly matcher: RouteMatcherService) {}

  async search(request: RouteSearchRequest): Promise<RouteSearchData> {
    const distance = distanceBetween(request.origin, request.destination.location);
    const mode: RouteMode = distance <= 700 ? 'WALK_ONLY' : 'TRANSIT';
    const searchedAt = Date.now();
    const data = await this.kakao.search(mode, request, distance);
    const mapped = mapKakaoRoutes(mode, data, request, distance);
    const selected = mapped.candidates
      .filter(({ transferCount, stepCount }) => transferCount <= maxTransfers && stepCount <= maxSegments)
      .sort((left, right) => left.totalSeconds - right.totalSeconds)
      .slice(0, mode === 'WALK_ONLY' ? 1 : maxCandidates);
    const segments = await this.matcher.match(selected);

    return {
      mode, searchedAt: new Date(searchedAt).toISOString(), landingUrl: mapped.landingUrl,
      candidates: selected.map(({ totalSeconds, transferCount, walkMeters }, index) => ({
        id: 'r' + (index + 1),
        totalMinutes: Math.ceil(totalSeconds / 60),
        arrivalAt: new Date(searchedAt + 1000 * totalSeconds).toISOString(),
        transferCount, walkMeters, segments: segments[index],
      })),
    };
  }
}
