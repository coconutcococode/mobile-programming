import { assertValidPlaceQuery, parsePlaceCenter, parsePlaceKeyword, unsupportedPlaceQueryFields } from './place-search-query';
import type { PlaceSearchQuery } from './place-search-query';

export interface PlaceDetailQuery extends PlaceSearchQuery {
  placeId: string;
}

export function parsePlaceDetailQuery(id: string, values: Record<string, unknown>): PlaceDetailQuery {
  const { source, query, latitude, longitude, ...unexpected } = values;
  const fieldErrors = unsupportedPlaceQueryFields(unexpected);
  const placeId = id.trim();

  if (!placeId) {
    fieldErrors.push({ field: 'placeId', code: 'REQUIRED', message: '장소 ID를 입력해 주세요.' });
  }
  if (source !== undefined && source !== 'KAKAO') {
    fieldErrors.push({ field: 'source', code: 'INVALID_VALUE', message: '제공처는 KAKAO만 지원합니다.' });
  }

  const keyword = parsePlaceKeyword(query, fieldErrors);
  const center = parsePlaceCenter(latitude, longitude, fieldErrors);

  assertValidPlaceQuery(fieldErrors);
  return { placeId, query: keyword, center };
}
