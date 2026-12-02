const assert = require('node:assert/strict');
const { test } = require('node:test');
const { of } = require('rxjs');
const { RouteMatcherService } = require('../dist/routes/route-matcher.service.js');
const { TransitReferenceService } = require('../dist/transit/transit-reference.service.js');
const { TransitService } = require('../dist/transit/transit.service.js');
const { SeoulArrivalsClient } = require('../dist/transit/seoul-arrivals.client.js');
const { parseArrivalTarget } = require('../dist/transit/arrival-target.js');
const { parseTimetableRequest } = require('../dist/transit/timetable-request.js');

// Synthetic public reference data: no provider responses or user locations are persisted.
const lineId = '1002';
const names = ['강남', '교대', '서초', '방배', '사당'];
const stationIds = ['0222', '0223', '0224', '0225', '0226'];
const realtimeStationId = '1002000222';

function stop(name, index, overrides = {}) {
  return {
    stopSequence: index + 1,
    stationId: stationIds[index] ?? `station-${index}`,
    station: {
      name, latitude: null, longitude: null, apiStationName: name,
      realtimeStationId: `1002000${222 + index}`,
    },
    ...overrides,
  };
}

function pattern(patternId, overrides = {}) {
  return {
    lineId, patternId, direction: 'INNER', serviceKind: 'LOCAL',
    headsign: '사당', terminalStationId: '0226',
    stops: names.map((name, index) => stop(name, index)),
    ...overrides,
  };
}

function candidate(overrides = {}) {
  return {
    totalSeconds: 600, transferCount: 0, walkMeters: 0,
    segments: [{
      mode: 'SUBWAY', label: '2호선', durationMinutes: 10, distanceMeters: 5000,
      startName: names[0], endName: names.at(-1), stopCount: 4,
      path: [], startLocation: null, endLocation: null, directionLabel: null,
      stopNames: names, vehicles: [{ name: '2호선', type: '일반' }], ...overrides,
    }],
  };
}

function references(patterns, boardingStops = []) {
  return {
    busRoutes: [], patterns,
    boardingStops: boardingStops.map((value) => ({ departureCount: 1, ...value })),
  };
}

async function match(patterns, boardingStops = [], overrides = {}) {
  const lookups = [];
  const matcher = new RouteMatcherService({
    async routeReferences() { return references(patterns, boardingStops); },
    async subway(target) { lookups.push(target); return { status: 'MATCHED' }; },
  });
  const [[segment]] = await matcher.match([candidate(overrides)]);
  return { segment, lookups };
}

test('multiple patterns serving the same complete journey select a timetable-backed target', async () => {
  const patterns = [pattern('a-without-timetable'), pattern('z-with-timetable')];
  const boardingStops = [{ lineId, patternId: 'z-with-timetable', stopSequence: 1 }];
  const { segment } = await match(patterns, boardingStops);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.deepEqual(segment.transit.arrivalTargets, []);
  assert.deepEqual(segment.transit.arrivalTarget, {
    mode: 'SUBWAY', lineId, stationId: '0222', patternId: 'z-with-timetable',
  });
  assert.deepEqual(segment.transit.timetableTarget, {
    lineId, stationId: '0222', patternId: 'z-with-timetable', stopSequence: 1,
  });
  assert.deepEqual(segment.transit.stops.map(({ name }) => name), names);
  const reversed = await match([...patterns].reverse(), boardingStops);
  assert.deepEqual(reversed.segment.transit, segment.transit);
});

test('equivalent patterns without timetables are selected deterministically', async () => {
  const first = await match([pattern('z'), pattern('a')]);
  const reversed = await match([pattern('a'), pattern('z')]);
  assert.equal(first.segment.transit.matchStatus, 'MATCHED');
  assert.equal(first.segment.transit.arrivalTarget.patternId, 'a');
  assert.equal(first.segment.transit.timetableTarget, null);
  assert.deepEqual(first.segment.transit, reversed.segment.transit);
});

