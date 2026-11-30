import { ApiProperty, OmitType } from '@nestjs/swagger';
import { ApiResponseMeta } from '../common/http/api-response';
import type { ApiSuccessResponse } from '../common/http/api-response';
import { PlaceLocation, PlaceSearchItem, placeCategories } from './place-search.dto';
import type { PlaceCategory } from './place-search.dto';

export const nearbyRadiusMeters = 500;
export const nearbyLimit = 10;

export class PlaceNearbyRequest {
  @ApiProperty({ type: PlaceLocation, example: { latitude: 37.5662952, longitude: 126.9779451 } })
  center!: PlaceLocation;

  @ApiProperty({ enum: [...placeCategories], example: 'CAFE' })
  category!: PlaceCategory;

  @ApiProperty({ enum: ['DISTANCE'], example: 'DISTANCE' })
  sort!: 'DISTANCE';
}

export class PlaceNearbyItem extends OmitType(PlaceSearchItem, ['distanceMeters', 'category'] as const) {
  @ApiProperty({ enum: [...placeCategories], example: 'CAFE' })
  category!: PlaceCategory;

  @ApiProperty({ type: 'integer', minimum: 0, maximum: nearbyRadiusMeters, example: 261 })
  distanceMeters!: number;

  @ApiProperty({ type: 'integer', minimum: 0, example: 4, description: '직선 거리와 초당 1.2m를 기준으로 올림한 도보 예상 시간(분)' })
  walkMinutes!: number;
}

export class PlaceNearbyData {
  @ApiProperty({ type: [PlaceNearbyItem], maxItems: nearbyLimit })
  items!: PlaceNearbyItem[];

  @ApiProperty({ enum: ['KAKAO'], example: 'KAKAO' })
  source!: 'KAKAO';

  @ApiProperty({ enum: ['OK'], example: 'OK' })
  status!: 'OK';

  @ApiProperty({ enum: ['DISTANCE'], example: 'DISTANCE' })
  effectiveSort!: 'DISTANCE';

  @ApiProperty({ enum: ['REQUESTED'], example: 'REQUESTED' })
  sortReason!: 'REQUESTED';
}

export class PlaceNearbyResponse implements ApiSuccessResponse<PlaceNearbyData> {
  @ApiProperty({ type: Boolean, example: true })
  success!: true;

  @ApiProperty({ type: PlaceNearbyData })
  data!: PlaceNearbyData;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}
