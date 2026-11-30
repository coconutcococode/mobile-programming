import { HttpService } from '@nestjs/axios';
import { HttpStatus, Injectable } from '@nestjs/common';
import { isAxiosError } from 'axios';
import { firstValueFrom } from 'rxjs';
import { ApiHttpException } from '../common/http/api-exception.filter';
import { parseCoordinate } from './place-search-query';
import type { PlaceSearchQuery } from './place-search-query';
import type { PlaceCategory, PlaceSearchData, PlaceSearchItem } from './place-search.dto';

const kakaoKeywordUrl = 'https://dapi.kakao.com/v2/local/search/keyword.json';
const searchLimit = 10;
const categoriesByCode = new Map<string, PlaceCategory>([
  ['CE7', 'CAFE'],
  ['CS2', 'CONVENIENCE_STORE'],
  ['FD6', 'RESTAURANT'],
  ['CT1', 'CULTURE'],
]);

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

interface KakaoKeywordSearchResponse {
  documents: KakaoPlace[];
}

function unavailable() {
  return new ApiHttpException(HttpStatus.BAD_GATEWAY, {
    code: 'UPSTREAM_UNAVAILABLE',
    message: '검색 결과를 불러올 수 없습니다.',
  });
}

function optionalText(value: unknown): string | undefined {
  return typeof value === 'string' ? value.trim() || undefined : undefined;
}

function toPlace(document: KakaoPlace): PlaceSearchItem {
  const placeId = optionalText(document?.id);
  const name = optionalText(document?.place_name);
  const latitude = parseCoordinate(document?.y, 90);
  const longitude = parseCoordinate(document?.x, 180);
  if (!placeId || !name || latitude === undefined || longitude === undefined) throw unavailable();

  const distance = optionalText(document.distance);
  const distanceMeters = distance === undefined ? Number.NaN : Number(distance);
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

@Injectable()
export class PlacesService {
  constructor(private readonly http: HttpService) {}

  async search({ query, center }: PlaceSearchQuery): Promise<PlaceSearchData> {
    const key = process.env.KAKAO_REST_API_KEY?.trim();
    if (!key) {
      throw new ApiHttpException(HttpStatus.SERVICE_UNAVAILABLE, {
        code: 'SERVICE_UNAVAILABLE',
        message: '장소 검색 서비스를 일시적으로 사용할 수 없습니다.',
      });
    }

    const params = { query, size: searchLimit, ...(center && { x: center.longitude, y: center.latitude }) };
    let documents: KakaoPlace[] | undefined;
    try {
      const response = await firstValueFrom(this.http.get<KakaoKeywordSearchResponse>(kakaoKeywordUrl, {
        params,
        headers: { Authorization: `KakaoAK ${key}` },
      }));
      documents = response.data?.documents;
    } catch (error) {
      if (isAxiosError(error)) {
        if (error.response?.status === 429) {
          throw new ApiHttpException(HttpStatus.SERVICE_UNAVAILABLE, {
            code: 'UPSTREAM_QUOTA_EXCEEDED',
            message: '장소 검색 요청 한도를 초과했습니다.',
          });
        }
        if (error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT') {
          throw new ApiHttpException(HttpStatus.GATEWAY_TIMEOUT, {
            code: 'UPSTREAM_TIMEOUT',
            message: '장소 검색 응답 시간이 초과되었습니다.',
          });
        }
      }
      throw unavailable();
    }

    if (!Array.isArray(documents)) throw unavailable();
    return { items: documents.slice(0, searchLimit).map(toPlace) };
  }
}
