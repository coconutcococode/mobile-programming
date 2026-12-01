import { HttpService } from '@nestjs/axios';
import { HttpStatus, Injectable } from '@nestjs/common';
import { isAxiosError } from 'axios';
import { firstValueFrom } from 'rxjs';
import { ApiHttpException } from '../common/http/api-exception.filter';
import type { PlaceDetailQuery } from './place-detail-query';
import type { PlaceDetailData } from './place-detail.dto';
import { nearbyLimit, nearbyRadiusMeters } from './place-nearby.dto';
import type { PlaceNearbyData, PlaceNearbyItem, PlaceNearbyRequest } from './place-nearby.dto';
import { parseCoordinate } from './place-search-query';
import type { PlaceSearchQuery } from './place-search-query';
import { placeCategories } from './place-search.dto';
import type { PlaceCategory, PlaceLocation, PlaceSearchData, PlaceSearchItem } from './place-search.dto';

const kakaoKeywordUrl = 'https://dapi.kakao.com/v2/local/search/keyword.json';
const kakaoCategoryUrl = 'https://dapi.kakao.com/v2/local/search/category.json';
const searchLimit = 10;
const kakaoPageSize = 15;
const kakaoMaxPage = 45;
const lookupTimeoutMs = 5000;
const walkingMetersPerMinute = 1.2 * 60;

const unavailableMessages = {
  '장소 검색': '검색 결과를 불러올 수 없습니다.',
  '장소 상세 조회': '장소 정보를 불러올 수 없습니다.',
  '주변 장소 조회': '주변 장소를 불러올 수 없습니다.',
};
type PlaceOperation = keyof typeof unavailableMessages;

const kakaoCategoryCodes: Record<PlaceCategory, string> = {
  CAFE: 'CE7',
  CONVENIENCE_STORE: 'CS2',
  RESTAURANT: 'FD6',
  CULTURE: 'CT1',
};
const categoriesByCode = new Map<string, PlaceCategory>(
  placeCategories.map((category) => [kakaoCategoryCodes[category], category]),
);

interface KakaoPlace {
  id: string;
  place_name: string;
  x: string;
  y: string;
  address_name?: string;
  road_address_name?: string;
  category_group_code?: string;
  distance?: string;
  phone?: string;
  place_url?: string;
}

interface KakaoSearchResponse {
  documents: KakaoPlace[];
  meta?: { is_end: boolean };
}

function unavailable(operation: PlaceOperation) {
  return new ApiHttpException(HttpStatus.BAD_GATEWAY, {
    code: 'UPSTREAM_UNAVAILABLE',
    message: unavailableMessages[operation],
  });
}

function quotaExceeded(operation: PlaceOperation) {
  return new ApiHttpException(HttpStatus.SERVICE_UNAVAILABLE, {
    code: 'UPSTREAM_QUOTA_EXCEEDED',
    message: `${operation} 요청 한도를 초과했습니다.`,
  });
}

function providerTimeout(operation: PlaceOperation) {
  return new ApiHttpException(HttpStatus.GATEWAY_TIMEOUT, {
    code: 'UPSTREAM_TIMEOUT',
    message: `${operation} 응답 시간이 초과되었습니다.`,
  });
}

function requireKakaoKey(operation: PlaceOperation) {
  const key = process.env.KAKAO_REST_API_KEY?.trim();
  if (!key) {
    throw new ApiHttpException(HttpStatus.SERVICE_UNAVAILABLE, {
      code: 'SERVICE_UNAVAILABLE',
      message: `${operation} 서비스를 일시적으로 사용할 수 없습니다.`,
    });
  }
  return key;
}

function optionalText(value: unknown): string | undefined {
  return typeof value === 'string' ? value.trim() || undefined : undefined;
}

function toKakaoPlace(document: KakaoPlace, operation: PlaceOperation): PlaceSearchItem {
  const placeId = optionalText(document?.id);
  const name = optionalText(document?.place_name);
  const latitude = parseCoordinate(document?.y, 90);
  const longitude = parseCoordinate(document?.x, 180);
  if (!placeId || !name || latitude === undefined || longitude === undefined) throw unavailable(operation);

  const distance = optionalText(document.distance);
  const distanceMeters = distance && /^\d+$/.test(distance) ? Number(distance) : Number.NaN;
  const kakaoUrl = optionalText(document.place_url);

  return {
    source: 'KAKAO',
    placeId,
    name,
    address: optionalText(document.road_address_name) ?? optionalText(document.address_name),
    location: { latitude, longitude },
    category: categoriesByCode.get(document.category_group_code ?? ''),
    distanceMeters: Number.isSafeInteger(distanceMeters) && distanceMeters >= 0 ? distanceMeters : undefined,
    phone: optionalText(document.phone),
    placeUrl: kakaoUrl && /^https?:\/\/place\.map\.kakao\.com\//.test(kakaoUrl)
      ? kakaoUrl.replace(/^http:/, 'https:')
      : undefined,
  };
}

function toNearbyPlace(document: KakaoPlace, category: PlaceCategory, operation: PlaceOperation): PlaceNearbyItem {
  const place = toKakaoPlace(document, operation);
  const { distanceMeters } = place;
  if (distanceMeters === undefined) throw unavailable(operation);

  return { ...place, category, distanceMeters, walkMinutes: Math.ceil(distanceMeters / walkingMetersPerMinute) };
}

