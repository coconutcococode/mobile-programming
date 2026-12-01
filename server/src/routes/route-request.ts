import { HttpStatus } from '@nestjs/common';
import { ApiHttpException } from '../common/http/api-exception.filter';
import type { ApiFieldError } from '../common/http/api-response';
import type { PlaceLocation } from '../places/place-search.dto';
import type { RouteSearchRequest } from './route.dto';

export function record(value: unknown): Record<string, unknown> | undefined {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
    ? value as Record<string, unknown> : undefined;
}

export function location(latitude: unknown, longitude: unknown): PlaceLocation | null {
  if (typeof latitude !== 'number' || !(Math.abs(latitude) <= 90) ||
      typeof longitude !== 'number' || !(Math.abs(longitude) <= 180)) return null;
  return { latitude, longitude };
}

function unsupported(fields: Record<string, unknown>, errors: ApiFieldError[], prefix = '', part = '본문') {
  for (const key of Object.keys(fields)) {
    errors.push({ field: prefix + key, code: 'UNSUPPORTED_FIELD', message: '지원하지 않는 ' + part + ' 필드입니다.' });
  }
}

function invalid(errors: ApiFieldError[], field: string, value: unknown, message: string) {
  errors.push({ field, code: value === undefined ? 'REQUIRED' : 'INVALID_VALUE', message });
}

function parseLocation(value: unknown, field: string, errors: ApiFieldError[]) {
  const object = record(value);
  if (!object) {
    invalid(errors, field, value, '위도와 경도를 입력해 주세요.');
    return null;
  }
  const { latitude, longitude, ...unexpected } = object;
  unsupported(unexpected, errors, field + '.');
  if (typeof latitude !== 'number' || !(Math.abs(latitude) <= 90)) {
    invalid(errors, field + '.latitude', latitude, '위도를 -90~90 범위의 숫자로 입력해 주세요.');
  }
  if (typeof longitude !== 'number' || !(Math.abs(longitude) <= 180)) {
    invalid(errors, field + '.longitude', longitude, '경도를 -180~180 범위의 숫자로 입력해 주세요.');
  }
  return location(latitude, longitude);
}

export function parseRouteRequest(value: unknown, query: Record<string, unknown>): RouteSearchRequest {
  const errors: ApiFieldError[] = [];
  const failure = () => new ApiHttpException(HttpStatus.BAD_REQUEST, {
    code: 'INVALID_REQUEST', message: '입력값을 확인해 주세요.', fieldErrors: errors,
  });
  unsupported(query, errors, '', '쿼리');
  const body = record(value);
  if (!body) {
    invalid(errors, 'body', value, '요청 본문을 JSON 객체로 입력해 주세요.');
    throw failure();
  }
  const { origin: rawOrigin, destination: rawDestination, ...unexpected } = body;
  unsupported(unexpected, errors);
  const origin = parseLocation(rawOrigin, 'origin', errors);
  const destination = record(rawDestination);
  if (!destination) {
    invalid(errors, 'destination', rawDestination, '목적지를 입력해 주세요.');
    throw failure();
  }
  const { source, placeId, location: rawLocation, ...otherDestinationFields } = destination;
  unsupported(otherDestinationFields, errors, 'destination.');
  const end = parseLocation(rawLocation, 'destination.location', errors);
  if (source !== 'KAKAO') invalid(errors, 'destination.source', source, 'KAKAO를 입력해 주세요.');
  const validPlaceId = typeof placeId === 'string' && placeId.length > 0 && placeId.length <= 64 &&
    placeId.trim() === placeId && !/\p{Cc}/u.test(placeId);
  if (!validPlaceId) invalid(errors, 'destination.placeId', placeId, '카카오 장소 ID를 문자열로 입력해 주세요.');
  if (!origin || !end || !validPlaceId || source !== 'KAKAO' || errors.length) throw failure();
  return { origin, destination: { source, placeId, location: end } };
}

export function distanceBetween(first: PlaceLocation, second: PlaceLocation) {
  const rad = Math.PI / 180;
  const latitude = (second.latitude - first.latitude) * rad;
  const longitude = (second.longitude - first.longitude) * rad;
  const halfChord = Math.sin(latitude / 2) ** 2 +
    Math.cos(first.latitude * rad) * Math.cos(second.latitude * rad) * Math.sin(longitude / 2) ** 2;
  return 2 * 6_371_000 * Math.asin(Math.sqrt(Math.min(1, Math.max(0, halfChord))));
}
