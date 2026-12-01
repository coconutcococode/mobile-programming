import type { ApiFieldError } from '../common/http/api-response';
import { invalidPlaceRequest } from '../places/place-search-query';
import { placeCategories } from '../places/place-search.dto';
import { favoriteCenterScale } from './favorites.dto';
import type { SaveFavorite } from './favorites.dto';

function object(value: unknown): Record<string, unknown> | undefined {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : undefined;
}

function issue(field: string, value: unknown, message: string): ApiFieldError {
  return { field, code: value === undefined ? 'REQUIRED' : 'INVALID_VALUE', message };
}

function unsupported(fields: string[]): ApiFieldError[] {
  return fields.map((field) => ({ field, code: 'UNSUPPORTED_FIELD', message: '지원하지 않는 필드입니다.' }));
}

export function rejectFavoriteQuery(query: Record<string, unknown>): void {
  const fields = Object.keys(query);
  if (fields.length) throw invalidPlaceRequest(unsupported(fields));
}

export function parseFavoriteId(id: string): string {
  if (!/^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/i.test(id)) {
    throw invalidPlaceRequest([issue('favoriteId', id, '즐겨찾기 ID를 확인해 주세요.')]);
  }
  return id.toLowerCase();
}

export function parseFavoriteSave(value: unknown, query: Record<string, unknown>): SaveFavorite {
  rejectFavoriteQuery(query);
  const body = object(value);
  if (!body) throw invalidPlaceRequest([issue('body', value, '요청 본문을 JSON 객체로 입력해 주세요.')]);

  const { source, placeId, alias: rawAlias, lookupType, searchKeyword: rawKeyword, category, center: rawCenter, ...rest } = body;
  const errors = unsupported(Object.keys(rest));
  const alias = typeof rawAlias === 'string' ? rawAlias.trim() : '';
  if (!alias || Array.from(alias).length > 20) {
    errors.push(issue('alias', rawAlias, '별칭을 1~20자로 입력해 주세요.'));
  }
  if (typeof placeId !== 'string' || !placeId || placeId.length > 64 || placeId !== placeId.trim() || /\p{Cc}/u.test(placeId)) {
    errors.push(issue('placeId', placeId, '카카오 장소 ID를 1~64자로 입력해 주세요.'));
  }
  if (source !== undefined && source !== 'KAKAO') errors.push(issue('source', source, '제공처는 KAKAO만 지원합니다.'));
  if (lookupType !== 'SEARCH' && lookupType !== 'NEARBY') {
    errors.push(issue('lookupType', lookupType, 'SEARCH 또는 NEARBY를 입력해 주세요.'));
  }
  if (errors.length || typeof placeId !== 'string') throw invalidPlaceRequest(errors);
  const base = { source: 'KAKAO' as const, placeId, alias };

  if (lookupType === 'SEARCH') {
    const searchKeyword = typeof rawKeyword === 'string' ? rawKeyword.trim() : '';
    errors.push(...unsupported(['category', 'center'].filter((field) => Object.hasOwn(body, field))));
    if (!searchKeyword || Array.from(searchKeyword).length > 100) {
      errors.push(issue('searchKeyword', rawKeyword, '사용자 검색어를 1~100자로 입력해 주세요.'));
    }
    if (errors.length) throw invalidPlaceRequest(errors);
    return { ...base, lookupType, searchKeyword };
  }

  if (Object.hasOwn(body, 'searchKeyword')) errors.push(...unsupported(['searchKeyword']));
  const selectedCategory = placeCategories.find((item) => item === category);
  if (!selectedCategory) errors.push(issue('category', category, '지원하는 장소 분류를 입력해 주세요.'));
  const center = object(rawCenter);
  const latitude = center?.latitude;
  const longitude = center?.longitude;
  if (!center) {
    errors.push(issue('center', rawCenter, '주변 검색 중심 좌표를 입력해 주세요.'));
  } else {
    errors.push(...unsupported(Object.keys(center).filter((field) => !['latitude', 'longitude'].includes(field)).map((field) => 'center.' + field)));
    if (typeof latitude !== 'number' || !(Math.abs(latitude) <= 90)) {
      errors.push(issue('center.latitude', latitude, '위도를 -90~90 범위의 숫자로 입력해 주세요.'));
    }
    if (typeof longitude !== 'number' || !(Math.abs(longitude) <= 180)) {
      errors.push(issue('center.longitude', longitude, '경도를 -180~180 범위의 숫자로 입력해 주세요.'));
    }
  }
  if (errors.length || !selectedCategory || typeof latitude !== 'number' || typeof longitude !== 'number') {
    throw invalidPlaceRequest(errors);
  }
  return {
    ...base, lookupType: 'NEARBY', category: selectedCategory,
    center: {
      latitude: Math.round(latitude * favoriteCenterScale) / favoriteCenterScale,
      longitude: Math.round(longitude * favoriteCenterScale) / favoriteCenterScale,
    },
  };
}
