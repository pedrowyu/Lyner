import { describe, expect, it } from 'vitest';
import { planPull, planPush, supersededBy, type RemoteDevice } from './sync';
import type { DeviceManifest } from './buckets';

const manifest = (overrides: Partial<DeviceManifest> = {}): DeviceManifest => ({
  schema: 1,
  deviceId: 'a',
  name: 'Phone',
  ownerInstall: 'install-1',
  updatedAt: 1000,
  versionName: '2.0.1',
  months: {},
  settings: {},
  ratings: null,
  ...overrides,
});

describe('sync planners', () => {
  it('uploads changed or missing months, deletes pruned ones', () => {
    const plan = planPush(
      { '2026-10': 'hash-a', '2026-11': 'hash-b', '2026-12': 'hash-c' },
      { '2026-10': 'hash-a', '2026-11': 'old-hash', '2026-12': null },
      new Set(['2026-10', '2026-11', '2026-09']),
    );
    expect(plan.upload).toEqual(['2026-11', '2026-12']);
    expect(plan.delete).toEqual(['2026-09']);
  });

  it('uploads nothing when everything matches', () => {
    const plan = planPush({ '2026-12': 'h' }, { '2026-12': 'h' }, new Set(['2026-12']));
    expect(plan.upload).toEqual([]);
    expect(plan.delete).toEqual([]);
  });

  it('downloads changed months and drops removed ones', () => {
    const plan = planPull(
      new Set(['2026-10', '2026-11', '2026-12']),
      { '2026-10': 'md5-a', '2026-11': 'md5-b', '2026-12': 'md5-c' },
      { '2026-10': 'md5-a', '2026-11': 'old', '2026-09': 'md5-old' },
    );
    expect(plan.download).toEqual(['2026-11', '2026-12']);
    expect(plan.drop).toEqual(['2026-09']);
  });

  it('skips months listed in the manifest but missing from Drive', () => {
    const plan = planPull(new Set(['2026-11', '2026-12']), { '2026-11': 'md5-a' }, {});
    expect(plan.download).toEqual(['2026-11']);
  });

  it('detects another install having taken over the device', () => {
    const identity = { installId: 'install-1', deviceId: 'a', deviceName: 'Web', adoptedManifestAt: 't0' };
    expect(supersededBy(identity, manifest({ ownerInstall: 'install-1' }), 't0')).toBe(false);
    expect(supersededBy(identity, manifest({ ownerInstall: 'install-2' }), 't0')).toBe(false);
    expect(supersededBy(identity, manifest({ ownerInstall: 'install-2' }), 't1')).toBe(true);
    expect(supersededBy(identity, null, 't1')).toBe(false);
    expect(supersededBy(identity, manifest({ ownerInstall: '' }), 't1')).toBe(false);
  });

  it('keeps RemoteDevice shape honest for the page', () => {
    const device: RemoteDevice = {
      deviceId: 'a',
      name: 'Phone',
      updatedAt: 1000,
      months: 3,
      sizeBytes: 1234,
      manifest: manifest(),
    };
    expect(device.months).toBe(3);
  });
});
