import { PrismaMariaDb } from '@prisma/adapter-mariadb';
import { HttpStatus, Injectable, OnModuleDestroy } from '@nestjs/common';
import { ApiHttpException } from '../common/http/api-exception.filter';
import { PrismaClient } from '../generated/prisma/client';
import type { TimetableDayType } from './timetable-service-day';
import type { TimetableSubwayTarget } from './timetable.dto';
import type { BusArrivalTarget, SubwayArrivalTarget } from './transit.dto';

const directions: Readonly<Record<string, string | undefined>> = { UP: '상행', DOWN: '하행', INNER: '내선', OUTER: '외선' };
const serviceKinds: Readonly<Record<string, string | undefined>> = { LOCAL: '일반', EXPRESS: '급행' };

// Compare the Seoul arrival direction with the next stop in the imported line 2 timetable.
const line2LoopDirections: Readonly<Record<string, string | undefined>> = { INNER: '외선', OUTER: '내선' };
const line2BranchDirections: Readonly<Record<string, string | undefined>> = {
  'DOWN:0246': '내선', // Seongsu to Sinseol-dong
  'UP:0211': '외선', // Sinseol-dong to Seongsu
  'UP:0200': '내선', // Sindorim to Kkachisan
  'DOWN:0234': '외선', // Kkachisan to Sindorim
  'DOWN:0247': '외선', // Kkachisan to Dorimcheon
};

function realtimeDirection(lineId: string, direction: string, terminalStationId: string | null) {
  if (lineId !== '1002') return directions[direction];
  return line2LoopDirections[direction] ?? line2BranchDirections[direction + ':' + terminalStationId];
}

export type SubwayReference =
  | { status: 'UNSUPPORTED_AREA' | 'MATCH_FAILED' }
  | {
      status: 'MATCHED';
      stationName: string;
      stationId: string;
      direction: string;
      serviceKind: string;
      terminalId: string | null;
      terminalName: string | null;
    };

@Injectable()
export class TransitReferenceService implements OnModuleDestroy {
  private client?: PrismaClient;

  async onModuleDestroy() {
    await this.client?.$disconnect();
  }

  async bus({ routeId, stopId, stopSequence }: BusArrivalTarget): Promise<boolean> {
    return this.query(async (db) => {
      const reference = await db.busRouteStop.findUnique({
        where: { routeId_stopSequence: { routeId, stopSequence } },
        select: { routeId: true, stopId: true },
      });
      if (reference) return reference.routeId === routeId && reference.stopId === stopId;
      await this.requireSnapshot(db, 'BUS_REFERENCE');
      return false;
    });
  }

  async subway({ lineId, stationId, patternId }: SubwayArrivalTarget): Promise<SubwayReference> {
    return this.query(async (db) => {
      const reference = await db.subwayPatternStop.findFirst({
        where: { lineId, patternId, stationId },
        select: {
          lineId: true, stationId: true, patternId: true,
          station: { select: { apiStationName: true, realtimeStationId: true } },
          pattern: {
            select: {
              direction: true, serviceKind: true, terminalStationId: true,
              terminalStation: { select: { realtimeStationId: true, apiStationName: true, name: true } },
            },
          },
        },
      });
      if (!reference) {
        await this.requireSnapshot(db, 'SUBWAY_REFERENCE');
        return { status: 'MATCH_FAILED' };
      }
      if (reference.lineId !== lineId || reference.stationId !== stationId || reference.patternId !== patternId) {
        return { status: 'MATCH_FAILED' };
      }

      const { pattern, station } = reference;
      const direction = realtimeDirection(lineId, pattern.direction, pattern.terminalStationId);
      const serviceKind = serviceKinds[pattern.serviceKind];
      const terminalId = pattern.terminalStation?.realtimeStationId || null;
      const terminalName = pattern.terminalStation?.apiStationName || pattern.terminalStation?.name || null;
      if (!station.apiStationName && !station.realtimeStationId) {
        return { status: 'UNSUPPORTED_AREA' };
      }
      if (!station.apiStationName || !station.realtimeStationId || !direction || !serviceKind ||
          (pattern.terminalStationId && !terminalId && !terminalName) ||
          (!pattern.terminalStationId && (pattern.direction !== 'INNER' && pattern.direction !== 'OUTER'))) {
        return { status: 'MATCH_FAILED' };
      }

      const candidates = await db.subwayPattern.findMany({
        where: {
          lineId,
          serviceKind: pattern.serviceKind,
          terminalStationId: pattern.terminalStationId,
          stops: { some: { stationId } },
        },
        select: { direction: true },
      });
      const matchingPatterns = candidates.filter((candidate) =>
        realtimeDirection(lineId, candidate.direction, pattern.terminalStationId) === direction,
      );
      if (matchingPatterns.length !== 1) return { status: 'MATCH_FAILED' };

      return {
        status: 'MATCHED',
        stationName: station.apiStationName,
        stationId: station.realtimeStationId,
        direction, serviceKind, terminalId, terminalName,
      };
    });
  }

