import type { PlaceLocation } from '../places/place-search.dto';
import type { RouteMode, RouteSearchRequest, RouteSegment } from './route.dto';
import { estimateWalkSeconds, routeError } from './kakao-routes.client';
import { distanceBetween, location, record } from './route-request';

const emptyTransit = new Set(['STARTNODES_NULL', 'ENDNODES_NULL', 'EQUAL_POINTS', 'NO_RESULTS']);
const emptyWalk = new Set([
  'SAME_POINT', 'START_LINK_NOT_FOUND', 'END_LINK_NOT_FOUND', 'TOO_MANY_SEARCH_LINK', 'TOO_FAR_AWAY', 'ROUTE_RESULT_NOT_FOUND',
]);
const startName = '현재 위치';
const endName = '목적지';

export type ProviderVehicle = { name: string; type: string | undefined };

export type ProviderSegment = RouteSegment & {
  stopNames?: string[];
  vehicles?: ProviderVehicle[];
};

export type ProviderCandidate = {
  totalSeconds: number;
  transferCount: number;
  walkMeters: number;
  segments: ProviderSegment[];
};

function text(value: unknown): string | undefined {
  return typeof value === 'string' ? value.trim() || undefined : undefined;
}

function count(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isInteger(value) && value >= 0 && value <= 2147483647 ? value : undefined;
}

function routePath(value: unknown): PlaceLocation[] {
  const points = record(value)?.points;
  if (!Array.isArray(points)) return [];
  const path: PlaceLocation[] = [];
  for (const point of points) {
    const result = Array.isArray(point) ? location(point[1], point[0]) : null;
    if (!result) return [];
    path.push(result);
  }
  return path;
}

function kakaoLink(value: unknown) {
  if (typeof value !== 'string' || !URL.canParse(value)) return null;
  const url = new URL(value);
  return url.origin === 'https://map.kakao.com' && !url.username && !url.password ? url.href : null;
}

function walkingSegment(
  distanceMeters: number, duration: number, from: string, to: string,
  startLocation: PlaceLocation | null, endLocation: PlaceLocation | null, path: PlaceLocation[] = [],
): RouteSegment {
  return {
    mode: 'WALK', label: '도보', durationMinutes: Math.ceil(duration / 60), distanceMeters,
    startName: from, endName: to, stopCount: 0, path, startLocation, endLocation,
  };
}

function walkResult(data: Record<string, unknown>, request: RouteSearchRequest, distance: number) {
  const route = record(data.route);
  const properties = record(route?.properties);
  const totalSeconds = count(properties?.totalTime);
  const walkMeters = count(properties?.totalDistance);
  if (totalSeconds === undefined || walkMeters === undefined || !Array.isArray(route?.legs) || !route.legs.length) {
    throw routeError(distance);
  }

  const path: PlaceLocation[] = [];
  let instructionCount = 0;
  for (const leg of route.legs) {
    const steps = record(leg)?.steps;
    if (!Array.isArray(steps)) throw routeError(distance);
    instructionCount += steps.length;
    for (const step of steps) {
      for (const point of routePath(record(step)?.path)) {
        const previous = path.at(-1);
        if (previous?.latitude !== point.latitude || previous.longitude !== point.longitude) path.push(point);
      }
    }
  }
  if (!instructionCount) throw routeError(distance);

  const segments = [walkingSegment(walkMeters, totalSeconds, startName, endName, request.origin, request.destination.location, path)];
  return {
    candidates: [{ totalSeconds, transferCount: 0, walkMeters, segments, stepCount: segments.length }],
    landingUrl: kakaoLink(properties?.landingUrl),
  };
}

function readNames(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  const names: string[] = [];
  for (const item of value) {
    const name = text(record(item)?.name);
    if (!name) return [];
    names.push(name);
  }
  return names;
}

function readVehicles(value: unknown): ProviderVehicle[] {
  if (!Array.isArray(value)) return [];
  const vehicles: ProviderVehicle[] = [];
  for (const item of value) {
    const vehicle = record(item);
    const name = text(vehicle?.name);
    if (!name) return [];
    vehicles.push({ name, type: text(vehicle?.type) });
  }
  return vehicles;
}

