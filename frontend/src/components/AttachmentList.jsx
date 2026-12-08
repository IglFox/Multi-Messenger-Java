import { useEffect, useRef, useState } from 'react';
import { Download, FileText, ImageIcon, Loader2, Maximize2 } from 'lucide-react';
import { api, getFileDownloadUrl } from '../api.js';
import { fetchMediaObjectUrl } from '../lib/mediaCache.js';
import { Dialog, DialogContent } from './ui/dialog.jsx';
import VoicePlayer from './VoicePlayer.jsx';

export function formatFileSize(bytes) {
  if (bytes == null || Number.isNaN(Number(bytes))) return '';
  const size = Number(bytes);
  if (size < 1024) return `${size} B`;
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
  if (size < 1024 * 1024 * 1024) return `${(size / (1024 * 1024)).toFixed(1)} MB`;
  return `${(size / (1024 * 1024 * 1024)).toFixed(1)} GB`;
}

function isImageAttachment(att) {
  const mime = (att?.contentType || '').toLowerCase();
  if (mime.startsWith('image/')) return true;
  return /\.(png|jpe?g|gif|webp|bmp|avif)$/i.test(att?.fileName || '');
}

function isAudioAttachment(att) {
  const mime = (att?.contentType || '').toLowerCase();
  if (mime.startsWith('audio/')) return true;
  return /\.(ogg|oga|opus|mp3|wav|m4a|aac|flac|webm)$/i.test(att?.fileName || '');
}

function ImagePreview({ attachment, onAuthError, onOpenLightbox }) {
  const containerRef = useRef(null);
  const [objectUrl, setObjectUrl] = useState(null);
  const [isVisible, setIsVisible] = useState(false);
  const [failed, setFailed] = useState(false);

  const targetUrl = attachment.downloadUrl || getFileDownloadUrl(attachment.id);

  useEffect(() => {
    const el = containerRef.current;
    if (!el) return;
    if (typeof IntersectionObserver === 'undefined') {
      setIsVisible(true);
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          setIsVisible(true);
          observer.disconnect();
        }
      },
      { rootMargin: '250px' }
    );
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    if (!isVisible || objectUrl || failed) return;
    let cancelled = false;
    fetchMediaObjectUrl(targetUrl)
      .then((url) => {
        if (!cancelled) setObjectUrl(url);
      })
      .catch((err) => {
        if (cancelled) return;
        if (err?.status === 401 && onAuthError) {
          onAuthError();
          return;
        }
        setFailed(true);
      });
    return () => {
      cancelled = true;
    };
  }, [isVisible, targetUrl, objectUrl, failed, onAuthError]);

  if (failed) {
    return (
      <div className="inline-flex items-center gap-1.5 rounded-lg border border-border bg-muted/40 px-2.5 py-1.5 text-xs text-muted-foreground">
        <ImageIcon className="h-3.5 w-3.5 shrink-0" />
        <span className="truncate max-w-[180px]">{attachment.fileName || 'Изображение'}</span>
      </div>
    );
  }

  return (
    <div ref={containerRef} className="relative group/img overflow-hidden rounded-xl border border-border/50 bg-muted/30">
      {objectUrl ? (
        <button
          type="button"
          onClick={() => onOpenLightbox({ attachment, objectUrl })}
          className="block relative cursor-pointer focus:outline-none"
          title="Открыть изображение"
        >
          <img
            src={objectUrl}
            alt={attachment.fileName || 'Изображение'}
            className="max-h-[260px] max-w-[280px] sm:max-w-[320px] w-auto h-auto object-cover block"
          />
          <span className="opacity-0 group-hover/img:opacity-100 transition-opacity absolute top-2 right-2 rounded-full bg-black/55 text-white p-1.5">
            <Maximize2 className="h-3.5 w-3.5" />
          </span>
        </button>
      ) : (
        <div className="h-36 w-52 flex items-center justify-center text-muted-foreground">
          <Loader2 className="h-5 w-5 animate-spin opacity-60" />
        </div>
      )}
    </div>
  );
}

