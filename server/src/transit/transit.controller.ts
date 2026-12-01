import { Body, Controller, HttpCode, HttpStatus, Post, Query } from '@nestjs/common';
import { ApiBody, ApiExtraModels, ApiOkResponse, ApiOperation, ApiResponse, ApiTags, getSchemaPath } from '@nestjs/swagger';
import { ApiErrorResponse, apiResponseHeaders } from '../common/http/api-response';
import { parseArrivalTarget } from './arrival-target';
import { ArrivalResponse, BusArrivalTarget, SubwayArrivalTarget } from './transit.dto';
import { parseTimetableRequest } from './timetable-request';
import { SubwayTimetableRequest, SubwayTimetableResponse } from './timetable.dto';
import { TransitService } from './transit.service';

const errors = { type: ApiErrorResponse, headers: apiResponseHeaders };

@ApiTags('transit')
@ApiExtraModels(BusArrivalTarget, SubwayArrivalTarget)
@Controller('transit')
export class TransitController {
  constructor(private readonly transit: TransitService) {}

  @Post('arrivals')
  @HttpCode(HttpStatus.OK)
  @ApiOperation({ summary: 'T01 실시간 도착 조회', description: '검증한 버스 또는 지하철 승차 방면의 도착 예정 시각을 최대 2개 반환합니다.' })
  @ApiBody({
    schema: {
      oneOf: [{ $ref: getSchemaPath(BusArrivalTarget) }, { $ref: getSchemaPath(SubwayArrivalTarget) }],
      discriminator: {
        propertyName: 'mode',
        mapping: { BUS: getSchemaPath(BusArrivalTarget), SUBWAY: getSchemaPath(SubwayArrivalTarget) },
      },
    },
  })
  @ApiOkResponse({ type: ArrivalResponse, headers: apiResponseHeaders })
  @ApiResponse({ status: HttpStatus.BAD_REQUEST, description: '제공 수단이나 요청 필드 오류', ...errors })
  @ApiResponse({ status: HttpStatus.BAD_GATEWAY, description: '서울시 API 조회 실패', ...errors })
  @ApiResponse({ status: HttpStatus.SERVICE_UNAVAILABLE, description: '공공 기준정보나 키 미설정 또는 호출 한도 초과', ...errors })
  @ApiResponse({ status: HttpStatus.GATEWAY_TIMEOUT, description: '서울시 API 응답 시간 초과', ...errors })
  arrivals(@Body() body: unknown, @Query() query: Record<string, unknown>) {
    return this.transit.arrivals(parseArrivalTarget(body, query));
  }

  @Post('subway/timetables')
  @HttpCode(HttpStatus.OK)
  @ApiOperation({ summary: 'T02 지하철 시간표 조회', description: '승차역·운행 패턴별 예정 출발 시각을 운행일 기준으로 반환합니다.' })
  @ApiBody({ type: SubwayTimetableRequest })
  @ApiOkResponse({ type: SubwayTimetableResponse, headers: apiResponseHeaders })
  @ApiResponse({ status: HttpStatus.BAD_REQUEST, description: '운행일 또는 조회 대상 입력 오류', ...errors })
  @ApiResponse({ status: HttpStatus.SERVICE_UNAVAILABLE, description: '시간표 로드 또는 조회 실패', ...errors })
  timetables(@Body() body: unknown, @Query() query: Record<string, unknown>) {
    return this.transit.timetables(parseTimetableRequest(body, query));
  }
}
