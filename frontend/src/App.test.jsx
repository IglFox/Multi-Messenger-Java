import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import App from './App.jsx';

vi.mock('./stomp.js', () => ({
  createStompClient: vi.fn(() => ({ deactivate: vi.fn() })),
}));

vi.mock('./api.js', () => ({
  getSavedAuth: vi.fn(() => null),
  clearAuth: vi.fn(),
  api: {
    listAccounts: vi.fn(() => Promise.resolve([])),
    listChats: vi.fn(() => Promise.resolve([])),
    reportActivity: vi.fn(() => Promise.resolve()),
    syncAccount: vi.fn(() => Promise.resolve()),
  },
}));

describe('App smoke tests', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('renders AuthView when user is not authenticated', () => {
    render(<App />);
    expect(screen.getAllByText('Multi-Messenger').length).toBeGreaterThan(0);
    expect(screen.getByRole('button', { name: 'Войти' })).toBeTruthy();
  });

  it('renders main shell when user is authenticated', async () => {
    const { getSavedAuth } = await import('./api.js');
    getSavedAuth.mockReturnValue({
      token: 'test-jwt',
      user: { id: 1, username: 'alice' },
    });

    render(<App />);
    expect(await screen.findByText('Выберите канал или диалог')).toBeTruthy();
  });
});