function keywordParameters({ query, center }: PlaceSearchQuery, size: number) {
  return { query, size, ...(center && { x: center.longitude, y: center.latitude }) };
}

function categoryParameters(center: PlaceLocation, category: PlaceCategory, radius: number) {
  return {
    category_group_code: kakaoCategoryCodes[category],
    x: center.longitude,
    y: center.latitude,
    radius,
    sort: 'distance',
    size: kakaoPageSize,
  };
}

@Injectable()
export class PlacesService {
  constructor(private readonly http: HttpService) {}

  async search(query: PlaceSearchQuery): Promise<PlaceSearchData> {
    const operation = '장소 검색';
    const key = requireKakaoKey(operation);
    const { documents } = await this.requestKakao(kakaoKeywordUrl, key, keywordParameters(query, searchLimit), operation);
    return { items: documents.slice(0, searchLimit).map((document) => toKakaoPlace(document, operation)) };
  }

  async detail(query: PlaceDetailQuery): Promise<PlaceDetailData> {
    const place = await this.findKakaoPlaceById(kakaoKeywordUrl, keywordParameters(query, kakaoPageSize), '장소 상세 조회', query.placeId);
    return { place };
  }

  async nearbyDetail({ placeId, center, category, radiusMeters }: {
    placeId: string;
    center: PlaceLocation;
    category: PlaceCategory;
    radiusMeters: number;
  }): Promise<PlaceDetailData> {
    const match = await this.findKakaoPlaceById(
      kakaoCategoryUrl, categoryParameters(center, category, radiusMeters), '주변 장소 조회', placeId,
    );
    const { distanceMeters: _distanceMeters, ...place } = match;
    return { place: { ...place, category } };
  }

  async nearby({ center, category }: PlaceNearbyRequest): Promise<PlaceNearbyData> {
    const operation = '주변 장소 조회';
    const key = requireKakaoKey(operation);
    const signal = AbortSignal.timeout(lookupTimeoutMs);
    const params = categoryParameters(center, category, nearbyRadiusMeters);

    const candidates = new Map<string, PlaceNearbyItem>();
    let ranked: PlaceNearbyItem[] = [];
    for (let page = 1; page <= kakaoMaxPage; page += 1) {
      const { documents, meta } = await this.requestKakao(kakaoCategoryUrl, key, { ...params, page }, operation, signal);
      const pageItems = documents.map((document) => toNearbyPlace(document, category, operation));
      for (const item of pageItems) {
        if (item.distanceMeters <= nearbyRadiusMeters && !candidates.has(item.placeId)) {
          candidates.set(item.placeId, item);
        }
      }

      ranked = [...candidates.values()].sort(
        (left, right) => left.distanceMeters - right.distanceMeters || left.placeId.localeCompare(right.placeId, 'en'),
      );
      const cutoff = ranked[nearbyLimit - 1]?.distanceMeters ?? nearbyRadiusMeters;
      // Kakao returns distance-sorted pages, so only distances at or below the cutoff can affect the result.
      if (meta?.is_end === true || pageItems.some((item) => item.distanceMeters > cutoff)) break;
      if (meta?.is_end !== false || documents.length === 0) throw unavailable(operation);
    }

    return {
      items: ranked.slice(0, nearbyLimit),
      source: 'KAKAO',
      status: 'OK',
      effectiveSort: 'DISTANCE',
      sortReason: 'REQUESTED',
    };
  }

  private async findKakaoPlaceById(
    url: string,
    params: Record<string, string | number>,
    operation: PlaceOperation,
    placeId: string,
  ): Promise<PlaceSearchItem> {
    const key = requireKakaoKey(operation);
    const signal = AbortSignal.timeout(lookupTimeoutMs);
    for (let page = 1; page <= kakaoMaxPage; page += 1) {
      const { documents, meta } = await this.requestKakao(url, key, { ...params, page }, operation, signal);
      const match = documents.find((document) => document?.id === placeId);
      if (match) return toKakaoPlace(match, operation);
      if (meta?.is_end === true) break;
      if (meta?.is_end !== false || documents.length === 0) throw unavailable(operation);
    }

    throw new ApiHttpException(HttpStatus.NOT_FOUND, {
      code: 'PLACE_NOT_FOUND',
      message: '장소를 다시 선택해 주세요.',
    });
  }

  private async requestKakao(
    url: string,
    key: string,
    params: Record<string, string | number>,
    operation: PlaceOperation,
    signal?: AbortSignal,
  ): Promise<KakaoSearchResponse> {
    let data: KakaoSearchResponse;
    try {
      const response = await firstValueFrom(this.http.get<KakaoSearchResponse>(url, {
        params,
        headers: { Authorization: `KakaoAK ${key}` },
        signal,
      }));
      data = response.data;
    } catch (error) {
      if (signal?.aborted) throw providerTimeout(operation);
      if (isAxiosError(error)) {
        if (error.response?.status === 429) throw quotaExceeded(operation);
        if (error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT') throw providerTimeout(operation);
      }
      throw unavailable(operation);
    }

    if (!Array.isArray(data?.documents)) throw unavailable(operation);
    return data;
  }
}
