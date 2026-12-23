import type { ReactNode } from 'react';

export function ErrorFeedback({ message, children }: { message: string; children?: ReactNode }) {
  return (
    <div className="feedback" data-tone="error">
      <p role="alert">{message}</p>
      {children}
    </div>
  );
}

export function LoadingRows() {
  return (
    <div className="skeleton-list" aria-hidden="true">
      <div className="skeleton-row" />
      <div className="skeleton-row" />
      <div className="skeleton-row" />
    </div>
  );
}
