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

export class TransitDetail {
  @ApiProperty({ enum: [...matchStatuses] })
  matchStatus!: (typeof matchStatuses)[number];

  @ApiProperty({
    oneOf: [
      { $ref: getSchemaPath(BusArrivalTarget) },
      { $ref: getSchemaPath(SubwayArrivalTarget) },
      { type: 'object', nullable: true, enum: [null] },
    ],
  })
  arrivalTarget!: ArrivalTarget | null;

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
