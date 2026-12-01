import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { ApiResponseMeta } from '../common/http/api-response';
import type { ApiSuccessResponse } from '../common/http/api-response';

export const placeCategories = ['CAFE', 'CONVENIENCE_STORE', 'RESTAURANT', 'CULTURE'] as const;
export type PlaceCategory = (typeof placeCategories)[number];

export class PlaceLocation {
  @ApiProperty({ example: 37.568, minimum: -90, maximum: 90 })
  latitude!: number;

  @ApiProperty({ example: 126.98, minimum: -180, maximum: 180 })
  longitude!: number;
}

export class PlaceSearchItem {
  @ApiProperty({ enum: ['KAKAO'], example: 'KAKAO' })
  source!: 'KAKAO';

  @ApiProperty({ example: '12345678' })
  placeId!: string;

  @ApiProperty({ example: '예시 카페' })
  name!: string;

  @ApiPropertyOptional({ example: '서울 중구 예시로 10' })
  address?: string;

  @ApiProperty({ type: PlaceLocation })
  location!: PlaceLocation;

  @ApiPropertyOptional({ enum: [...placeCategories], example: 'CAFE' })
  category?: PlaceCategory;

  @ApiPropertyOptional({ type: 'integer', minimum: 0, description: '검색 중심 좌표에서 장소까지의 거리(m)' })
  distanceMeters?: number;

  @ApiPropertyOptional({ example: '02-000-0000' })
  phone?: string;

  @ApiPropertyOptional({ example: 'https://place.map.kakao.com/12345678', format: 'uri' })
  placeUrl?: string;
}

export class PlaceSearchData {
  @ApiProperty({ type: [PlaceSearchItem], maxItems: 10 })
  items!: PlaceSearchItem[];
}

export class PlaceSearchResponse implements ApiSuccessResponse<PlaceSearchData> {
  @ApiProperty({ type: Boolean, example: true })
  success!: true;

  @ApiProperty({ type: PlaceSearchData })
  data!: PlaceSearchData;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}
