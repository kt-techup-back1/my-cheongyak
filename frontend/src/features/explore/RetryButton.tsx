import { useEffect, useState, type ReactNode } from 'react';
import { ApiError } from '../../shared/api/errors';

interface Props {
  error: unknown;
  onRetry: () => void;
  children?: ReactNode;
}

/** 요청 제한(429)이면 서버가 알려 준 시간이 지난 뒤에 누를 수 있습니다. 스스로 다시 보내지 않습니다. */
export function RetryButton({ error, onRetry, children = '목록 다시 조회' }: Props) {
  const wait = error instanceof ApiError ? (error.retryAfterSeconds ?? 0) : 0;
  const [waiting, setWaiting] = useState(wait > 0);
  useEffect(() => {
    if (!wait) return;
    const timer = setTimeout(() => setWaiting(false), wait * 1000);
    return () => clearTimeout(timer);
  }, [wait]);
  return (
    <button type="button" disabled={waiting} onClick={onRetry}>
      {children}
    </button>
  );
}
