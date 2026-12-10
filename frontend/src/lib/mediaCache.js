export const MAX_CACHE_ENTRIES = 120;
const objectUrlCache = new Map();
const inFlightRequests = new Map();
let cacheEpoch = 0;

export function fetchMediaObjectUrl(url) {
  if (!url) return Promise.reject(new Error('Missing media URL'));

  if (objectUrlCache.has(url)) {
    const existing = objectUrlCache.get(url);
    // Refresh LRU position
    objectUrlCache.delete(url);
    objectUrlCache.set(url, existing);
    return Promise.resolve(existing);
  }

  if (inFlightRequests.has(url)) {
    return inFlightRequests.get(url);
  }

  const requestEpoch = cacheEpoch;
  const promise = (async () => {
    const token = localStorage.getItem('mm_jwt');
    const headers = token ? { Authorization: `Bearer ${token}` } : {};
    const res = await fetch(url, { headers });

    if (!res.ok) {
      let msg = `HTTP ${res.status}`;
      try {
        const data = await res.json();
        msg = data?.message || data?.error || msg;
      } catch {
        // ignore non-JSON error
      }
      const err = new Error(msg);
      err.status = res.status;
      throw err;
    }

    const blob = await res.blob();
    const objectUrl = URL.createObjectURL(blob);

    if (requestEpoch !== cacheEpoch) {
      URL.revokeObjectURL(objectUrl);
      throw new Error('Media cache cleared');
    }

    if (objectUrlCache.size >= MAX_CACHE_ENTRIES) {
      const oldestKey = objectUrlCache.keys().next().value;
      const oldestUrl = objectUrlCache.get(oldestKey);
      objectUrlCache.delete(oldestKey);
      if (oldestUrl) URL.revokeObjectURL(oldestUrl);
    }

    objectUrlCache.set(url, objectUrl);
    return objectUrl;
  })().finally(() => {
    if (inFlightRequests.get(url) === promise) {
      inFlightRequests.delete(url);
    }
  });

  inFlightRequests.set(url, promise);
  return promise;
}

export function clearMediaCache() {
  cacheEpoch += 1;
  for (const url of objectUrlCache.values()) {
    URL.revokeObjectURL(url);
  }
  objectUrlCache.clear();
  inFlightRequests.clear();
}
