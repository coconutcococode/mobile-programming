import type { ApiFieldError } from '../common/http/api-response';
import type { PlaceNearbyRequest } from './place-nearby.dto';
import { invalidPlaceRequest, unsupportedPlaceQueryFields } from './place-search-query';
import { placeCategories } from './place-search.dto';

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function unsupportedBodyFields(values: Record<string, unknown>, prefix = ''): ApiFieldError[] {
  return Object.keys(values).map((field) => ({
    field: prefix + field,
    code: 'UNSUPPORTED_FIELD',
    message: '지원하지 않는 본문 필드입니다.',
  }));
}

function parseCenter(value: unknown, fieldErrors: ApiFieldError[]) {
  if (!isRecord(value)) {
    fieldErrors.push({
      field: 'center',
      code: value === undefined ? 'REQUIRED' : 'INVALID_VALUE',
      message: '중심 좌표를 입력해 주세요.',
    });
    return undefined;
  }

  const { latitude, longitude, ...unexpected } = value;
  fieldErrors.push(...unsupportedBodyFields(unexpected, 'center.'));

  const validLatitude = typeof latitude === 'number' && Number.isFinite(latitude) && Math.abs(latitude) <= 90;
  const validLongitude = typeof longitude === 'number' && Number.isFinite(longitude) && Math.abs(longitude) <= 180;
  if (!validLatitude) {
    fieldErrors.push({
      field: 'center.latitude',
      code: latitude === undefined ? 'REQUIRED' : 'INVALID_VALUE',
      message: '위도를 -90~90 범위의 숫자로 입력해 주세요.',
    });
  }
  if (!validLongitude) {
    fieldErrors.push({
      field: 'center.longitude',
      code: longitude === undefined ? 'REQUIRED' : 'INVALID_VALUE',
      message: '경도를 -180~180 범위의 숫자로 입력해 주세요.',
    });
  }
  return validLatitude && validLongitude ? { latitude, longitude } : undefined;
}

export function parsePlaceNearbyBody(value: unknown, query: Record<string, unknown>): PlaceNearbyRequest {
  const fieldErrors = unsupportedPlaceQueryFields(query);
  if (!isRecord(value)) {
    throw invalidPlaceRequest([
      ...fieldErrors,
      { field: 'body', code: 'INVALID_VALUE', message: '요청 본문을 JSON 객체로 입력해 주세요.' },
    ]);
  }

  const { center: rawCenter, category: rawCategory, sort, ...unexpected } = value;
  fieldErrors.push(...unsupportedBodyFields(unexpected));
  const center = parseCenter(rawCenter, fieldErrors);
  const category = placeCategories.find((value) => value === rawCategory);
  if (!category) {
    fieldErrors.push({
      field: 'category',
      code: rawCategory === undefined ? 'REQUIRED' : 'INVALID_VALUE',
      message: '지원하는 장소 분류를 입력해 주세요.',
    });
  }
  if (sort !== 'DISTANCE') {
    fieldErrors.push({
      field: 'sort',
      code: sort === undefined ? 'REQUIRED' : 'INVALID_VALUE',
      message: '정렬은 DISTANCE만 지원합니다.',
    });
  }

  if (!center || !category || sort !== 'DISTANCE' || fieldErrors.length) throw invalidPlaceRequest(fieldErrors);
  return { center, category, sort };
}
