import { useEffect, useRef, useState } from 'react';
import { Download, Loader2, Mic, Pause, Play } from 'lucide-react';
import { api, getFileDownloadUrl } from '../api.js';
import { fetchMediaObjectUrl } from '../lib/mediaCache.js';
import { formatFileSize } from './AttachmentList.jsx';

const SPEEDS = [1, 1.5, 2];
const WAVE_BARS = [35, 62, 48, 85, 70, 42, 92, 65, 50, 78, 88, 54, 40, 72, 95, 60, 46, 80, 66, 44, 74, 58, 82, 48];

// Module-level coordination so only one voice message plays at a time
let activeAttachmentId = null;
const pauseSubscribers = new Set();

function notifyPlaying(id) {
  activeAttachmentId = id;
  for (const fn of pauseSubscribers) {
    fn(id);
  }
}

function formatTime(sec) {
  if (!Number.isFinite(sec) || sec < 0) return '0:00';
  const total = Math.floor(sec);
  const m = Math.floor(total / 60);
  const s = total % 60;
  return `${m}:${String(s).padStart(2, '0')}`;
}

export default function VoicePlayer({ attachment, onAuthError }) {
  const audioRef = useRef(null);
  const [objectUrl, setObjectUrl] = useState(null);
  const [isLoading, setIsLoading] = useState(false);
  const [isPlaying, setIsPlaying] = useState(false);
  const [currentTime, setCurrentTime] = useState(0);
  const [duration, setDuration] = useState(0);
  const [speedIdx, setSpeedIdx] = useState(0);
  const [error, setError] = useState('');

  const targetUrl = attachment.downloadUrl || getFileDownloadUrl(attachment.id);
  const isVoiceNote =
    /^voice_/i.test(attachment.fileName || '') ||
    /ogg|opus/i.test(attachment.contentType || attachment.fileName || '');

  useEffect(() => {
    const audioEl = audioRef.current;
    const handleOtherPlay = (playingId) => {
      if (playingId !== attachment.id && audioRef.current && !audioRef.current.paused) {
        audioRef.current.pause();
      }
    };
    pauseSubscribers.add(handleOtherPlay);
    return () => {
      pauseSubscribers.delete(handleOtherPlay);
      if (audioEl) {
        audioEl.pause();
      }
    };
  }, [attachment.id]);

  useEffect(() => {
    if (audioRef.current) {
      audioRef.current.playbackRate = SPEEDS[speedIdx];
    }
  }, [speedIdx, objectUrl]);

  async function ensureLoaded() {
    if (objectUrl) return objectUrl;
    setIsLoading(true);
    setError('');
    try {
      const url = await fetchMediaObjectUrl(targetUrl);
      setObjectUrl(url);
      return url;
    } catch (err) {
      if (err?.status === 401 && onAuthError) {
        onAuthError();
        return null;
      }
      setError(err?.message || 'Не удалось загрузить аудио');
      return null;
    } finally {
      setIsLoading(false);
    }
  }

  async function togglePlay() {
    if (isLoading) return;
    const audio = audioRef.current;
    if (objectUrl && audio) {
      if (audio.paused) {
        notifyPlaying(attachment.id);
        await audio.play().catch(() => setError('Формат аудио не поддерживается'));
      } else {
        audio.pause();
      }
      return;
    }

    const url = await ensureLoaded();
    if (!url) return;
    // Wait a tick for <audio src={objectUrl}> to bind
    requestAnimationFrame(() => {
      const el = audioRef.current;
      if (!el) return;
      el.playbackRate = SPEEDS[speedIdx];
      notifyPlaying(attachment.id);
      el.play().catch(() => setError('Формат аудио не поддерживается'));
    });
  }

  function handleSeek(e) {
    const audio = audioRef.current;
    if (!audio || !duration) return;
    const rect = e.currentTarget.getBoundingClientRect();
    const ratio = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
    audio.currentTime = ratio * duration;
    setCurrentTime(audio.currentTime);
  }

  function cycleSpeed() {
    setSpeedIdx((prev) => (prev + 1) % SPEEDS.length);
  }

  async function handleDownload(e) {
    e.stopPropagation();
    try {
      await api.downloadFile(targetUrl, attachment.fileName);
    } catch (err) {
      if (err?.status === 401 && onAuthError) {
        onAuthError();
        return;
      }
      setError(err?.message || 'Не удалось скачать файл');
    }
  }

  const progress = duration > 0 ? Math.min(1, currentTime / duration) : 0;
  const sizeLabel = formatFileSize(attachment.sizeBytes ?? attachment.fileSize);

  return (
    <div className="w-full min-w-[230px] max-w-[310px] rounded-xl border border-border/60 bg-background/45 text-foreground px-2.5 py-2 backdrop-blur-xs">
      {objectUrl && (
        <audio
          ref={audioRef}
          src={objectUrl}
          preload="metadata"
          onLoadedMetadata={(e) => {
            const d = e.currentTarget.duration;
            if (Number.isFinite(d)) setDuration(d);
          }}
          onTimeUpdate={(e) => setCurrentTime(e.currentTarget.currentTime)}
          onPlay={() => setIsPlaying(true)}
          onPause={() => setIsPlaying(false)}
          onEnded={() => {
            setIsPlaying(false);
            setCurrentTime(0);
            if (activeAttachmentId === attachment.id) {
              activeAttachmentId = null;
            }
          }}
          onError={() => {
            setIsPlaying(false);
            setError('Ошибка воспроизведения');
          }}
        />
      )}

      <div className="flex items-center gap-2.5">
        <button
          type="button"
          onClick={togglePlay}
          disabled={isLoading}
          title={isPlaying ? 'Пауза' : 'Воспроизвести'}
          className="h-9 w-9 rounded-full bg-primary text-primary-foreground flex items-center justify-center shrink-0 shadow-xs hover:opacity-90 transition cursor-pointer disabled:opacity-60"
        >
          {isLoading ? (
            <Loader2 className="h-4 w-4 animate-spin" />
          ) : isPlaying ? (
            <Pause className="h-4 w-4 fill-current" />
          ) : (
            <Play className="h-4 w-4 fill-current translate-x-[1px]" />
          )}
        </button>

        <div className="flex-1 min-w-0">
          <div
            role="slider"
            tabIndex={0}
            aria-label="Позиция воспроизведения"
            aria-valuemin={0}
            aria-valuemax={Math.round(duration)}
            aria-valuenow={Math.round(currentTime)}
            onClick={handleSeek}
            className="h-6 flex items-center gap-[2px] cursor-pointer select-none"
          >
            {WAVE_BARS.map((heightPct, idx) => {
              const barRatio = (idx + 0.5) / WAVE_BARS.length;
              const active = barRatio <= progress;
              return (
                <span
                  key={idx}
                  style={{ height: `${heightPct}%` }}
                  className={`flex-1 rounded-full transition-colors ${
                    active ? 'bg-primary' : 'bg-muted-foreground/30'
                  }`}
                />
              );
            })}
          </div>

          <div className="flex items-center justify-between gap-2 text-[11px] text-muted-foreground mt-0.5">
            <span className="inline-flex items-center gap-1 truncate">
              {isVoiceNote && <Mic className="h-3 w-3 shrink-0 text-primary" />}
              {duration > 0 ? (
                <span className="tabular-nums">
                  {formatTime(currentTime)} / {formatTime(duration)}
                </span>
              ) : (
                <span className="truncate">
                  {isVoiceNote ? 'Голосовое' : attachment.fileName || 'Аудио'}
                  {sizeLabel ? ` · ${sizeLabel}` : ''}
                </span>
              )}
            </span>

            <div className="flex items-center gap-1 shrink-0">
              <button
                type="button"
                onClick={cycleSpeed}
                title="Скорость воспроизведения"
                className="rounded px-1.5 py-0.5 text-[10px] font-semibold bg-muted/70 hover:bg-muted text-foreground transition cursor-pointer tabular-nums"
              >
                {SPEEDS[speedIdx]}×
              </button>
              <button
                type="button"
                onClick={handleDownload}
                title={`Скачать ${attachment.fileName || 'аудио'}`}
                className="rounded p-0.5 hover:bg-muted text-muted-foreground hover:text-foreground transition cursor-pointer"
              >
                <Download className="h-3 w-3" />
              </button>
            </div>
          </div>
        </div>
      </div>

      {error && <p className="text-[11px] text-destructive mt-1">{error}</p>}
    </div>
  );
}
