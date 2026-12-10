import { act, renderHook } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { useAccounts } from './useAccounts.js';

vi.mock('../api.js', () => ({
  api: {
    listAccounts: vi.fn(() => Promise.resolve([])),
    updateAccountPresence: vi.fn(() => Promise.resolve(null)),
  },
}));

describe('useAccounts', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('updates status and rateLimitUntil on /user/queue/accounts STOMP events', () => {
    const sessionEpochRef = { current: 1 };
    const futureIso = new Date(Date.now() + 60_000).toISOString();

    const { result, rerender } = renderHook(
      ({ activeAccountId }) =>
        useAccounts({
          sessionEpochRef,
          onUnauthorized: vi.fn(),
          activeAccountId,
        }),
      { initialProps: { activeAccountId: 10 } }
    );

    act(() => {
      result.current.setAccounts([
        { id: 10, provider: 'TELEGRAM', status: 'ACTIVE', selfPresence: 'ONLINE', rateLimitUntil: null },
        { id: 20, provider: 'MATTERMOST', status: 'ACTIVE', selfPresence: 'ONLINE', rateLimitUntil: null },
      ]);
    });

    act(() => {
      result.current.handleStompAccountStatus({
        accountId: 10,
        status: 'RATE_LIMITED',
        selfPresence: 'AWAY',
        rateLimitUntil: futureIso,
        rateLimitReason: 'FLOOD_WAIT',
      });
    });

    const updated = result.current.accounts.find((a) => a.id === 10);
    expect(updated.status).toBe('RATE_LIMITED');
    expect(updated.selfPresence).toBe('AWAY');
    expect(updated.rateLimitUntil).toBe(futureIso);
    expect(updated.rateLimitReason).toBe('FLOOD_WAIT');
    expect(result.current.activeRateLimitUntil).toBe(futureIso);

    rerender({ activeAccountId: 20 });
    expect(result.current.activeRateLimitUntil).toBeNull();
  });

  it('refreshes accounts from API when STOMP event has no accountId', async () => {
    const { api } = await import('../api.js');
    api.listAccounts.mockResolvedValueOnce([
      { id: 10, provider: 'TELEGRAM', status: 'ACTIVE', rateLimitUntil: null },
    ]);

    const sessionEpochRef = { current: 1 };
    const { result } = renderHook(() =>
      useAccounts({ sessionEpochRef, onUnauthorized: vi.fn() })
    );

    await act(async () => {
      result.current.handleStompAccountStatus({});
      await Promise.resolve();
    });

    expect(api.listAccounts).toHaveBeenCalledTimes(1);
    expect(result.current.accounts).toHaveLength(1);
    expect(result.current.accounts[0].id).toBe(10);
  });
});
