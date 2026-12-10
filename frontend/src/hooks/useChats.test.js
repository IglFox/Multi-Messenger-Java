import { act, renderHook, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { useChats } from './useChats.js';

vi.mock('../api.js', () => ({
  api: {
    listAccounts: vi.fn(),
    listChats: vi.fn(),
    syncAccount: vi.fn(() => Promise.resolve()),
    getMessages: vi.fn(),
    loadChatHistory: vi.fn(),
    markChatAsRead: vi.fn(() => Promise.resolve()),
    searchMessages: vi.fn(),
    sendMessage: vi.fn(),
    uploadFile: vi.fn(),
    editMessage: vi.fn(),
    deleteMessage: vi.fn(),
    updateAccountPresence: vi.fn(),
    forwardMessage: vi.fn(),
  },
}));

describe('useChats', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  function setupHook() {
    const auth = { token: 'jwt-1', user: { id: 1, username: 'alice' } };
    const sessionEpochRef = { current: 1 };
    const syncedTokenRef = { current: 'jwt-1' };
    const onUnauthorized = vi.fn();
    return renderHook(() =>
      useChats({
        auth,
        sessionEpochRef,
        syncedTokenRef,
        onUnauthorized,
      })
    );
  }

  it('deduplicates incoming STOMP message and moves chat to top by lastMessageAt', async () => {
    const { api } = await import('../api.js');
    const chat1 = {
      id: 101,
      accountId: 1,
      title: 'Older chat',
      lastMessageAt: '2026-01-01T10:00:00Z',
      historyFullySynced: true,
    };
    const chat2 = {
      id: 102,
      accountId: 1,
      title: 'Active chat',
      lastMessageAt: '2026-01-01T09:00:00Z',
      historyFullySynced: true,
    };

    api.listAccounts.mockResolvedValue([{ id: 1, status: 'ACTIVE' }]);
    api.listChats.mockResolvedValue([chat1, chat2]);
    // getMessages returns newest-first
    api.getMessages.mockResolvedValue([
      {
        id: 500,
        chatId: 102,
        externalMessageId: 'ext-500',
        body: 'Initial',
        direction: 'OUTGOING',
        sentAt: '2026-01-01T09:00:00Z',
      },
    ]);

    const { result } = setupHook();
    await waitFor(() => expect(result.current.allChats).toHaveLength(2));

    act(() => {
      result.current.setSelectedChat(chat2);
    });
    await waitFor(() => expect(result.current.messages).toHaveLength(1));

    // Echo of existing message by externalMessageId should update in place without duplicating
    act(() => {
      result.current.stompHandlers.onMessage({
        id: 500,
        chatId: 102,
        externalMessageId: 'ext-500',
        body: 'Initial (synced)',
        direction: 'OUTGOING',
        sentAt: '2026-01-01T09:00:00Z',
      });
    });

    expect(result.current.messages).toHaveLength(1);
    expect(result.current.messages[0].body).toBe('Initial (synced)');

    // New incoming message in chat 102 should append and promote chat 102 above chat 101
    act(() => {
      result.current.stompHandlers.onMessage({
        id: 501,
        chatId: 102,
        externalMessageId: 'ext-501',
        body: 'Hello world',
        direction: 'INCOMING',
        sentAt: '2026-01-01T12:00:00Z',
      });
    });

    expect(result.current.messages).toHaveLength(2);
    expect(result.current.allChats[0].id).toBe(102);
    expect(result.current.allChats[0].lastMessagePreview).toBe('Hello world');
  });

  it('merges older history batch without duplicates and handles chat switching', async () => {
    const { api } = await import('../api.js');
    const chatA = { id: 201, accountId: 1, title: 'Chat A', historyFullySynced: false };
    const chatB = { id: 202, accountId: 1, title: 'Chat B', historyFullySynced: true };

    api.listAccounts.mockResolvedValue([{ id: 1, status: 'ACTIVE' }]);
    api.listChats.mockResolvedValue([chatA, chatB]);
    api.getMessages.mockImplementation(async (chatId, _limit, before) => {
      if (chatId === 201 && !before) {
        return [
          { id: 2, chatId: 201, externalMessageId: 'e2', body: 'Msg 2', sentAt: '2026-01-01T10:02:00Z' },
          { id: 1, chatId: 201, externalMessageId: 'e1', body: 'Msg 1', sentAt: '2026-01-01T10:01:00Z' },
        ];
      }
      if (chatId === 201 && before) {
        // Includes duplicate id=1 plus older id=0
        return [
          { id: 1, chatId: 201, externalMessageId: 'e1', body: 'Msg 1', sentAt: '2026-01-01T10:01:00Z' },
          { id: 0, chatId: 201, externalMessageId: 'e0', body: 'Msg 0', sentAt: '2026-01-01T10:00:00Z' },
        ];
      }
      if (chatId === 202) {
        return [{ id: 99, chatId: 202, externalMessageId: 'e99', body: 'Chat B msg', sentAt: '2026-01-01T11:00:00Z' }];
      }
      return [];
    });

    const { result } = setupHook();
    await waitFor(() => expect(result.current.allChats).toHaveLength(2));

    act(() => {
      result.current.setSelectedChat(chatA);
    });
    await waitFor(() => expect(result.current.messages.map((m) => m.id)).toEqual([1, 2]));

    await act(async () => {
      await result.current.handleLoadOlder();
    });
    expect(result.current.messages.map((m) => m.id)).toEqual([0, 1, 2]);

    // Switch to chat B and verify messages belong to chat B
    act(() => {
      result.current.setSelectedChat(chatB);
    });
    await waitFor(() => expect(result.current.messages.map((m) => m.id)).toEqual([99]));

    // STOMP message for chat A must not pollute chat B feed
    act(() => {
      result.current.stompHandlers.onMessage({
        id: 3,
        chatId: 201,
        externalMessageId: 'e3',
        body: 'In chat A',
        direction: 'INCOMING',
        sentAt: '2026-01-01T12:00:00Z',
      });
    });
    expect(result.current.messages.map((m) => m.id)).toEqual([99]);
    expect(result.current.unreadChatIds.has(201)).toBe(true);
  });
});