test('regular service is preferred over a one-departure pattern with an earlier ID', async () => {
  const patterns = [pattern('a-one-departure'), pattern('z-regular-service')];
  const boardingStops = [
    { lineId, patternId: 'a-one-departure', stopSequence: 1, departureCount: 1 },
    { lineId, patternId: 'z-regular-service', stopSequence: 1, departureCount: 98 },
  ];
  const { segment } = await match(patterns, boardingStops);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.equal(segment.transit.arrivalTarget.patternId, 'z-regular-service');
  assert.equal(segment.transit.timetableTarget.patternId, 'z-regular-service');
});

test('repeated loop occurrences select a boarding sequence that has departures', async () => {
  const loop = pattern('loop');
  loop.stops.push(...loop.stops.map((value) => ({ ...value, stopSequence: value.stopSequence + 5 })));
  const { segment } = await match([loop], [{ lineId, patternId: 'loop', stopSequence: 6 }]);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.equal(segment.transit.timetableTarget.stopSequence, 6);
});

test('short-turn and reversed journeys cannot replace a complete matching pattern', async () => {
  const short = pattern('a-short', { stops: names.slice(0, -1).map((name, i) => stop(name, i)) });
  const reversed = pattern('b-reversed', { stops: [...names].reverse().map((name, i) => stop(name, i)), direction: 'OUTER' });
  const { segment } = await match([short, reversed, pattern('valid')]);
  assert.equal(segment.transit.arrivalTarget.patternId, 'valid');
  for (const invalid of [short, reversed]) {
    const result = await match([invalid]);
    assert.equal(result.segment.transit.matchStatus, 'MATCH_FAILED');
    assert.equal(result.lookups.length, 0);
  }
});

test('matching names with different public station IDs remain ambiguous', async () => {
  const other = pattern('other');
  other.stops = other.stops.map((value, i) => ({ ...value, stationId: `different-${i}` }));
  const { segment, lookups } = await match([pattern('original'), other]);
  assert.equal(segment.transit.matchStatus, 'MATCH_FAILED');
  assert.equal(lookups.length, 0);
});

test('conflicting directions remain ambiguous even if names and IDs match', async () => {
  const { segment } = await match([pattern('inner'), pattern('outer', { direction: 'OUTER' })]);
  assert.equal(segment.transit.matchStatus, 'MATCH_FAILED');
});

test('express and local services are not silently combined', async () => {
  const patterns = [pattern('local'), pattern('express', { serviceKind: 'EXPRESS' })];
  const local = await match(patterns);
  assert.equal(local.segment.transit.arrivalTarget.patternId, 'local');
  const express = await match(patterns, [], { vehicles: [{ name: '2호선', type: '급행' }] });
  assert.equal(express.segment.transit.arrivalTarget.patternId, 'express');
  const unknown = await match(patterns, [], { vehicles: [{ name: '2호선', type: undefined }] });
  assert.equal(unknown.segment.transit.matchStatus, 'MATCH_FAILED');
});

test('a missing intermediate stop or discontinuous sequence does not match', async () => {
  const incomplete = pattern('incomplete', { stops: [stop('강남', 0), stop('사당', 1)] });
  const gap = pattern('gap');
  gap.stops[2] = { ...gap.stops[2], stopSequence: 99 };
  for (const invalid of [incomplete, gap]) {
    const { segment } = await match([invalid]);
    assert.equal(segment.transit.matchStatus, 'MATCH_FAILED');
  }
});

function referenceFixture(patterns) {
  const boardingStops = patterns.flatMap((item) => item.stops.map(({ stopSequence }) => ({
    lineId, patternId: item.patternId, stopSequence,
  })));
  const db = {
    subwayPatternStop: {
      async findFirst({ where }) {
        const item = patterns.find((value) => value.lineId === where.lineId && value.patternId === where.patternId);
        const station = item?.stops.find((value) => value.stationId === where.stationId);
        if (!station) return null;
        return {
          ...where, station: station.station,
          pattern: { ...item, terminalStation: {
            realtimeStationId: '1002000226', apiStationName: '사당', name: '사당',
          } },
        };
      },
    },
    subwayPattern: {
      async findMany() { return patterns.map(({ direction }) => ({ direction })); },
    },
    publicDatasetImport: { async findUnique() { return { rowCount: 10 }; } },
  };
  const reference = new TransitReferenceService({ client: db });
  reference.routeReferences = async () => references(patterns, boardingStops);
  return { reference, db };
}