  async timetables(targets: TimetableSubwayTarget[], dayType: TimetableDayType) {
    return this.query(async (db) => {
      const [snapshot, stops] = await db.$transaction([
        db.publicDatasetImport.findUnique({
          where: { dataset: 'SUBWAY_TIMETABLE' },
          select: { loadedAt: true, rowCount: true },
        }),
        db.subwayPatternStop.findMany({
          where: {
            OR: targets.map(({ lineId, patternId, stationId, stopSequence }) => ({
              lineId, patternId, stationId,
              ...(stopSequence !== undefined ? { stopSequence } : {}),
            })),
          },
          select: {
            lineId: true, patternId: true, stationId: true, stopSequence: true,
            departures: {
              where: { dayType },
              orderBy: { departureSeconds: 'asc' },
              select: { departureSeconds: true },
            },
          },
        }),
      ], { isolationLevel: 'RepeatableRead' });
      if (!snapshot?.rowCount) throw new Error('Subway timetable snapshot unavailable');
      return { stops, updatedAt: snapshot.loadedAt.toISOString() };
    }, '시간표를 불러올 수 없습니다.');
  }

  async routeReferences(busNumbers: string[], subwayLines: string[]) {
    return this.query(async (db) => {
      const [busRoutes, patterns, boardingStops, snapshot] = await db.$transaction([
        db.busRoute.findMany({
          where: { routeNumber: { in: busNumbers } },
          select: {
            routeNumber: true,
            stops: {
              orderBy: { stopSequence: 'asc' },
              select: {
                routeId: true, stopSequence: true, stopId: true,
                stop: { select: { name: true, latitude: true, longitude: true } },
              },
            },
          },
        }),
        db.subwayPattern.findMany({
          where: { lineId: { in: subwayLines } },
          select: {
            lineId: true, patternId: true, direction: true, serviceKind: true, headsign: true,
            stops: {
              orderBy: { stopSequence: 'asc' },
              select: {
                stationId: true, stopSequence: true,
                station: { select: { name: true, latitude: true, longitude: true, apiStationName: true, realtimeStationId: true } },
              },
            },
          },
        }),
        db.subwayPatternStop.findMany({
          where: { lineId: { in: subwayLines }, departures: { some: {} } },
          select: { lineId: true, patternId: true, stopSequence: true },
        }),
        db.publicDatasetImport.findUnique({
          where: { dataset: 'SUBWAY_TIMETABLE' },
          select: { rowCount: true },
        }),
      ], { isolationLevel: 'RepeatableRead' });
      return { busRoutes, patterns, boardingStops: snapshot?.rowCount ? boardingStops : [] };
    });
  }

  private async requireSnapshot(db: PrismaClient, dataset: 'BUS_REFERENCE' | 'SUBWAY_REFERENCE') {
    const snapshot = await db.publicDatasetImport.findUnique({ where: { dataset }, select: { rowCount: true } });
    if (!snapshot?.rowCount) throw new Error('Transit reference snapshot unavailable');
  }

  private async query<T>(
    work: (db: PrismaClient) => Promise<T>,
    unavailableMessage = '대중교통 기준정보를 불러올 수 없습니다.',
  ): Promise<T> {
    try {
      if (!this.client) {
        const url = new URL(process.env.DATABASE_URL ?? '');
        for (const [name, value] of Object.entries({ connectTimeout: '1200', acquireTimeout: '1800' })) {
          if (!url.searchParams.has(name)) url.searchParams.set(name, value);
        }
        this.client = new PrismaClient({ adapter: new PrismaMariaDb(url.toString()) });
      }
      return await work(this.client);
    } catch {
      throw new ApiHttpException(HttpStatus.SERVICE_UNAVAILABLE, {
        code: 'SERVICE_UNAVAILABLE', message: unavailableMessage,
      });
    }
  }
}
