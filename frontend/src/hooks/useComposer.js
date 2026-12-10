import { useCallback, useEffect, useState } from 'react';

export function useComposer({
  selectedChat,
  activeThread,
  sendMessageWithAttachments,
  onClearError,
  onUnauthorized,
}) {
  const [draftBody, setDraftBody] = useState('');
  const [draftSubject, setDraftSubject] = useState('');
  const [draftAttachments, setDraftAttachments] = useState([]);
  const [isSending, setIsSending] = useState(false);
  const [sendError, setSendError] = useState('');
  const [threadDraftBody, setThreadDraftBody] = useState('');
  const [threadDraftAttachments, setThreadDraftAttachments] = useState([]);
  const [isThreadSending, setIsThreadSending] = useState(false);
  const [threadSendError, setThreadSendError] = useState('');
  const [replyingTo, setReplyingTo] = useState(null);

  const resetComposer = useCallback(() => {
    setDraftBody('');
    setDraftSubject('');
    setDraftAttachments([]);
    setIsSending(false);
    setSendError('');
    setThreadDraftBody('');
    setThreadDraftAttachments([]);
    setIsThreadSending(false);
    setThreadSendError('');
    setReplyingTo(null);
  }, []);

  useEffect(() => {
    setReplyingTo(null);
    setDraftAttachments([]);
    setSendError('');
    setThreadDraftBody('');
    setThreadDraftAttachments([]);
    setThreadSendError('');
    setDraftSubject('');
  }, [selectedChat?.id]);

  const handleSend = useCallback(
    async (e) => {
      e.preventDefault();
      if (!selectedChat || !draftBody.trim() || isSending) return;
      onClearError?.();
      setSendError('');
      setIsSending(true);
      try {
        const body = draftBody.trim();
        const subject =
          selectedChat.type === 'EMAIL_THREAD'
            ? draftSubject.trim() || replyingTo?.subject || null
            : null;
        const replyToMessageId = replyingTo?.id ?? null;
        const uploadErr = await sendMessageWithAttachments({
          chatId: selectedChat.id,
          body,
          subject,
          replyToMessageId,
          files: draftAttachments,
        });
        setDraftBody('');
        setDraftSubject('');
        setDraftAttachments([]);
        setReplyingTo(null);
        if (uploadErr) {
          setSendError(uploadErr);
        }
      } catch (err) {
        if (err?.status === 401) {
          onUnauthorized?.();
        } else {
          setSendError(err?.message || 'Ошибка отправки сообщения');
        }
      } finally {
        setIsSending(false);
      }
    },
    [selectedChat, draftBody, isSending, draftSubject, replyingTo, draftAttachments, sendMessageWithAttachments, onClearError, onUnauthorized]
  );

  const handleThreadSend = useCallback(
    async (e) => {
      e.preventDefault();
      if (!selectedChat || !activeThread || !threadDraftBody.trim() || isThreadSending) return;
      onClearError?.();
      setThreadSendError('');
      setIsThreadSending(true);
      try {
        const body = threadDraftBody.trim();
        const subject =
          selectedChat.type === 'EMAIL_THREAD' ? activeThread.subject || null : null;
        const uploadErr = await sendMessageWithAttachments({
          chatId: selectedChat.id,
          body,
          subject,
          replyToMessageId: activeThread.id,
          files: threadDraftAttachments,
        });
        setThreadDraftBody('');
        setThreadDraftAttachments([]);
        if (uploadErr) {
          setThreadSendError(uploadErr);
        }
      } catch (err) {
        if (err?.status === 401) {
          onUnauthorized?.();
        } else {
          setThreadSendError(err?.message || 'Ошибка отправки ответа');
        }
      } finally {
        setIsThreadSending(false);
      }
    },
    [selectedChat, activeThread, threadDraftBody, isThreadSending, threadDraftAttachments, sendMessageWithAttachments, onClearError, onUnauthorized]
  );

  return {
    draftBody,
    setDraftBody,
    draftSubject,
    setDraftSubject,
    draftAttachments,
    setDraftAttachments,
    isSending,
    sendError,
    threadDraftBody,
    setThreadDraftBody,
    threadDraftAttachments,
    setThreadDraftAttachments,
    isThreadSending,
    threadSendError,
    replyingTo,
    setReplyingTo,
    handleSend,
    handleThreadSend,
    resetComposer,
  };
}