test('an explicitly identified pattern is valid when other patterns share its real-time direction', async () => {
  const { reference } = referenceFixture([pattern('one'), pattern('two')]);
  const result = await reference.subway({ mode: 'SUBWAY', lineId, stationId: '0222', patternId: 'one' });
  assert.equal(result.status, 'MATCHED');
  assert.equal(result.stationId, realtimeStationId);
  assert.equal(result.direction, '외선');
  assert.equal(result.terminalId, '1002000226');
});

test('unknown pattern IDs still fail reference validation', async () => {
  const { reference } = referenceFixture([pattern('known')]);
  const result = await reference.subway({ mode: 'SUBWAY', lineId, stationId: '0222', patternId: 'unknown' });
  assert.deepEqual(result, { status: 'MATCH_FAILED' });
});

test('unsupported subway lines keep an empty bus target list', async () => {
  const { segment } = await match([], [], { vehicles: [{ name: '신분당선', type: '일반' }] });
  assert.equal(segment.transit.matchStatus, 'UNSUPPORTED_AREA');
  assert.equal(segment.transit.arrivalTarget, null);
  assert.deepEqual(segment.transit.arrivalTargets, []);
});

test('route matching to arrival request returns only the selected direction and terminus', async (t) => {
  const previousKey = process.env.SEOUL_SUBWAY_API_KEY;
  process.env.SEOUL_SUBWAY_API_KEY = 'test-only-key';
  t.after(() => {
    if (previousKey === undefined) delete process.env.SEOUL_SUBWAY_API_KEY;
    else process.env.SEOUL_SUBWAY_API_KEY = previousKey;
  });
  const { reference } = referenceFixture([pattern('one'), pattern('two')]);
  const matcher = new RouteMatcherService(reference);
  const [[segment]] = await matcher.match([candidate()]);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  // The Android client can send the existing DTO without new fields.
  const target = parseArrivalTarget(JSON.parse(JSON.stringify(segment.transit.arrivalTarget)), {});
  const timetable = parseTimetableRequest({
    targets: [segment.transit.timetableTarget], serviceDate: '2026-12-02',
  }, {});
  assert.equal(timetable.targets[0].patternId, target.patternId);

  const generatedAt = Math.floor(Date.now() / 1000) * 1000;
  const row = {
    subwayId: lineId, statnId: realtimeStationId, updnLine: '외선', btrainSttus: '일반',
    bstatnId: '1002000226', bstatnNm: '사당', arvlCd: '99', barvlDt: '300', btrainNo: '100',
    recptnDt: new Date(generatedAt + 9 * 60 * 60 * 1000).toISOString().slice(0, 19).replace('T', ' '),
  };
  let requests = 0;
  const seoul = new SeoulArrivalsClient({
    get(url) {
      requests++;
      assert.ok(url.endsWith('/' + encodeURIComponent('강남')));
      return of({ data: { errorMessage: { code: 'INFO-000' }, realtimeArrivalList: [
        row,
        { ...row, btrainNo: '101', barvlDt: '60', updnLine: '내선' },
        { ...row, btrainNo: '102', barvlDt: '60', bstatnId: '1002000224', bstatnNm: '서초' },
        { ...row, btrainNo: '103', barvlDt: '60', btrainSttus: '급행' },
      ] } });
    },
  });
  const transit = new TransitService(reference, seoul);
  t.after(() => transit.onModuleDestroy());
  const result = await transit.arrivals(target);
  assert.equal(result.status, 'REALTIME');
  assert.equal(result.source, 'SEOUL_SUBWAY');
  assert.deepEqual(result.arrivals, [new Date(generatedAt + 300_000).toISOString()]);
  assert.equal(requests, 1);
});
