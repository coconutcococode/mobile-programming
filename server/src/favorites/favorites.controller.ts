import { Body, Controller, Get, HttpCode, HttpStatus, Param, Post, Query, UseGuards } from '@nestjs/common';
import { ApiBearerAuth, ApiBody, ApiExtraModels, ApiOkResponse, ApiOperation, ApiParam, ApiResponse, ApiTags, getSchemaPath } from '@nestjs/swagger';
import { bloomBearerScheme } from '../auth/auth.dto';
import { BloomAccessGuard, CurrentFirebaseUid } from '../auth/bloom-access.guard';
import { ApiErrorResponse, apiResponseHeaders } from '../common/http/api-response';
import { PlaceDetailResponse } from '../places/place-detail.dto';
import { parseFavoriteId, parseFavoriteSave, rejectFavoriteQuery } from './favorite-request';
import { FavoriteListResponse, NearbyFavoriteRequest, SavedFavoriteResponse, SearchFavoriteRequest } from './favorites.dto';
import { FavoritesService } from './favorites.service';

const errors = { type: ApiErrorResponse, headers: apiResponseHeaders };

@ApiTags('favorites')
@ApiBearerAuth(bloomBearerScheme)
@ApiExtraModels(SearchFavoriteRequest, NearbyFavoriteRequest)
@ApiResponse({ status: HttpStatus.UNAUTHORIZED, description: 'Bloom 액세스 JWT 누락·만료·검증 실패', ...errors })
@ApiResponse({ status: HttpStatus.SERVICE_UNAVAILABLE, description: '서버 설정, DB 또는 카카오 조회 서비스 장애', ...errors })
@UseGuards(BloomAccessGuard)
@Controller('me/favorites')
export class FavoritesController {
  constructor(private readonly favorites: FavoritesService) {}

  @Post()
  @HttpCode(HttpStatus.OK)
  @ApiOperation({ summary: 'F01 즐겨찾기 저장', description: '장소 ID와 별칭, 재검색 조건을 저장합니다. 같은 계정에서 이미 저장한 장소면 기존 항목을 반환합니다.' })
  @ApiBody({
    schema: {
      oneOf: [{ $ref: getSchemaPath(SearchFavoriteRequest) }, { $ref: getSchemaPath(NearbyFavoriteRequest) }],
      discriminator: {
        propertyName: 'lookupType',
        mapping: { SEARCH: getSchemaPath(SearchFavoriteRequest), NEARBY: getSchemaPath(NearbyFavoriteRequest) },
      },
    },
  })
  @ApiOkResponse({ type: SavedFavoriteResponse, headers: apiResponseHeaders })
  @ApiResponse({ status: HttpStatus.BAD_REQUEST, description: '즐겨찾기 입력 오류', ...errors })
  @ApiResponse({ status: HttpStatus.CONFLICT, description: '계정별 즐겨찾기 50개 한도 초과', ...errors })
  save(@CurrentFirebaseUid() uid: string, @Body() body: unknown, @Query() query: Record<string, unknown>) {
    return this.favorites.save(uid, parseFavoriteSave(body, query));
  }

  @Get()
  @ApiOperation({ summary: 'F02 내 즐겨찾기 목록 조회' })
  @ApiOkResponse({ type: FavoriteListResponse, headers: apiResponseHeaders })
  @ApiResponse({ status: HttpStatus.BAD_REQUEST, description: '지원하지 않는 쿼리', ...errors })
  list(@CurrentFirebaseUid() uid: string, @Query() query: Record<string, unknown>) {
    rejectFavoriteQuery(query);
    return this.favorites.list(uid);
  }

  @Get(':favoriteId/place')
  @ApiOperation({ summary: 'F03 즐겨찾기 장소 재검색', description: '검색어 또는 반올림 오차를 고려한 주변 카테고리 검색으로 저장한 장소 ID를 찾습니다.' })
  @ApiParam({ name: 'favoriteId', schema: { type: 'string', format: 'uuid' } })
  @ApiOkResponse({ type: PlaceDetailResponse, headers: apiResponseHeaders })
  @ApiResponse({ status: HttpStatus.BAD_REQUEST, description: '즐겨찾기 ID 또는 쿼리 오류', ...errors })
  @ApiResponse({ status: HttpStatus.NOT_FOUND, description: '계정의 즐겨찾기 또는 재검색 결과에서 일치하는 장소가 없음', ...errors })
  @ApiResponse({ status: HttpStatus.BAD_GATEWAY, description: '카카오 응답 오류', ...errors })
  @ApiResponse({ status: HttpStatus.GATEWAY_TIMEOUT, description: '카카오 응답 시간 초과', ...errors })
  recall(@CurrentFirebaseUid() uid: string, @Param('favoriteId') id: string, @Query() query: Record<string, unknown>) {
    rejectFavoriteQuery(query);
    return this.favorites.recall(uid, parseFavoriteId(id));
  }
}
