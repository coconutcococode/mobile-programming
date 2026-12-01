import { HttpService } from '@nestjs/axios';
import { HttpStatus, Injectable } from '@nestjs/common';
import { isAxiosError } from 'axios';
import { firstValueFrom } from 'rxjs';
import { ApiHttpException } from '../common/http/api-exception.filter';
import type { RouteMode, RouteSearchRequest } from './route.dto';
import { record } from './route-request';

const kakaoRoutingUrl = 'https://dapi.kakao.com/v2/routing';
const walkingMetersPerSecond = 1.2;
const routeErrors = {
  UPSTREAM_UNAVAILABLE: HttpStatus.BAD_GATEWAY,
  UPSTREAM_TIMEOUT: HttpStatus.GATEWAY_TIMEOUT,
  UPSTREAM_QUOTA_EXCEEDED: HttpStatus.SERVICE_UNAVAILABLE,
  SERVICE_UNAVAILABLE: HttpStatus.SERVICE_UNAVAILABLE,
} as const;

export function estimateWalkSeconds(meters: number) {
  return meters / walkingMetersPerSecond;
}

export function routeError(distance: number, code: keyof typeof routeErrors = 'UPSTREAM_UNAVAILABLE') {
  return new ApiHttpException(routeErrors[code], {
    code, message: '경로를 불러올 수 없습니다.',
    details: {
      straightDistanceMeters: Math.round(distance),
      estimatedWalkMinutes: Math.ceil(estimateWalkSeconds(distance) / 60),
    },
  });
}

@Injectable()
export class KakaoRoutesClient {
  constructor(private readonly http: HttpService) {}

  async search(mode: RouteMode, { origin, destination }: RouteSearchRequest, distance: number) {
    const key = process.env.KAKAO_REST_API_KEY?.trim();
    if (!key) throw routeError(distance, 'SERVICE_UNAVAILABLE');
    const path = mode === 'WALK_ONLY' ? 'walk' : 'publictraffic';
    let payload: unknown;
    try {
      const response = await firstValueFrom(this.http.get<unknown>(kakaoRoutingUrl + '/' + path, {
        headers: { Authorization: 'KakaoAK ' + key },
        params: {
          start_x: origin.longitude, start_y: origin.latitude,
          end_x: destination.location.longitude, end_y: destination.location.latitude,
          input_coord: 'WGS84', output_coord: 'WGS84', s_name: '현재 위치', e_name: '목적지',
        },
      }));
      payload = response.data;
    } catch (error) {
      if (isAxiosError(error)) {
        if (error.response?.status === 429) throw routeError(distance, 'UPSTREAM_QUOTA_EXCEEDED');
        if (error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT') throw routeError(distance, 'UPSTREAM_TIMEOUT');
      }
      throw routeError(distance);
    }
    const data = record(payload);
    if (!data) throw routeError(distance);
    return data;
  }
}
