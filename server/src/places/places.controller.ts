import { Body, Controller, Get, HttpCode, HttpStatus, Param, Post, Query } from '@nestjs/common';
import { ApiBody, ApiOkResponse, ApiOperation, ApiParam, ApiQuery, ApiResponse, ApiTags } from '@nestjs/swagger';
import { ApiErrorResponse, apiResponseHeaders } from '../common/http/api-response';
import { parsePlaceDetailQuery } from './place-detail-query';
import { PlaceDetailResponse } from './place-detail.dto';
import { parsePlaceNearbyBody } from './place-nearby-body';
import { PlaceNearbyRequest, PlaceNearbyResponse } from './place-nearby.dto';
import { parsePlaceSearchQuery } from './place-search-query';
import { PlaceSearchResponse } from './place-search.dto';
import { PlacesService } from './places.service';

const errors = { type: ApiErrorResponse, headers: apiResponseHeaders };

@ApiTags('places')
@Controller('places')
export class PlacesController {
  constructor(private readonly places: PlacesService) {}

  @Get('search')
  @ApiOperation({ summary: 'P01 장소 검색·자동완성' })
  @ApiQuery({ name: 'query', required: true, schema: { type: 'string', minLength: 1, maxLength: 100 }, example: '서울역' })
  @ApiQuery({ name: 'latitude', required: false, type: Number, description: 'longitude와 함께 보내는 검색 중심 위도' })
  @ApiQuery({ name: 'longitude', required: false, type: Number, description: 'latitude와 함께 보내는 검색 중심 경도' })
  @ApiOkResponse({ description: '키워드 검색 결과 최대 10개', type: PlaceSearchResponse, headers: apiResponseHeaders })
  @ApiResponse({ status: HttpStatus.BAD_REQUEST, description: '검색어 또는 중심 좌표 오류', ...errors })
  @ApiResponse({ status: HttpStatus.BAD_GATEWAY, description: '카카오 장소 검색 오류', ...errors })
  @ApiResponse({ status: HttpStatus.SERVICE_UNAVAILABLE, description: '검색 서비스 미설정 또는 호출 한도 초과', ...errors })
  @ApiResponse({ status: HttpStatus.GATEWAY_TIMEOUT, description: '카카오 장소 검색 시간 초과', ...errors })
  search(@Query() query: Record<string, unknown>) {
    return this.places.search(parsePlaceSearchQuery(query));
  }

  @Get(':placeId')
  @ApiOperation({ summary: 'P02 장소 상세 조회', description: '카카오 키워드로 다시 검색해 선택한 ID와 일치하는 장소를 반환합니다.' })
  @ApiParam({ name: 'placeId', type: String, description: '카카오 장소 ID', example: '12345678' })
  @ApiQuery({ name: 'source', required: false, enum: ['KAKAO'], example: 'KAKAO', description: '장소 제공처. 생략할 수 있습니다.' })
  @ApiQuery({
    name: 'query',
    required: true,
    schema: { type: 'string', minLength: 1, maxLength: 100 },
    description: '원래 검색어 또는 선택한 장소 이름',
    example: '서울역',
  })
  @ApiQuery({
    name: 'latitude', required: false, schema: { type: 'number', minimum: -90, maximum: 90 },
    description: 'longitude와 함께 보내는 검색 중심 위도',
  })
  @ApiQuery({
    name: 'longitude', required: false, schema: { type: 'number', minimum: -180, maximum: 180 },
    description: 'latitude와 함께 보내는 검색 중심 경도',
  })
  @ApiOkResponse({ description: '카카오에서 확인한 장소 상세', type: PlaceDetailResponse, headers: apiResponseHeaders })
  @ApiResponse({ status: HttpStatus.BAD_REQUEST, description: '검색어 누락 또는 입력 오류', ...errors })
  @ApiResponse({ status: HttpStatus.NOT_FOUND, description: '재조회 결과에서 일치하는 장소 ID를 찾지 못함', ...errors })
  @ApiResponse({ status: HttpStatus.BAD_GATEWAY, description: '카카오 장소 조회 오류', ...errors })
  @ApiResponse({ status: HttpStatus.SERVICE_UNAVAILABLE, description: '카카오 키 미설정 또는 호출 한도 초과', ...errors })
  @ApiResponse({ status: HttpStatus.GATEWAY_TIMEOUT, description: '카카오 장소 조회 시간 초과', ...errors })
  detail(@Param('placeId') placeId: string, @Query() query: Record<string, unknown>) {
    return this.places.detail(parsePlaceDetailQuery(placeId, query));
  }

  @Post('nearby')
  @HttpCode(HttpStatus.OK)
  @ApiOperation({ summary: 'P03 주변 장소 조회', description: '카카오에서 반경 500m의 해당 분류 장소를 거리순으로 최대 10개 조회합니다.' })
  @ApiBody({ type: PlaceNearbyRequest })
  @ApiOkResponse({ description: '거리순 주변 장소 목록', type: PlaceNearbyResponse, headers: apiResponseHeaders })
  @ApiResponse({ status: HttpStatus.BAD_REQUEST, description: '중심 좌표, 분류 또는 정렬 입력 오류', ...errors })
  @ApiResponse({ status: HttpStatus.BAD_GATEWAY, description: '카카오 주변 장소 조회 오류', ...errors })
  @ApiResponse({ status: HttpStatus.SERVICE_UNAVAILABLE, description: '카카오 키 미설정 또는 호출 한도 초과', ...errors })
  @ApiResponse({ status: HttpStatus.GATEWAY_TIMEOUT, description: '카카오 주변 장소 조회 시간 초과', ...errors })
  nearby(@Body() body: unknown, @Query() query: Record<string, unknown>) {
    return this.places.nearby(parsePlaceNearbyBody(body, query));
  }
}
