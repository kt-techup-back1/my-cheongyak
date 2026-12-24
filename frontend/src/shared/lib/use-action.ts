import { useCallback, useEffect, useRef, useState } from 'react';

/**
 * 저장·로그인처럼 한 번에 하나만 보내야 하는 요청의 진행 상태와 오류를 관리합니다.
 * 입력값(비밀번호 등)을 요청 캐시에 남기지 않으려고 React Query의 mutation을 쓰지 않습니다.
 */
export function useAction(describe: (error: unknown) => string) {
  const running = useRef(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const latest = useRef(describe);
  useEffect(() => {
    latest.current = describe;
  });

  const run = useCallback(async (action: () => Promise<void>) => {
    if (running.current) return;
    running.current = true;
    setBusy(true);
    setError(undefined);
    try {
      await action();
    } catch (reason) {
      setError(latest.current(reason));
    } finally {
      running.current = false;
      setBusy(false);
    }
  }, []);
  return { busy, error, setError, run };
}
