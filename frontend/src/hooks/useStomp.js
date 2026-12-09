import { useEffect, useRef, useState } from 'react';
import { createStompClient } from '../stomp.js';

export function useStomp(token, handlers) {
  const [connected, setConnected] = useState(false);
  const handlersRef = useRef(handlers);

  useEffect(() => {
    handlersRef.current = handlers;
  });

  useEffect(() => {
    if (!token) return;

    const stomp = createStompClient(token, {
      onConnectChange: setConnected,
      onAuthError: () => handlersRef.current?.onAuthError?.(),
      onAccountStatus: (evt) => handlersRef.current?.onAccountStatus?.(evt),
      onPresence: (evt) => handlersRef.current?.onPresence?.(evt),
      onChatUpdate: (evt) => handlersRef.current?.onChatUpdate?.(evt),
      onMessage: (evt) => handlersRef.current?.onMessage?.(evt),
    });

    return () => {
      stomp.deactivate();
      setConnected(false);
    };
  }, [token]);

  return { wsConnected: Boolean(token) && connected };
}
