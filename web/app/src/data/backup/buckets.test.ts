import { describe, expect, it } from 'vitest';
import {
  albumKey,
  canonicalBucket,
  canonicalBytes,
  decodeBucket,
  emptyBucket,
  gunzip,
  gzip,
  isEmptyBucket,
  minusBuckets,
  plusBuckets,
  primaryArtist,
  recordIntoBucket,
  sha256Hex,
  summarizeBuckets,
  trackMergeKey,
  type StoredBucket,
} from './buckets';

/**
 * A month exactly as the phone's kotlinx.serialization writes it: every
 * field, in declaration order, including nulls and empty collections.
 */
const ANDROID_MONTH = JSON.stringify({
  version: 1,
  month: '2026-11',
  tracks: [
    {
      id: 'dQw4w9WgXcQ',
      title: 'Never Gonna Give You Up',
      artist: 'Rick Astley',
      album: 'Whenever You Need Somebody',
      albumId: 'MPREb_abc',
      artistId: 'UC123',
      art: 'https://example.test/art.jpg',
      ms: 180000,
      plays: 1,
      last: 1763000000000,
      days: { '2026-11-02': { ms: 180000, plays: 1 } },
      partyDays: {},
      soulsDays: {},
    },
  ],
  artists: [
    {
      name: 'Rick Astley',
      sub: null,
      art: 'https://example.test/art.jpg',
      id: 'UC123',
      ms: 180000,
      plays: 1,
      key: 'rick astley',
      days: { '2026-11-02': { ms: 180000, plays: 1 } },
    },
  ],
  albums: [
    {
      name: 'Whenever You Need Somebody',
      sub: 'Rick Astley',
      art: 'https://example.test/art.jpg',
      id: 'MPREb_abc',
      ms: 180000,
      plays: 1,
      key: 'MPREb_abc',
      days: { '2026-11-02': { ms: 180000, plays: 1 } },
    },
  ],
  hours: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 180000, 0, 0, 0, 0, 0],
  days: { '2': 180000 },
  trackDays: { '2026-11-02': { ms: 180000, plays: 1 } },
  artistDays: { '2026-11-02': { ms: 180000, plays: 1 } },
  albumDays: { '2026-11-02': { ms: 180000, plays: 1 } },
});

function recordedBucket(): StoredBucket {
  const bucket = emptyBucket('2026-12');
  recordIntoBucket(
    bucket,
    {
      id: 'dQw4w9WgXcQ',
      title: 'Never Gonna Give You Up',
      artist: 'Rick Astley',
      album: null,
      albumId: null,
      artistId: null,
      art: null,
    },
    180000,
    true,
    new Date(2026, 11, 8, 18, 30),
  );
  return bucket;
}

