import { HttpStatus } from '@nestjs/common';
import { ApiHttpException } from '../common/http/api-exception.filter';
import type { ApiFieldError } from '../common/http/api-response';
import type { PlaceLocation } from './place-search.dto';

export interface PlaceSearchQuery {
  query: string;
  center?: PlaceLocation;
}

export function parseCoordinate(value: unknown, limit: number): number | undefined {
  if (typeof value !== 'string') return undefined;

  const raw = value.trim();
  if (!/^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:e[+-]?\d+)?$/i.test(raw)) return undefined;

  const coordinate = Number(raw);
  return Number.isFinite(coordinate) && Math.abs(coordinate) <= limit ? coordinate : undefined;
}

export function unsupportedPlaceQueryFields(unexpected: Record<string, unknown>): ApiFieldError[] {
  return Object.keys(unexpected).map((field) => ({
    field,
    code: 'UNSUPPORTED_FIELD',
    message: '지원하지 않는 쿼리입니다.',
  }));
}

export function parsePlaceKeyword(query: unknown, fieldErrors: ApiFieldError[]): string {
  const keyword = typeof query === 'string' ? query.trim() : '';
  if (!keyword || Array.from(keyword).length > 100) {
    const missing = query === undefined || (typeof query === 'string' && !keyword);
    fieldErrors.push({
      field: 'query',
      code: missing ? 'REQUIRED' : 'INVALID_VALUE',
      message: '검색어를 하나만 입력해 주세요. 앞뒤 공백을 제외하고 1~100자여야 합니다.',
    });
  }
  return keyword;
}

export function parsePlaceCenter(
  latitude: unknown,
  longitude: unknown,
  fieldErrors: ApiFieldError[],
): PlaceLocation | undefined {
  const lat = parseCoordinate(latitude, 90);
  const lng = parseCoordinate(longitude, 180);
  if (latitude !== undefined || longitude !== undefined) {
    if (lat === undefined) {
      fieldErrors.push({
        field: 'latitude',
        code: latitude === undefined ? 'REQUIRED' : 'INVALID_VALUE',
        message: '위도를 하나만 입력해 주세요. 범위는 -90~90입니다.',
      });
    }
    if (lng === undefined) {
      fieldErrors.push({
        field: 'longitude',
        code: longitude === undefined ? 'REQUIRED' : 'INVALID_VALUE',
        message: '경도를 하나만 입력해 주세요. 범위는 -180~180입니다.',
      });
    }
  }
  return lat === undefined || lng === undefined ? undefined : { latitude: lat, longitude: lng };
}

export function invalidPlaceRequest(fieldErrors: ApiFieldError[]) {
  return new ApiHttpException(HttpStatus.BAD_REQUEST, {
    code: 'INVALID_REQUEST',
    message: '입력값을 확인해 주세요.',
    fieldErrors,
  });
}

export function assertValidPlaceQuery(fieldErrors: ApiFieldError[]): void {
  if (fieldErrors.length) throw invalidPlaceRequest(fieldErrors);
}

export function parsePlaceSearchQuery(values: Record<string, unknown>): PlaceSearchQuery {
  const { query, latitude, longitude, ...unexpected } = values;
  const fieldErrors = unsupportedPlaceQueryFields(unexpected);
  const keyword = parsePlaceKeyword(query, fieldErrors);
  const center = parsePlaceCenter(latitude, longitude, fieldErrors);

  assertValidPlaceQuery(fieldErrors);
  return center ? { query: keyword, center } : { query: keyword };
}
