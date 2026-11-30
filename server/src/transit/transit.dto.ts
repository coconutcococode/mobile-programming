import { ApiProperty } from '@nestjs/swagger';
import { ApiResponseMeta } from '../common/http/api-response';
import type { ApiSuccessResponse } from '../common/http/api-response';

const arrivalStatuses = ['REALTIME', 'NO_ARRIVALS', 'UNSUPPORTED_AREA', 'MATCH_FAILED'] as const;
const arrivalSources = ['SEOUL_BUS', 'SEOUL_SUBWAY'] as const;

export class BusArrivalTarget {
  @ApiProperty({ enum: ['BUS'], example: 'BUS' })
  mode!: 'BUS';

  @ApiProperty({ type: String, maxLength: 64, example: '100100578' })
  routeId!: string;

  @ApiProperty({ type: String, maxLength: 64, example: '124000414' })
  stopId!: string;

  @ApiProperty({ type: 'integer', minimum: 1, maximum: 4294967295, example: 29 })
  stopSequence!: number;
}

export class SubwayArrivalTarget {
  @ApiProperty({ enum: ['SUBWAY'], example: 'SUBWAY' })
  mode!: 'SUBWAY';

  @ApiProperty({ type: String, maxLength: 32, example: '1002' })
  lineId!: string;

  @ApiProperty({ type: String, maxLength: 64, example: '0201' })
  stationId!: string;

  @ApiProperty({ type: String, maxLength: 96, example: 'line2-inner-local' })
  patternId!: string;
}

export type ArrivalTarget = BusArrivalTarget | SubwayArrivalTarget;

export class ArrivalData {
  @ApiProperty({ enum: [...arrivalStatuses], example: 'REALTIME' })
  status!: (typeof arrivalStatuses)[number];

  @ApiProperty({ type: String, enum: [...arrivalSources], nullable: true, example: 'SEOUL_BUS' })
  source!: (typeof arrivalSources)[number] | null;

  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  baseTime!: string | null;

  @ApiProperty({ type: 'array', maxItems: 2, items: { type: 'string', format: 'date-time' } })
  arrivals!: string[];

  @ApiProperty({ type: 'integer', nullable: true, example: 30 })
  retryAfterSeconds!: number | null;
}

export class ArrivalResponse implements ApiSuccessResponse<ArrivalData> {
  @ApiProperty({ type: Boolean, example: true })
  success!: true;

  @ApiProperty({ type: ArrivalData })
  data!: ArrivalData;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}
