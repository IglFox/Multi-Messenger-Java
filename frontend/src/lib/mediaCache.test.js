import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MAX_CACHE_ENTRIES, clearMediaCache, fetchMediaObjectUrl } from './mediaCache.js';

describe('mediaCache', () => {
  let seq = 0;

  beforeEach(() => {
    seq = 0;
    localStorage.setItem('mm_jwt', 'jwt-token');
    clearMediaCache();

    vi.stubGlobal(
      'fetch',
      vi.fn(async () => ({
        ok: true,
        blob: async () => new Blob(['data'], { type: 'image/png' }),
      }))
    );

    if (!URL.createObjectURL) {
      URL.createObjectURL = () => '';
    }
    if (!URL.revokeObjectURL) {
      URL.revokeObjectURL = () => {};
    }
    vi.spyOn(URL, 'createObjectURL').mockImplementation(() => `blob:test-${++seq}`);
    vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {});
  });

  afterEach(() => {
    clearMediaCache();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    localStorage.clear();
  });

  it('caches fetched object URL and deduplicates parallel requests', async () => {
    const [u1, u2] = await Promise.all([
      fetchMediaObjectUrl('/api/files/1'),
      fetchMediaObjectUrl('/api/files/1'),
    ]);

    expect(u1).toBe('blob:test-1');
    expect(u2).toBe('blob:test-1');
    expect(fetch).toHaveBeenCalledTimes(1);

    const u3 = await fetchMediaObjectUrl('/api/files/1');
    expect(u3).toBe('blob:test-1');
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it('evicts oldest LRU entry with URL.revokeObjectURL when exceeding cache limit', async () => {
    for (let i = 1; i <= MAX_CACHE_ENTRIES; i += 1) {
      await fetchMediaObjectUrl(`/api/files/${i}`);
    }
    expect(URL.revokeObjectURL).not.toHaveBeenCalled();

    // Touch /api/files/1 so /api/files/2 becomes the oldest LRU entry
    await fetchMediaObjectUrl('/api/files/1');
    await fetchMediaObjectUrl(`/api/files/${MAX_CACHE_ENTRIES + 1}`);

    expect(URL.revokeObjectURL).toHaveBeenCalledTimes(1);
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:test-2');
  });

  it('revokes all cached object URLs on clearMediaCache', async () => {
    await fetchMediaObjectUrl('/api/files/10');
    await fetchMediaObjectUrl('/api/files/20');

    clearMediaCache();

    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:test-1');
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:test-2');
  });
});
