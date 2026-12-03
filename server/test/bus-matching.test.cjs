const assert = require('node:assert/strict');
const { test } = require('node:test');
const { RouteMatcherService } = require('../dist/routes/route-matcher.service');
const { TransitService } = require('../dist/transit/transit.service');
const { parseArrivalTarget } = require('../dist/transit/arrival-target');

// Synthetic public reference fixtures. No provider API calls are made by these tests.
const names = ['승차정류장', '중간정류장', '하차정류장'];
const start = { latitude: 37.58, longitude: 127.0 };
const end = { latitude: 37.582, longitude: 127.0 };

function busRoute(number, firstSequence = 10) {
  const routeId = `100000${number}`;
  return {
    routeNumber: number,
    stops: names.map((name, index) => ({
      routeId, stopId: `10000000${index + 1}`, stopSequence: firstSequence + index,
      stop: { name, latitude: start.latitude + index * 0.001, longitude: start.longitude },
    })),
  };
}

function busCandidate(numbers, overrides = {}) {
  return {
    totalSeconds: 600, transferCount: 0, walkMeters: 0,
    segments: [{
      mode: 'BUS', label: numbers.join(' · '), durationMinutes: 10, distanceMeters: 500,
      startName: names[0], endName: names.at(-1), stopCount: 2,
      path: [], startLocation: start, endLocation: end, directionLabel: null,
      stopNames: names, vehicles: numbers.map(name => ({ name, type: '간선' })),
      ...overrides,
    }],
  };
}

async function match(numbers, routes, overrides = {}) {
  const queries = [];
  const matcher = new RouteMatcherService({
    async routeReferences(busNumbers, subwayLines) {
      queries.push({ busNumbers, subwayLines });
      // Model the real query: only requested route numbers are loaded from the DB.
      return {
        busRoutes: routes.filter(route => busNumbers.includes(route.routeNumber)),
        patterns: [], boardingStops: [],
      };
    },
    async subway() { throw new Error('Bus journeys must not query subway references'); },
  });
  const [[segment]] = await matcher.match([busCandidate(numbers, overrides)]);
  return { segment, queries };
}

function target(number, stopSequence = 10) {
  return { mode: 'BUS', routeId: `100000${number}`, stopId: '100000001', stopSequence };
}

test('a single bus keeps its legacy target and also returns one labeled target', async () => {
  const { segment } = await match(['272'], [busRoute('272')]);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.deepEqual(segment.transit.arrivalTarget, target('272'));
  assert.deepEqual(segment.transit.arrivalTargets, [{ label: '272', arrivalTarget: target('272') }]);
  assert.equal(segment.transit.timetableTarget, null);
  assert.deepEqual(segment.transit.stops.map(stop => stop.name), names);
});

test('all bus alternatives are loaded and independently mapped in provider order', async () => {
  const { segment, queries } = await match(['272', '171', '710'], [
    busRoute('710', 30), busRoute('171', 20), busRoute('272', 10),
  ]);
  assert.deepEqual(queries, [{ busNumbers: ['272', '171', '710'], subwayLines: [] }]);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.equal(segment.transit.arrivalTarget, null);
  assert.deepEqual(segment.transit.arrivalTargets, [
    { label: '272', arrivalTarget: target('272', 10) },
    { label: '171', arrivalTarget: target('171', 20) },
    { label: '710', arrivalTarget: target('710', 30) },
  ]);
  for (const option of segment.transit.arrivalTargets) {
    assert.deepEqual(parseArrivalTarget(JSON.parse(JSON.stringify(option.arrivalTarget)), {}), option.arrivalTarget);
  }
});

test('a missing route does not hide the other matched bus alternatives', async () => {
  const { segment } = await match(['272', '171', '710'], [busRoute('272'), busRoute('710')]);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.equal(segment.transit.arrivalTarget, null);
  assert.deepEqual(segment.transit.arrivalTargets.map(option => option.label), ['272', '710']);
});

test('a multi-bus segment keeps the legacy field null even when only one bus matches', async () => {
  const { segment } = await match(['272', '171'], [busRoute('171')]);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.equal(segment.transit.arrivalTarget, null);
  assert.deepEqual(segment.transit.arrivalTargets, [{ label: '171', arrivalTarget: target('171') }]);
});

