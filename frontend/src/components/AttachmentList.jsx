import { useState } from 'react';
import { Download, FileText, Loader2 } from 'lucide-react';
import { api, getFileDownloadUrl } from '../api.js';

export function formatFileSize(bytes) {
  if (bytes == null || Number.isNaN(Number(bytes))) return '';
  const size = Number(bytes);
  if (size < 1024) return `${size} B`;
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
  if (size < 1024 * 1024 * 1024) return `${(size / (1024 * 1024)).toFixed(1)} MB`;
  return `${(size / (1024 * 1024 * 1024)).toFixed(1)} GB`;
}

export default function AttachmentList({ attachments, onAuthError }) {
  const [downloadingId, setDownloadingId] = useState(null);
  const [downloadError, setDownloadError] = useState('');

  if (!attachments || attachments.length === 0) return null;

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
    <div className="mt-1.5 space-y-1">
      <div className="flex flex-wrap gap-1.5">
        {attachments.map((att) => {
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
      {downloadError && (
        <p className="text-[11px] text-destructive">{downloadError}</p>
      )}
    </div>
  );
}
