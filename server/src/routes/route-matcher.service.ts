import { HttpStatus, Injectable } from '@nestjs/common';
import { ApiHttpException } from '../common/http/api-exception.filter';
import { TransitReferenceService } from '../transit/transit-reference.service';
import type { BusArrivalTarget, SubwayArrivalTarget } from '../transit/transit.dto';
import type { ProviderCandidate, ProviderSegment, ProviderVehicle } from './kakao-route-mapper';
import type { RouteSegment, RouteStop, TransitDetail } from './route.dto';
import { distanceBetween } from './route-request';

type References = Awaited<ReturnType<TransitReferenceService['routeReferences']>>;
const busStopRadiusMeters = 150;
const directions: Readonly<Record<string, string | undefined>> = {
  UP: '상행', DOWN: '하행', INNER: '내선', OUTER: '외선',
};

function normalized(name: string) {
  return name.normalize('NFKC').replace(/\s+/gu, '').toUpperCase();
}

function subwayName(name: string) {
  return normalized(name).replace(/(?:\([^()]*\))+$/u, '');
}

function onlyVehicle(vehicles: ProviderVehicle[] | undefined, nameOf: (name: string) => string) {
  const distinct = new Set((vehicles ?? []).map(({ name }) => nameOf(name)));
  return distinct.size === 1 ? [...distinct][0] : undefined;
}

function subwayLine(vehicles: ProviderVehicle[] | undefined) {
  const name = onlyVehicle(vehicles, subwayName);
  const line = name?.match(/^(?:서울)?([1-9])호선$/u)?.[1];
  return line ? '100' + line : undefined;
}

function subsequences<T extends { stopSequence: number }>(
  stops: T[], names: string[], nameOf: (stop: T) => string,
) {
  const stopNames = stops.map(nameOf);
  const matches: T[][] = [];
  for (let index = 0; index <= stops.length - names.length; index += 1) {
    const first = stops[index].stopSequence;
    if (names.every((name, offset) => name === stopNames[index + offset] && stops[index + offset].stopSequence === first + offset)) {
      matches.push(stops.slice(index, index + names.length));
    }
  }
  return matches;
}

function failed(matchStatus: TransitDetail['matchStatus'] = 'MATCH_FAILED'): TransitDetail {
  return { matchStatus, arrivalTarget: null, timetableTarget: null, stops: null };
}

function matchBus(segment: RouteSegment, names: string[], vehicles: ProviderVehicle[], references: References) {
  const number = onlyVehicle(vehicles, normalized);
  if (!number || names.length < 2) return failed();
  const matches = references.busRoutes.filter(({ routeNumber }) => normalized(routeNumber) === number).flatMap((route) =>
    subsequences(route.stops, names.map(normalized), ({ stop }) => normalized(stop.name)).filter((stops) => {
      const first = stops[0].stop;
      const last = stops[stops.length - 1].stop;
      return (!segment.startLocation || distanceBetween(segment.startLocation, first) <= busStopRadiusMeters) &&
        (!segment.endLocation || distanceBetween(segment.endLocation, last) <= busStopRadiusMeters);
    }),
  );
  if (matches.length !== 1) return failed();
  const routeStops = matches[0];
  const [{ routeId, stopId, stopSequence }] = routeStops;
  const arrivalTarget: BusArrivalTarget = { mode: 'BUS', routeId, stopId, stopSequence };
  const stops = routeStops.map(({ stop }) => ({
    name: stop.name, location: { latitude: stop.latitude, longitude: stop.longitude },
  }));
  return { matchStatus: 'MATCHED', arrivalTarget, timetableTarget: null, stops } satisfies TransitDetail;
}

function matchSubway(lineId: string, names: string[], vehicles: ProviderVehicle[], references: References) {
  const vehicleTypes = new Set(vehicles.map(({ type }) => type));
  const service = vehicleTypes.size === 1 ? [...vehicleTypes][0] : undefined;
  const serviceKind = service === '일반' ? 'LOCAL' : service === '급행' ? 'EXPRESS' : undefined;
  const stationNames = names.map(subwayName);
  const matches = references.patterns.filter((pattern) =>
    pattern.lineId === lineId && (!serviceKind || pattern.serviceKind === serviceKind),
  ).flatMap((pattern) => subsequences(pattern.stops, stationNames, ({ station }) => subwayName(station.name))
    .map((stops) => ({ pattern, stops })));
  return matches.length === 1 ? matches[0] : undefined;
}

