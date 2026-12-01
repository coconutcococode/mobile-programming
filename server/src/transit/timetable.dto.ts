import { ApiProperty, ApiPropertyOptional, OmitType } from '@nestjs/swagger';
import { ApiResponseMeta } from '../common/http/api-response';
import type { ApiSuccessResponse } from '../common/http/api-response';
import { SubwayArrivalTarget } from './transit.dto';

export class TimetableSubwayTarget extends OmitType(SubwayArrivalTarget, ['mode'] as const) {
  @ApiPropertyOptional({
    type: 'integer', minimum: 1, maximum: 4294967295, example: 26,
    description: '한 운행 패턴이 같은 역에 여러 번 정차할 때 사용하는 승차 순번',
  })
  stopSequence?: number;
}

export class SubwayTimetableRequest {
  @ApiProperty({ type: [TimetableSubwayTarget], minItems: 1, maxItems: 5 })
  targets!: TimetableSubwayTarget[];

  @ApiProperty({ type: String, format: 'date', example: '2026-11-27' })
  serviceDate!: string;
}

export class SubwayTimetableItem {
  @ApiProperty({ type: TimetableSubwayTarget })
  target!: TimetableSubwayTarget;

  @ApiProperty({ enum: ['AVAILABLE', 'UNAVAILABLE'], example: 'AVAILABLE' })
  status!: 'AVAILABLE' | 'UNAVAILABLE';

  @ApiProperty({ type: 'array', items: { type: 'string', format: 'date-time' }, example: ['2026-11-28T00:10:00+09:00'] })
  departures!: string[];

  @ApiProperty({ enum: ['PUBLIC_SUBWAY_TIMETABLE'], example: 'PUBLIC_SUBWAY_TIMETABLE' })
  source!: 'PUBLIC_SUBWAY_TIMETABLE';

  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  updatedAt!: string | null;
}

export class SubwayTimetableData {
  @ApiProperty({ type: [SubwayTimetableItem], minItems: 1, maxItems: 5 })
  items!: SubwayTimetableItem[];
}

export class SubwayTimetableResponse implements ApiSuccessResponse<SubwayTimetableData> {
  @ApiProperty({ type: Boolean, example: true })
  success!: true;

  @ApiProperty({ type: SubwayTimetableData })
  data!: SubwayTimetableData;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}
