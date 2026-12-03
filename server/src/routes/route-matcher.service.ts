import { HttpStatus, Injectable, Logger } from '@nestjs/common';
import { ApiHttpException } from '../common/http/api-exception.filter';
import { TransitReferenceService } from '../transit/transit-reference.service';
import type { BusArrivalTarget, SubwayArrivalTarget } from '../transit/transit.dto';
import type { ProviderCandidate, ProviderVehicle } from './kakao-route-mapper';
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

// Kakao appends service notes such as "(평일)" to bus names; public route numbers do not have them.
function busNumber(name: string) {
  return normalized(name).replace(/(?:\([^()]*\))+$/u, '');
}

function busQueryNumber(name: string) {
  return name.trim().replace(/(?:\s*\([^()]*\))+$/u, '');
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
  return { matchStatus, arrivalTarget: null, arrivalTargets: [], timetableTarget: null, stops: null };
}

type BusRouteStops = References['busRoutes'][number]['stops'];

// Kakao's stop list for a multi-bus segment follows one representative bus. Other buses
// may take another road between the same boarding and alighting stops, so when the full
// order does not match, verify only both endpoints: same name, each within the radius of
// Kakao's coordinates, and alighting after boarding on the same route. Without both
// coordinates a name-only endpoint match is too weak, so it is not attempted.
function endpointMatches(segment: RouteSegment, names: string[], stops: BusRouteStops) {
  const { startLocation, endLocation } = segment;
  if (!startLocation || !endLocation) return [];
  const boardName = normalized(names[0]);
  const alightName = normalized(names[names.length - 1]);
  const matches: BusRouteStops[] = [];
  stops.forEach((board, boardIndex) => {
    if (normalized(board.stop.name) !== boardName || distanceBetween(startLocation, board.stop) > busStopRadiusMeters) return;
    for (let index = boardIndex + 1; index < stops.length; index += 1) {
      const alight = stops[index];
      if (normalized(alight.stop.name) === alightName && distanceBetween(endLocation, alight.stop) <= busStopRadiusMeters) {
        matches.push(stops.slice(boardIndex, index + 1));
        break; // The nearest later alighting stop is the ride; a later lap is not another option.
      }
    }
  });
  return matches;
}

function matchBusRoute(segment: RouteSegment, names: string[], number: string, references: References) {
  const routes = references.busRoutes.filter(({ routeNumber }) => busNumber(routeNumber) === number);
  let matches = routes.flatMap((route) =>
    subsequences(route.stops, names.map(normalized), ({ stop }) => normalized(stop.name)).filter((stops) => {
      const first = stops[0].stop;
      const last = stops[stops.length - 1].stop;
      return (!segment.startLocation || distanceBetween(segment.startLocation, first) <= busStopRadiusMeters) &&
        (!segment.endLocation || distanceBetween(segment.endLocation, last) <= busStopRadiusMeters);
    }),
  );
  if (!matches.length) matches = routes.flatMap((route) => endpointMatches(segment, names, route.stops));
  if (matches.length !== 1) return undefined;
  const routeStops = matches[0];
  const [{ routeId, stopId, stopSequence }] = routeStops;
  const arrivalTarget: BusArrivalTarget = { mode: 'BUS', routeId, stopId, stopSequence };
  const stops = routeStops.map(({ stop }) => ({
    name: stop.name, location: { latitude: stop.latitude, longitude: stop.longitude },
  }));
  return { arrivalTarget, stops };
}

function matchBus(
  segment: RouteSegment, names: string[], vehicles: ProviderVehicle[], references: References,
): TransitDetail {
  if (names.length < 2) return failed();
  const labels = new Map<string, string>();
  for (const { name } of vehicles) {
    const number = busNumber(name);
    if (number && !labels.has(number)) labels.set(number, name.trim());
  }

  const arrivalTargets: TransitDetail['arrivalTargets'] = [];
  const seenTargets = new Set<string>();
  let stops: RouteStop[] | null = null;
  for (const [number, label] of labels) {
    // Each alternative must independently match the full stop order and endpoint
    // coordinates. A missing/ambiguous route must not discard the other buses.
    const match = matchBusRoute(segment, names, number, references);
    if (!match) continue;
    const { routeId, stopId, stopSequence } = match.arrivalTarget;
    const key = JSON.stringify([routeId, stopId, stopSequence]);
    if (seenTargets.has(key)) continue;
    seenTargets.add(key);
    arrivalTargets.push({ label, arrivalTarget: match.arrivalTarget });
    stops ??= match.stops;
  }
  if (!arrivalTargets.length) return failed();

  return {
    matchStatus: 'MATCHED',
    // Count the supplied distinct buses, not only successful matches. Returning
    // one survivor as the legacy target would mislabel a multi-bus segment.
    arrivalTarget: labels.size === 1 ? arrivalTargets[0].arrivalTarget : null,
    arrivalTargets, timetableTarget: null, stops,
  };
}

