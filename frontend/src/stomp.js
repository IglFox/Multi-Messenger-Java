import { Client } from '@stomp/stompjs';

export function createStompClient(token, { onMessage, onChatUpdate, onAccountStatus, onPresence, onConnectChange, onAuthError }) {
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  const brokerURL = `${protocol}//${window.location.host}/ws`;

  const client = new Client({
    brokerURL,
    connectHeaders: {
      Authorization: `Bearer ${token}`,
    },
    reconnectDelay: 5000,
    onConnect: () => {
      onConnectChange?.(true);
      client.subscribe('/user/queue/messages', (frame) => {
        try {
          onMessage?.(JSON.parse(frame.body));
        } catch (e) {
          console.error('STOMP message parse error', e);
        }
      });
      client.subscribe('/user/queue/accounts', (frame) => {
        try {
          onAccountStatus?.(JSON.parse(frame.body));
        } catch (e) {
          console.error('STOMP account status parse error', e);
        }
      });
      client.subscribe('/user/queue/presence', (frame) => {
        try {
          onPresence?.(JSON.parse(frame.body));
        } catch (e) {
          console.error('STOMP presence parse error', e);
        }
      });
      client.subscribe('/user/queue/chats', (frame) => {
        try {
          onChatUpdate?.(JSON.parse(frame.body));
        } catch (e) {
          console.error('STOMP chat update parse error', e);
        }
      });
    },
    onStompError: (frame) => {
      onConnectChange?.(false);
      const errText = `${frame?.headers?.message || ''} ${frame?.body || ''}`;
      if (/401|unauth|jwt|expired|denied/i.test(errText)) {
        client.deactivate();
        onAuthError?.();
      }
    },
    onDisconnect: () => onConnectChange?.(false),
    onWebSocketClose: () => onConnectChange?.(false),
  });

  client.activate();
  return client;
}