function transitStep(step: unknown): ProviderSegment | undefined {
  const raw = record(step);
  const properties = record(raw?.properties);
  const distance = count(properties?.distance);
  const duration = count(properties?.time);
  const type = properties?.type;
  if (distance === undefined || duration === undefined || (type !== 'WALKING' && type !== 'BUS' && type !== 'SUBWAY')) return undefined;

  const path = routePath(raw?.path);
  const startLocation = path[0] ?? null;
  const endLocation = path.at(-1) ?? null;
  if (type === 'WALKING') return walkingSegment(distance, duration, '출발 지점', '도착 지점', startLocation, endLocation, path);

  const stopNames = readNames(properties?.stops);
  const vehicles = readVehicles(properties?.vehicles);
  const label = [...new Set(vehicles.map(({ name }) => name))].join(' · ') ||
    text(properties?.guidance) || (type === 'BUS' ? '버스' : '지하철');
  return {
    mode: type, label, durationMinutes: Math.ceil(duration / 60), distanceMeters: distance,
    startName: stopNames[0] ?? '승차 지점', endName: stopNames.at(-1) ?? '하차 지점',
    directionLabel: null, stopCount: Math.max(0, stopNames.length - 1), path, startLocation, endLocation, stopNames, vehicles,
  };
}

function finishTransitSegments(segments: ProviderSegment[], totalDistance: number, request: RouteSearchRequest) {
  const first = segments[0];
  const last = segments[segments.length - 1];
  const { origin, destination: { location: destination } } = request;
  const missingMeters = Math.max(0, totalDistance - segments.reduce((sum, { distanceMeters }) => sum + distanceMeters, 0));
  let access = first.mode !== 'WALK' && first.startLocation ? distanceBetween(origin, first.startLocation) : 0;
  let egress = last.mode !== 'WALK' && last.endLocation ? distanceBetween(last.endLocation, destination) : 0;
  if (!access && !egress) {
    access = first.mode === 'WALK' ? 0 : 1;
    egress = last.mode === 'WALK' ? 0 : 1;
  }
  if (missingMeters && access + egress) {
    // Kakao includes access/egress distance in the summary but often omits their paths from the steps.
    const accessMeters = Math.round(missingMeters * access / (access + egress));
    const egressMeters = missingMeters - accessMeters;
    if (accessMeters) segments.unshift(walkingSegment(
      accessMeters, estimateWalkSeconds(accessMeters), startName, first.startName, origin, first.startLocation,
    ));
    if (egressMeters) segments.push(walkingSegment(
      egressMeters, estimateWalkSeconds(egressMeters), last.endName, endName, last.endLocation, destination,
    ));
  }
  for (let index = 0; index < segments.length; index += 1) {
    const step = segments[index];
    if (step.mode !== 'WALK') continue;
    const previous = segments[index - 1];
    const next = segments[index + 1];
    step.startName = previous?.endName ?? startName;
    step.endName = next?.startName ?? endName;
    step.startLocation ??= previous ? previous.endLocation : origin;
    step.endLocation ??= next ? next.startLocation : destination;
  }
}

function transitCandidate(value: unknown, request: RouteSearchRequest) {
  const route = record(value);
  const properties = record(route?.properties);
  const totalSeconds = count(properties?.totalTime);
  const totalDistance = count(properties?.totalDistance);
  const transferCount = count(properties?.transfers);
  if (totalSeconds === undefined || totalDistance === undefined || transferCount === undefined ||
      !Array.isArray(route?.steps) || !route.steps.length) return undefined;

  const segments: ProviderSegment[] = [];
  for (const step of route.steps) {
    const mapped = transitStep(step);
    if (!mapped) return undefined;
    segments.push(mapped);
  }
  if (!segments.some(({ mode }) => mode !== 'WALK')) return undefined;
  finishTransitSegments(segments, totalDistance, request);
  const walkMeters = segments.reduce((sum, step) => sum + (step.mode === 'WALK' ? step.distanceMeters : 0), 0);
  return { totalSeconds, transferCount, walkMeters, segments, stepCount: segments.length };
}

export function mapKakaoRoutes(mode: RouteMode, data: Record<string, unknown>, request: RouteSearchRequest, distance: number) {
  const status = text(data.status);
  const noRoutes = mode === 'WALK_ONLY' ? emptyWalk : emptyTransit;
  const landingUrl = kakaoLink(record(data.properties)?.landingURL);
  if (status && noRoutes.has(status)) return { candidates: [], landingUrl };
  if (status !== 'OK') throw routeError(distance);
  if (mode === 'WALK_ONLY') return walkResult(data, request, distance);
  if (!Array.isArray(data.routes)) throw routeError(distance);
  const candidates = data.routes.map((route) => transitCandidate(route, request)).filter((route) => route !== undefined);
  if (data.routes.length && !candidates.length) throw routeError(distance);
  return { candidates, landingUrl };
}
