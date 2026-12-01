import { Body, Controller, HttpCode, HttpStatus, Post, Query } from '@nestjs/common';
import { ApiBody, ApiExtraModels, ApiOkResponse, ApiOperation, ApiResponse, ApiTags } from '@nestjs/swagger';
import { ApiErrorResponse, apiResponseHeaders } from '../common/http/api-response';
import { BusArrivalTarget, SubwayArrivalTarget } from '../transit/transit.dto';
import { parseRouteRequest } from './route-request';
import { RouteSearchRequest, RouteSearchResponse } from './route.dto';
import { RoutesService } from './routes.service';

const errors = { type: ApiErrorResponse, headers: apiResponseHeaders };

@ApiTags('routes')
@ApiExtraModels(BusArrivalTarget, SubwayArrivalTarget)
@Controller('routes')
export class RoutesController {
  constructor(private readonly routes: RoutesService) {}

  @Post('search')
  @HttpCode(HttpStatus.OK)
  @ApiOperation({ summary: 'N01 경로 후보 조회·재탐색', description: '직선 거리 700m 이하에는 도보 경로, 그보다 멀면 대중교통 후보를 조회합니다.' })
  @ApiBody({ type: RouteSearchRequest })
  @ApiOkResponse({ type: RouteSearchResponse, headers: apiResponseHeaders })
  @ApiResponse({ status: HttpStatus.BAD_REQUEST, description: '출발지 또는 목적지 입력 오류', ...errors })
  @ApiResponse({ status: HttpStatus.BAD_GATEWAY, description: '카카오 경로 조회 실패', ...errors })
  @ApiResponse({ status: HttpStatus.SERVICE_UNAVAILABLE, description: '카카오 키 미설정 또는 호출 한도 초과', ...errors })
  @ApiResponse({ status: HttpStatus.GATEWAY_TIMEOUT, description: '카카오 경로 조회 시간 초과', ...errors })
  search(@Body() body: unknown, @Query() query: Record<string, unknown>) {
    return this.routes.search(parseRouteRequest(body, query));
  }
}
