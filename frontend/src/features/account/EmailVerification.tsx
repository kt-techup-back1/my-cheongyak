import { useState } from 'react';
import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback } from '../../shared/ui/Feedback';

/** 서버가 발송 결과와 확인 여부를 알려 주지 않으므로, 메일을 보냈다고 단정하지 않습니다. */
export function EmailVerification() {
  const [requested, setRequested] = useState(false);
  const { busy, error, run } = useAction((reason) => errorMessage(reason));
  const send = () =>
    run(async () => {
      setRequested(false);
      await request('requestEmailVerification');
      setRequested(true);
    });
  return (
    <>
      <p>이메일 알림을 받으려면 가입한 이메일이 본인 것인지 확인해야 합니다.</p>
      <button type="button" disabled={busy} onClick={() => void send()}>
        확인 메일 받기
      </button>
      <p role="status">
        {requested &&
          '요청을 받았습니다. 24시간 안에 메일의 링크를 열어 주세요. 이미 확인한 이메일이면 메일이 가지 않습니다.'}
      </p>
      {error && <ErrorFeedback message={error} />}
    </>
  );
}
