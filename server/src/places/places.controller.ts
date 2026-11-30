import { Controller, Get, HttpStatus, Query } from '@nestjs/common';
import { ApiOkResponse, ApiOperation, ApiQuery, ApiResponse, ApiTags } from '@nestjs/swagger';
import { ApiErrorResponse, apiResponseHeaders } from '../common/http/api-response';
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
}