function boardKey(lineId: string, patternId: string, stopSequence: number) {
  return JSON.stringify([lineId, patternId, stopSequence]);
}

@Injectable()
export class RouteMatcherService {
  constructor(private readonly transit: TransitReferenceService) {}

  async match(candidates: ProviderCandidate[]): Promise<RouteSegment[][]> {
    const busNumbers = new Set<string>();
    const subwayLines = new Set<string>();
    for (const { segments } of candidates) {
      for (const { mode, stopNames, vehicles } of segments) {
        if (!stopNames || stopNames.length < 2) continue;
        if (mode === 'BUS') {
          // Query by the spelling supplied by Kakao. Comparison normalizes text after loading.
          const number = onlyVehicle(vehicles, (name) => name);
          if (number) busNumbers.add(number);
        } else if (mode === 'SUBWAY') {
          const lineId = subwayLine(vehicles);
          if (lineId) subwayLines.add(lineId);
        }
      }
    }

    let references: References = { busRoutes: [], patterns: [], boardingStops: [] };
    if (busNumbers.size || subwayLines.size) {
      try {
        references = await this.transit.routeReferences([...busNumbers], [...subwayLines]);
      } catch (error) {
        if (!(error instanceof ApiHttpException) || error.getStatus() !== HttpStatus.SERVICE_UNAVAILABLE) throw error;
      }
    }
    const timetableStops = new Set(references.boardingStops.map(({ lineId, patternId, stopSequence }) =>
      boardKey(lineId, patternId, stopSequence),
    ));
    const realtime = new Map<string, ReturnType<TransitReferenceService['subway']>>();

    return Promise.all(candidates.map(({ segments }) => Promise.all(segments.map(async (raw) => {
      const { stopNames = [], vehicles = [], ...segment } = raw;
      if (segment.mode === 'WALK') return segment;
      if (segment.mode === 'BUS') return { ...segment, transit: matchBus(segment, stopNames, vehicles, references) };

      const lineId = subwayLine(vehicles);
      if (!vehicles.length) return { ...segment, transit: failed() };
      if (!lineId) return { ...segment, transit: failed('UNSUPPORTED_AREA') };
      if (stopNames.length < 2) return { ...segment, transit: failed() };
      const match = matchSubway(lineId, stopNames, vehicles, references);
      if (!match) return { ...segment, transit: failed() };

      const { pattern, stops } = match;
      const [{ stationId, stopSequence, station }] = stops;
      const { patternId } = pattern;
      const timetableTarget = timetableStops.has(boardKey(lineId, patternId, stopSequence))
        ? { lineId, stationId, patternId, stopSequence } : null;
      const arrivalTarget: SubwayArrivalTarget = { mode: 'SUBWAY', lineId, stationId, patternId };
      let matchStatus: TransitDetail['matchStatus'] = 'MATCH_FAILED';
      if (!station.apiStationName && !station.realtimeStationId) {
        matchStatus = 'UNSUPPORTED_AREA';
      } else if (station.apiStationName && station.realtimeStationId) {
        const key = JSON.stringify([lineId, stationId, patternId]);
        let lookup = realtime.get(key);
        if (!lookup) {
          lookup = this.transit.subway(arrivalTarget);
          realtime.set(key, lookup);
        }
        try {
          matchStatus = (await lookup).status;
        } catch (error) {
          if (!(error instanceof ApiHttpException) || error.getStatus() !== HttpStatus.SERVICE_UNAVAILABLE) throw error;
        }
      }

      const verifiedStops: RouteStop[] = stops.map(({ station }) => ({
        name: station.name,
        location: station.latitude === null || station.longitude === null
          ? null : { latitude: station.latitude, longitude: station.longitude },
      }));
      const transit: TransitDetail = {
        matchStatus, arrivalTarget: matchStatus === 'MATCHED' ? arrivalTarget : null, timetableTarget, stops: verifiedStops,
      };
      const directionLabel = pattern.headsign ? pattern.headsign + ' 방면' : directions[pattern.direction] ?? null;
      return { ...segment, directionLabel, transit };
    }))));
  }
}