export default function AttachmentList({ attachments, onAuthError }) {
  const [downloadingId, setDownloadingId] = useState(null);
  const [downloadError, setDownloadError] = useState('');
  const [lightbox, setLightbox] = useState(null);

  if (!attachments || attachments.length === 0) return null;

  const images = [];
  const audios = [];
  const files = [];

  for (const att of attachments) {
    if (isImageAttachment(att)) {
      images.push(att);
    } else if (isAudioAttachment(att)) {
      audios.push(att);
    } else {
      files.push(att);
    }
  }

  async function handleDownload(att) {
    if (downloadingId === att.id) return;
    setDownloadingId(att.id);
    setDownloadError('');
    try {
      const target = att.downloadUrl || getFileDownloadUrl(att.id);
      await api.downloadFile(target, att.fileName);
    } catch (err) {
      if (err?.status === 401 && onAuthError) {
        onAuthError();
        return;
      }
      setDownloadError(err?.message || 'Не удалось скачать файл');
    } finally {
      setDownloadingId(null);
    }
  }

  return (
    <div className="mt-1.5 space-y-1.5">
      {images.length > 0 && (
        <div className="flex flex-wrap gap-1.5">
          {images.map((att) => (
            <ImagePreview
              key={att.id}
              attachment={att}
              onAuthError={onAuthError}
              onOpenLightbox={setLightbox}
            />
          ))}
        </div>
      )}

      {audios.length > 0 && (
        <div className="flex flex-col gap-1.5">
          {audios.map((att) => (
            <VoicePlayer key={att.id} attachment={att} onAuthError={onAuthError} />
          ))}
        </div>
      )}

      {files.length > 0 && (
        <div className="flex flex-wrap gap-1.5">
          {files.map((att) => {
            const isDownloading = downloadingId === att.id;
            const sizeLabel = formatFileSize(att.sizeBytes ?? att.fileSize);
            return (
              <button
                key={att.id}
                type="button"
                onClick={() => handleDownload(att)}
                disabled={isDownloading}
                title={`Скачать ${att.fileName || 'файл'}`}
                className="inline-flex items-center gap-2 rounded-lg border border-border bg-muted/40 hover:bg-muted/80 px-2.5 py-1.5 text-xs text-foreground transition cursor-pointer disabled:opacity-60 max-w-full"
              >
                <FileText className="h-3.5 w-3.5 text-primary shrink-0" />
                <span className="font-medium truncate max-w-[180px]">
                  {att.fileName || 'Файл'}
                </span>
                {sizeLabel && (
                  <span className="text-[11px] text-muted-foreground shrink-0">
                    {sizeLabel}
                  </span>
                )}
                {isDownloading ? (
                  <Loader2 className="h-3.5 w-3.5 animate-spin text-muted-foreground shrink-0" />
                ) : (
                  <Download className="h-3.5 w-3.5 text-muted-foreground shrink-0" />
                )}
              </button>
            );
          })}
        </div>
      )}

      {downloadError && (
        <p className="text-[11px] text-destructive">{downloadError}</p>
      )}

      <Dialog open={Boolean(lightbox)} onOpenChange={(open) => !open && setLightbox(null)}>
        {lightbox && (
          <DialogContent
            title={lightbox.attachment.fileName || 'Изображение'}
            description={formatFileSize(lightbox.attachment.sizeBytes ?? lightbox.attachment.fileSize) || undefined}
            className="max-w-4xl"
          >
            <div className="p-3 sm:p-4 flex flex-col items-center gap-3 bg-black/30">
              <img
                src={lightbox.objectUrl}
                alt={lightbox.attachment.fileName || 'Изображение'}
                className="max-h-[75vh] max-w-full w-auto h-auto rounded-lg object-contain"
              />
              <div className="w-full flex justify-end">
                <button
                  type="button"
                  onClick={() => handleDownload(lightbox.attachment)}
                  disabled={downloadingId === lightbox.attachment.id}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-border bg-secondary px-3 py-1.5 text-xs font-medium text-secondary-foreground hover:bg-secondary/80 transition cursor-pointer disabled:opacity-60"
                >
                  <Download className="h-3.5 w-3.5" />
                  Скачать оригинал
                </button>
              </div>
            </div>
          </DialogContent>
        )}
      </Dialog>
    </div>
  );
}