function matchSubway(
  lineId: string, names: string[], vehicles: ProviderVehicle[], references: References,
  timetableStops: ReadonlyMap<string, number>,
) {
  const vehicleTypes = new Set(vehicles.map(({ type }) => type));
  const service = vehicleTypes.size === 1 ? [...vehicleTypes][0] : undefined;
  const serviceKind = service === '일반' ? 'LOCAL' : service === '급행' ? 'EXPRESS' : undefined;
  const stationNames = names.map(subwayName);
  const matches = references.patterns.filter((pattern) =>
    pattern.lineId === lineId && (!serviceKind || pattern.serviceKind === serviceKind),
  ).flatMap((pattern) => subsequences(pattern.stops, stationNames, ({ station }) => subwayName(station.name))
    .map((stops) => ({ pattern, stops })));
  // Different trains (and repeated laps) may serve the same complete journey.
  // Only collapse candidates that agree on public station IDs, their order,
  // direction and service kind. Names alone must not resolve genuine ambiguity.
  const journeys = new Set(matches.map(({ pattern, stops }) => JSON.stringify([
    pattern.direction, pattern.serviceKind, stops.map(({ stationId }) => stationId),
  ])));
  if (journeys.size !== 1) {
    return {
      match: undefined, candidateCount: matches.length,
      reason: matches.length ? 'AMBIGUOUS_JOURNEY' : 'NO_MATCHING_PATTERN',
    };
  }

  // The existing Android contract carries one pattern ID. Choose a verified
  // representative with the most departures, then use a stable order. Choosing
  // by ID alone can select a once-a-day train and leave timetable fallback empty.
  // Keep its terminus filter in T01; never broaden to all trains on the line.
  const departureCount = ({ pattern, stops }: (typeof matches)[number]) =>
    timetableStops.get(boardKey(lineId, pattern.patternId, stops[0].stopSequence)) ?? 0;
  matches.sort((left, right) => departureCount(right) - departureCount(left) ||
    (left.pattern.patternId < right.pattern.patternId ? -1 : left.pattern.patternId > right.pattern.patternId ? 1 : 0) ||
    left.stops[0].stopSequence - right.stops[0].stopSequence);
  return { match: matches[0], candidateCount: matches.length, reason: null };
}

function boardKey(lineId: string, patternId: string, stopSequence: number) {
  return JSON.stringify([lineId, patternId, stopSequence]);
}

@Injectable()
export class RouteMatcherService {
  private readonly logger = new Logger(RouteMatcherService.name);

  constructor(private readonly transit: TransitReferenceService) {}

  private subwayFailure(segment: RouteSegment, reason: string, candidateCount = 0) {
    // Do not log provider names, route geometry or user coordinates.
    this.logger.warn({ event: 'SUBWAY_MATCH_FAILED', reason, candidateCount });
    return { ...segment, transit: failed() };
  }

  async match(candidates: ProviderCandidate[]): Promise<RouteSegment[][]> {
    const busNumbers = new Set<string>();
    const subwayLines = new Set<string>();
    for (const { segments } of candidates) {
      for (const { mode, stopNames, vehicles } of segments) {
        if (!stopNames || stopNames.length < 2) continue;
        if (mode === 'BUS') {
          // Query by the spelling supplied by Kakao, without service notes such as "(평일)".
          // Comparison normalizes text after loading.
          for (const { name } of vehicles ?? []) busNumbers.add(busQueryNumber(name));
        } else if (mode === 'SUBWAY') {
          const lineId = subwayLine(vehicles);
          if (lineId) subwayLines.add(lineId);
        }
      }
    }

    let references: References = { busRoutes: [], patterns: [], boardingStops: [] };
    let referenceUnavailable = false;
    if (busNumbers.size || subwayLines.size) {
      try {
        references = await this.transit.routeReferences([...busNumbers], [...subwayLines]);
      } catch (error) {
        if (!(error instanceof ApiHttpException) || error.getStatus() !== HttpStatus.SERVICE_UNAVAILABLE) throw error;
        referenceUnavailable = true;
      }
    }
    const timetableStops = new Map(references.boardingStops.map(({ lineId, patternId, stopSequence, departureCount }) =>
      [boardKey(lineId, patternId, stopSequence), departureCount] as const,
    ));
    const realtime = new Map<string, ReturnType<TransitReferenceService['subway']>>();

    return Promise.all(candidates.map(({ segments }) => Promise.all(segments.map(async (raw) => {
      const { stopNames = [], vehicles = [], ...segment } = raw;
      if (segment.mode === 'WALK') return segment;
      if (segment.mode === 'BUS') return { ...segment, transit: matchBus(segment, stopNames, vehicles, references) };

      const lineId = subwayLine(vehicles);
      if (!vehicles.length) return this.subwayFailure(segment, 'MISSING_VEHICLES');
      if (!lineId) return { ...segment, transit: failed('UNSUPPORTED_AREA') };
      if (stopNames.length < 2) return this.subwayFailure(segment, 'MISSING_STOPS');
      if (referenceUnavailable) return this.subwayFailure(segment, 'REFERENCE_UNAVAILABLE');
      const result = matchSubway(lineId, stopNames, vehicles, references, timetableStops);
      if (!result.match) return this.subwayFailure(segment, result.reason!, result.candidateCount);
      const match = result.match;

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
        matchStatus, arrivalTarget: matchStatus === 'MATCHED' ? arrivalTarget : null,
        arrivalTargets: [], timetableTarget, stops: verifiedStops,
      };
      const directionLabel = pattern.headsign ? pattern.headsign + ' 방면' : directions[pattern.direction] ?? null;
      return { ...segment, directionLabel, transit };
    }))));
  }
}
