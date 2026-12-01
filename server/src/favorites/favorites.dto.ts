import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { ApiResponseMeta } from '../common/http/api-response';
import { PlaceLocation, placeCategories } from '../places/place-search.dto';
import type { PlaceCategory } from '../places/place-search.dto';

export const favoriteLimit = 50;
export const favoriteCenterScale = 1000;

class FavoriteInput {
  @ApiPropertyOptional({ enum: ['KAKAO'], default: 'KAKAO' })
  source?: 'KAKAO';

  @ApiProperty({ minLength: 1, maxLength: 64, example: '12345678' })
  placeId!: string;

  @ApiProperty({ minLength: 1, maxLength: 20, example: '학교 앞 카페' })
  alias!: string;
}

export class SearchFavoriteRequest extends FavoriteInput {
  @ApiProperty({ enum: ['SEARCH'] })
  lookupType!: 'SEARCH';

  @ApiProperty({ minLength: 1, maxLength: 100, example: '학교 앞 카페' })
  searchKeyword!: string;
}

export class NearbyFavoriteRequest extends FavoriteInput {
  @ApiProperty({ enum: ['NEARBY'] })
  lookupType!: 'NEARBY';

  @ApiProperty({ enum: [...placeCategories], example: 'CAFE' })
  category!: PlaceCategory;

  @ApiProperty({ type: PlaceLocation, description: '주변 탭에서 사용한 검색 중심 좌표. 소수점 셋째 자리까지 반올림해 저장합니다.' })
  center!: PlaceLocation;
}

export type SaveFavorite = SearchFavoriteRequest | NearbyFavoriteRequest;

export class FavoriteItem {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ enum: ['KAKAO'] })
  source!: 'KAKAO';

  @ApiProperty()
  placeId!: string;

  @ApiProperty()
  alias!: string;

  @ApiProperty({ enum: ['SEARCH', 'NEARBY'] })
  lookupType!: SaveFavorite['lookupType'];

  @ApiPropertyOptional({ description: 'SEARCH의 원래 검색어' })
  searchKeyword?: string;

  @ApiPropertyOptional({ enum: [...placeCategories] })
  category?: PlaceCategory;

  @ApiPropertyOptional({ type: PlaceLocation, description: 'NEARBY의 반올림된 검색 중심 좌표' })
  center?: PlaceLocation;

  @ApiProperty({ type: String, format: 'date-time' })
  createdAt!: string;

  @ApiProperty({ type: String, format: 'date-time' })
  updatedAt!: string;
}

class SavedFavoriteData {
  @ApiProperty({ type: FavoriteItem })
  favorite!: FavoriteItem;
}

class FavoriteListData {
  @ApiProperty({ type: [FavoriteItem], maxItems: favoriteLimit })
  items!: FavoriteItem[];
}

export class SavedFavoriteResponse {
  @ApiProperty({ type: Boolean, example: true })
  success!: true;

  @ApiProperty({ type: SavedFavoriteData })
  data!: SavedFavoriteData;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}

export class FavoriteListResponse {
  @ApiProperty({ type: Boolean, example: true })
  success!: true;

  @ApiProperty({ type: FavoriteListData })
  data!: FavoriteListData;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}