test('all unmatched alternatives produce a failed segment with an empty list', async () => {
  const { segment } = await match(['272', '171'], []);
  assert.deepEqual(segment.transit, {
    matchStatus: 'MATCH_FAILED', arrivalTarget: null, arrivalTargets: [], timetableTarget: null, stops: null,
  });
});

test('opposite stop order and distant same-name stops are excluded independently', async () => {
  const reverse = busRoute('171');
  reverse.stops = [...reverse.stops].reverse().map((stop, i) => ({ ...stop, stopSequence: i + 1 }));
  const distant = busRoute('710');
  distant.stops = distant.stops.map(stop => ({ ...stop, stop: { ...stop.stop, latitude: stop.stop.latitude + 0.01 } }));
  const { segment } = await match(['272', '171', '710'], [busRoute('272'), reverse, distant]);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.deepEqual(segment.transit.arrivalTargets.map(option => option.label), ['272']);
});

test('an ambiguous route is excluded without discarding another unambiguous bus', async () => {
  const loop = busRoute('710');
  loop.stops.push(...loop.stops.map(stop => ({ ...stop, stopSequence: stop.stopSequence + 3 })));
  const { segment } = await match(['710', '272'], [loop, busRoute('272')]);
  assert.deepEqual(segment.transit.arrivalTargets, [{ label: '272', arrivalTarget: target('272') }]);
  assert.equal(segment.transit.arrivalTarget, null);
});

test('duplicate vehicle names produce one target and retain single-bus semantics', async () => {
  const { segment } = await match(['272', '272', '２７２'], [busRoute('272')]);
  assert.deepEqual(segment.transit.arrivalTargets, [{ label: '272', arrivalTarget: target('272') }]);
  assert.deepEqual(segment.transit.arrivalTarget, target('272'));
});

test('different labels resolving to the same public target are deduplicated', async () => {
  const route = busRoute('272');
  const alias = { ...route, routeNumber: '272별칭' };
  const { segment } = await match(['272', '272별칭'], [route, alias]);
  assert.deepEqual(segment.transit.arrivalTargets, [{ label: '272', arrivalTarget: target('272') }]);
  assert.equal(segment.transit.arrivalTarget, null);
});

test('missing vehicles, a lone stop or unverifiable endpoints do not create query targets', async () => {
  for (const overrides of [
    { vehicles: [] },
    { stopNames: [names[0]] },
    // Endpoint-only matching needs both coordinates; names alone are too weak.
    { stopNames: [names[0], names[2]], startLocation: null },
    { stopNames: [names[0], names[2]], endLocation: null },
  ]) {
    const { segment } = await match(['272', '171'], [busRoute('272'), busRoute('171')], overrides);
    assert.equal(segment.transit.matchStatus, 'MATCH_FAILED');
    assert.deepEqual(segment.transit.arrivalTargets, []);
  }
});

test('service notes such as (평일) are dropped for lookup but kept as the label', async () => {
  const { segment, queries } = await match(['8111(평일)'], [busRoute('8111')]);
  assert.deepEqual(queries, [{ busNumbers: ['8111'], subwayLines: [] }]);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.deepEqual(segment.transit.arrivalTarget, target('8111'));
  assert.deepEqual(segment.transit.arrivalTargets, [{ label: '8111(평일)', arrivalTarget: target('8111') }]);
});

test('a bus on another road between the same endpoints matches by boarding and alighting stops', async () => {
  // Kakao lists the representative bus's stops. 171 takes another road with other intermediate stops.
  const detour = busRoute('171', 20);
  detour.stops = [
    detour.stops[0],
    { ...detour.stops[1], stopId: '100000009', stop: { ...detour.stops[1].stop, name: '다른길정류장' } },
    { ...detour.stops[1], stopId: '100000010', stopSequence: 22, stop: { ...detour.stops[1].stop, name: '또다른정류장' } },
    { ...detour.stops[2], stopSequence: 23 },
  ];
  const { segment } = await match(['272', '171'], [busRoute('272'), detour]);
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.deepEqual(segment.transit.arrivalTargets, [
    { label: '272', arrivalTarget: target('272', 10) },
    { label: '171', arrivalTarget: target('171', 20) },
  ]);
  // Stops follow the first matched bus, as before.
  assert.deepEqual(segment.transit.stops.map(stop => stop.name), names);
});

