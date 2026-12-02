import { ApiProperty, ApiPropertyOptional, getSchemaPath, PickType } from '@nestjs/swagger';
import { ApiResponseMeta } from '../common/http/api-response';
import type { ApiSuccessResponse } from '../common/http/api-response';
import { PlaceLocation, PlaceSearchItem } from '../places/place-search.dto';
import { TimetableSubwayTarget } from '../transit/timetable.dto';
import { BusArrivalTarget, SubwayArrivalTarget } from '../transit/transit.dto';
import type { ArrivalTarget } from '../transit/transit.dto';

const routeModes = ['WALK_ONLY', 'TRANSIT'] as const;
const segmentModes = ['WALK', 'BUS', 'SUBWAY'] as const;
const matchStatuses = ['MATCHED', 'MATCH_FAILED', 'UNSUPPORTED_AREA'] as const;
export const maxTransfers = 4;
export const maxSegments = 27;
export const maxCandidates = 5;
export type RouteMode = (typeof routeModes)[number];

class RouteDestination extends PickType(PlaceSearchItem, ['source', 'location'] as const) {
  @ApiProperty({ minLength: 1, maxLength: 64, example: '12345678' })
  placeId!: string;
}

export class RouteSearchRequest {
  @ApiProperty({ type: PlaceLocation })
  origin!: PlaceLocation;

  @ApiProperty({ type: RouteDestination })
  destination!: RouteDestination;
}

export class RouteStop {
  @ApiProperty({ example: '서울역' })
  name!: string;

  @ApiProperty({ type: PlaceLocation, nullable: true })
  location!: PlaceLocation | null;
}

export class LabeledBusArrivalTarget {
  @ApiProperty({ type: String, example: '272', description: '이 조회 대상에 대응하는 버스 노선 표시명' })
  label!: string;

  @ApiProperty({ type: BusArrivalTarget, description: 'T01 실시간 도착 조회에 그대로 전달할 요청 본문' })
  arrivalTarget!: BusArrivalTarget;
}

export class TransitDetail {
  @ApiProperty({
    enum: [...matchStatuses],
    description: '버스는 조회 가능한 노선이 하나 이상이면 MATCHED입니다. 일부 노선의 실패가 구간 전체를 실패로 바꾸지 않습니다.',
  })
  matchStatus!: (typeof matchStatuses)[number];

  @ApiProperty({
    description: '기존 단일 버스·지하철 조회 대상. 복수 버스 구간은 일부만 매칭되어도 null이며 arrivalTargets를 사용합니다.',
    oneOf: [
      { $ref: getSchemaPath(BusArrivalTarget) },
      { $ref: getSchemaPath(SubwayArrivalTarget) },
      { type: 'object', nullable: true, enum: [null] },
    ],
  })
  arrivalTarget!: ArrivalTarget | null;

  @ApiProperty({
    type: [LabeledBusArrivalTarget],
    description: '매칭에 성공한 버스별 조회 대상. 제공된 노선 순서를 유지하고 동일한 조회 대상은 중복 제거합니다. 단일 버스는 1개, 지하철·매칭 실패는 빈 배열입니다.',
  })
  arrivalTargets!: LabeledBusArrivalTarget[];

  @ApiProperty({ type: TimetableSubwayTarget, nullable: true })
  timetableTarget!: TimetableSubwayTarget | null;

  @ApiProperty({ type: [RouteStop], nullable: true })
  stops!: RouteStop[] | null;
}

export class RouteSegment {
  @ApiProperty({ enum: [...segmentModes] })
  mode!: (typeof segmentModes)[number];

  @ApiProperty({ example: '4호선' })
  label!: string;

  @ApiProperty({ type: 'integer', minimum: 0 })
  durationMinutes!: number;

  @ApiProperty({ type: 'integer', minimum: 0 })
  distanceMeters!: number;

  @ApiProperty({ type: 'integer', minimum: 0 })
  stopCount!: number;

  @ApiProperty({ example: '서울역' })
  startName!: string;

  @ApiProperty({ example: '한성대입구' })
  endName!: string;

  @ApiPropertyOptional({ type: String, nullable: true })
  directionLabel?: string | null;

  @ApiProperty({ type: [PlaceLocation] })
  path!: PlaceLocation[];

  @ApiProperty({ type: PlaceLocation, nullable: true })
  startLocation!: PlaceLocation | null;

  @ApiProperty({ type: PlaceLocation, nullable: true })
  endLocation!: PlaceLocation | null;

  @ApiPropertyOptional({ type: TransitDetail, nullable: true })
  transit?: TransitDetail | null;
}

export class RouteCandidate {
  @ApiProperty({ example: 'r1' })
  id!: string;

  @ApiProperty({ type: 'integer', minimum: 0 })
  totalMinutes!: number;

  @ApiProperty({ type: String, format: 'date-time' })
  arrivalAt!: string;

  @ApiProperty({ type: 'integer', minimum: 0, maximum: maxTransfers })
  transferCount!: number;

  @ApiProperty({ type: 'integer', minimum: 0 })
  walkMeters!: number;

  @ApiProperty({ type: [RouteSegment], maxItems: maxSegments })
  segments!: RouteSegment[];
}

export class RouteSearchData {
  @ApiProperty({ enum: [...routeModes] })
  mode!: RouteMode;

  @ApiProperty({ type: String, format: 'date-time' })
  searchedAt!: string;

  @ApiProperty({ type: [RouteCandidate], maxItems: maxCandidates })
  candidates!: RouteCandidate[];

  @ApiProperty({ type: String, format: 'uri', nullable: true })
  landingUrl!: string | null;
}

export class RouteSearchResponse implements ApiSuccessResponse<RouteSearchData> {
  @ApiProperty({ type: Boolean, example: true })
  success!: true;

  @ApiProperty({ type: RouteSearchData })
  data!: RouteSearchData;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}