describe('buckets', () => {
  it('decodes a month the phone wrote', () => {
    const bucket = decodeBucket(ANDROID_MONTH);
    expect(bucket?.month).toBe('2026-11');
    expect(bucket?.tracks).toHaveLength(1);
    expect(bucket?.tracks[0]?.ms).toBe(180000);
    expect(bucket?.tracks[0]?.plays).toBe(1);
    expect(bucket?.artists[0]?.name).toBe('Rick Astley');
    expect(bucket?.albums[0]?.id).toBe('MPREb_abc');
    expect(bucket?.hours[18]).toBe(180000);
    expect(bucket?.days['2']).toBe(180000);
    expect(bucket?.trackDays?.['2026-11-02']?.plays).toBe(1);
  });

  it('refuses text that is not a bucket', () => {
    expect(decodeBucket('not json')).toBeNull();
    expect(decodeBucket('{"month":"nope"}')).toBeNull();
    expect(decodeBucket('{"app":"bitchord"}')).toBeNull();
  });

  it('encodes canonically: every field, in the phone’s declaration order', () => {
    const json = JSON.stringify(canonicalBucket(recordedBucket()));
    expect(json).toContain('"version":1,"month":"2026-12","tracks":[{"id":"dQw4w9WgXcQ"');
    expect(json).toContain('"album":null,"albumId":null,"artistId":null,"art":null,"ms":180000,"plays":1');
    expect(json).toContain('"days":{"2026-12-08":{"ms":180000,"plays":1}},"partyDays":{},"soulsDays":{}}]');
    expect(json).toContain('"artists":[{"name":"Rick Astley","sub":null,"art":null,"id":null,"ms":180000,"plays":1,"key":"rick astley"');
    expect(json).toContain('"albums":[]');
    expect(json).toContain('"trackDays":{"2026-12-08":{"ms":180000,"plays":1}},"artistDays":{"2026-12-08":{"ms":180000,"plays":1}},"albumDays":null}');
    // A round trip through the decoder keeps the same canonical bytes.
    const decoded = decodeBucket(json);
    expect(decoded).not.toBeNull();
    expect(JSON.stringify(canonicalBucket(decoded as StoredBucket))).toBe(json);
  });

  it('hashes canonically and gzips losslessly', async () => {
    const bucket = recordedBucket();
    const bytes = canonicalBytes(bucket);
    const hash = await sha256Hex(bytes);
    expect(hash).toMatch(/^[0-9a-f]{64}$/);
    expect(await sha256Hex(canonicalBytes(recordedBucket()))).toBe(hash);
    const roundTripped = decodeBucket(new TextDecoder().decode(await gunzip(await gzip(bytes))));
    expect(roundTripped?.tracks[0]?.ms).toBe(180000);
  });

  it('adds and subtracts months entry by entry', () => {
    const a = recordedBucket();
    const b = recordedBucket();
    const sum = plusBuckets(a, b);
    expect(sum.tracks[0]?.ms).toBe(360000);
    expect(sum.tracks[0]?.plays).toBe(2);
    expect(sum.days['8']).toBe(360000);
    const left = minusBuckets(sum, a);
    expect(left.tracks[0]?.ms).toBe(180000);
    expect(minusBuckets(a, sum).tracks).toHaveLength(0);
    expect(isEmptyBucket(emptyBucket('2026-12'))).toBe(true);
    expect(isEmptyBucket(a)).toBe(false);
  });

  it('records minutes, a play, the artist and the day buckets', () => {
    const bucket = recordedBucket();
    expect(bucket.tracks[0]?.plays).toBe(1);
    expect(bucket.artists).toHaveLength(1);
    expect(bucket.artists[0]?.ms).toBe(180000);
    expect(bucket.hours[18]).toBe(180000);
    expect(bucket.days['8']).toBe(180000);
    expect(bucket.trackDays?.['2026-12-08']?.ms).toBe(180000);
    expect(bucket.artistDays?.['2026-12-08']?.ms).toBe(180000);
    expect(bucket.albums).toHaveLength(0);
  });

  it('splits credits to the lead artist, like the phone', () => {
    expect(primaryArtist('Cheema Y & Gur Sidhu')).toBe('Cheema Y');
    expect(primaryArtist('Florence and the Machine')).toBe('Florence and the Machine');
    expect(primaryArtist('A feat. B')).toBe('A');
    expect(primaryArtist('')).toBeNull();
    expect(albumKey('MPREb_1', 'Name', 'Artist')).toBe('MPREb_1');
    expect(albumKey(null, 'Name', 'Artist')).toBe('nameartist');
    expect(trackMergeKey({ id: 'content://x/1', title: 'T', artist: 'A' })).toBe('localta');
    expect(trackMergeKey({ id: 'dQw4w9WgXcQ', title: 'T', artist: 'A' })).toBe('dQw4w9WgXcQ');
  });

  it('summarises months into ranked charts', () => {
    const november = decodeBucket(ANDROID_MONTH) as StoredBucket;
    const december = recordedBucket();
    const summary = summarizeBuckets([november, december], 'all', new Date(2026, 11, 9));
    expect(summary.songs).toHaveLength(1);
    expect(summary.songs[0]?.ms).toBe(360000);
    expect(summary.songs[0]?.plays).toBe(2);
    expect(summary.artists).toHaveLength(1);
    expect(summary.albums).toHaveLength(1);
    expect(summary.totalMs).toBe(360000);
    expect(summary.distinctSongs).toBe(1);
    expect(summary.since).toBe('2026-11');
    // Both days tie at 180000ms; the earliest wins.
    expect(summary.busiestDay).toBe('2026-11-02');
  });

  it('filters a week by the per-day sub-buckets', () => {
    const november = decodeBucket(ANDROID_MONTH) as StoredBucket;
    const december = recordedBucket();
    // Monday 2026-12-07 .. Wednesday 2026-12-09: only the December play counts.
    const week = summarizeBuckets([november, december], 'week', new Date(2026, 11, 9));
    expect(week.totalMs).toBe(180000);
    expect(week.songs).toHaveLength(1);
    const month = summarizeBuckets([november, december], 'month', new Date(2026, 10, 15));
    expect(month.totalMs).toBe(180000);
    expect(month.songs[0]?.title).toBe('Never Gonna Give You Up');
  });
});