test('endpoint matching still rejects the opposite direction, distant stops and ambiguity', async () => {
  const shortNames = [names[0], names[2]];
  const reverse = busRoute('171');
  reverse.stops = [...reverse.stops].reverse().map((stop, i) => ({ ...stop, stopSequence: i + 1 }));
  const distant = busRoute('710');
  distant.stops = distant.stops.map(stop => ({ ...stop, stop: { ...stop.stop, latitude: stop.stop.latitude + 0.01 } }));
  const twice = busRoute('162');
  // Two separate public routes with the same number both serve the ride: cannot pick one.
  const twin = { ...busRoute('162'), stops: busRoute('162').stops.map(stop => ({ ...stop, routeId: '1000001620' })) };
  const { segment } = await match(['272', '171', '710', '162'], [busRoute('272'), reverse, distant, twice, twin], {
    stopNames: shortNames,
  });
  assert.equal(segment.transit.matchStatus, 'MATCHED');
  assert.deepEqual(segment.transit.arrivalTargets.map(option => option.label), ['272']);
});

test('each option works with the existing arrival API and has an independent cache entry', async (t) => {
  const { segment } = await match(['272', '171'], [busRoute('272'), busRoute('171', 20)]);
  const calls = [];
  const service = new TransitService({ bus: async () => true }, {
    async bus(busTarget) {
      calls.push(busTarget);
      return {
        status: 'REALTIME', source: 'SEOUL_BUS', baseTime: '2026-12-02T09:00:00Z',
        arrivals: [busTarget.routeId.endsWith('272') ? '2026-12-02T09:01:00Z' : '2026-12-02T09:02:00Z'],
        retryAfterSeconds: 30,
      };
    },
  });
  t.after(() => service.onModuleDestroy());
  const targets = segment.transit.arrivalTargets.map(option => parseArrivalTarget(option.arrivalTarget, {}));
  const first = await Promise.all(targets.map(value => service.arrivals(value)));
  const cached = await Promise.all(targets.map(value => service.arrivals(value)));
  assert.equal(calls.length, 2);
  assert.deepEqual(cached, first);
  assert.notDeepEqual(first[0].arrivals, first[1].arrivals);
});

test('Swagger describes labeled BUS targets and preserves the legacy target schema', async () => {
  const { Module } = require('@nestjs/common');
  const { NestFactory } = require('@nestjs/core');
  const { SwaggerModule, DocumentBuilder } = require('@nestjs/swagger');
  const { RoutesController } = require('../dist/routes/routes.controller');
  const { RoutesService } = require('../dist/routes/routes.service');
  class TestModule {}
  Module({ controllers: [RoutesController], providers: [{ provide: RoutesService, useValue: {} }] })(TestModule);
  const app = await NestFactory.create(TestModule, { logger: false });
  try {
    const document = SwaggerModule.createDocument(app, new DocumentBuilder().setTitle('test').setVersion('1').build());
    const schemas = document.components.schemas;
    const detail = schemas.TransitDetail;
    assert.equal(detail.properties.arrivalTargets.type, 'array');
    assert.ok(detail.required.includes('arrivalTargets'));
    const optionName = detail.properties.arrivalTargets.items.$ref.split('/').at(-1);
    assert.equal(schemas[optionName].properties.label.type, 'string');
    const option = schemas[optionName];
    assert.deepEqual(option.required, ['label', 'arrivalTarget']);
    const targetSchema = option.properties.arrivalTarget;
    assert.deepEqual((targetSchema.allOf ?? [targetSchema]).map(value => value.$ref), ['#/components/schemas/BusArrivalTarget']);
    assert.ok(detail.properties.arrivalTarget.oneOf.some(value => value.$ref === '#/components/schemas/SubwayArrivalTarget'));
  } finally {
    await app.close();
  }
});
