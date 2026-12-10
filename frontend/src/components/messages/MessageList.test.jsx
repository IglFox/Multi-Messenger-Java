import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import MessageList from './MessageList.jsx';
import { TooltipProvider } from '../ui/tooltip.jsx';

const baseMessages = [
  {
    id: 1,
    externalMessageId: '1',
    direction: 'INCOMING',
    senderName: 'Bob',
    body: 'Hello',
    sentAt: '2026-01-01T10:00:00Z',
  },
];

function renderMessageList(props = {}) {
  return render(
    <TooltipProvider>
      <MessageList
        chatId={1}
        messages={baseMessages}
        chatTitle="Test Chat"
        chatType="PRIVATE"
        currentUsername="alice"
        onReply={vi.fn()}
        onOpenThread={vi.fn()}
        onForward={vi.fn()}
        {...props}
      />
    </TooltipProvider>
  );
}

describe('MessageList history loading guards', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    Element.prototype.scrollIntoView = vi.fn();
  });

  afterEach(() => {
    cleanup();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it('does not auto-trigger onLoadMore when autoLoadBlocked is true (loadedCount === 0 or IN_PROGRESS)', () => {
    const onLoadMore = vi.fn();
    const { container } = renderMessageList({
      hasMore: true,
      autoLoadBlocked: true,
      onLoadMore,
    });

    const scrollEl = container.querySelector('.message-scroll-container');
    Object.defineProperty(scrollEl, 'scrollTop', { value: 0, configurable: true });
    fireEvent.scroll(scrollEl);
    vi.advanceTimersByTime(1000);

    expect(onLoadMore).not.toHaveBeenCalled();
  });

  it('does not auto-trigger onLoadMore or show manual button when rateLimitUntil is active', () => {
    const onLoadMore = vi.fn();
    const { container } = renderMessageList({
      hasMore: true,
      rateLimitUntil: new Date(Date.now() + 60_000).toISOString(),
      onLoadMore,
    });

    expect(screen.queryByText('Загрузить более ранние сообщения')).toBeNull();

    const scrollEl = container.querySelector('.message-scroll-container');
    Object.defineProperty(scrollEl, 'scrollTop', { value: 0, configurable: true });
    fireEvent.scroll(scrollEl);
    vi.advanceTimersByTime(1000);

    expect(onLoadMore).not.toHaveBeenCalled();
  });

  it('triggers onLoadMore once after scroll debounce when eligible', () => {
    const onLoadMore = vi.fn();
    const { container } = renderMessageList({
      hasMore: true,
      autoLoadBlocked: false,
      rateLimitUntil: null,
      onLoadMore,
    });

    const scrollEl = container.querySelector('.message-scroll-container');
    Object.defineProperty(scrollEl, 'scrollTop', { value: 10, configurable: true });
    fireEvent.scroll(scrollEl);
    vi.advanceTimersByTime(300);

    expect(onLoadMore).toHaveBeenCalledTimes(1);
  });
});
