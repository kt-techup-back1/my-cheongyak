import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback } from '../../shared/ui/Feedback';
import { TextField } from '../../shared/ui/TextField';
import { emailRules } from './credentials';

/** 서버처럼 가입 여부를 알리지 않습니다. */
export function PasswordResetRequest() {
  const [requested, setRequested] = useState(false);
  const { register, handleSubmit, formState } = useForm({ defaultValues: { email: '' } });
  const { busy, error, run } = useAction((reason) => errorMessage(reason));
  const submit = handleSubmit((body) =>
    run(async () => {
      setRequested(false);
      await request('requestPasswordReset', { body });
      setRequested(true);
    }),
  );
  return (
    <form noValidate aria-busy={busy || undefined} onSubmit={(event) => void submit(event)}>
      <TextField
        {...register('email', emailRules)}
        label="이메일"
        type="email"
        autoComplete="username"
        error={formState.errors.email?.message}
      />
      {error && <ErrorFeedback message={error} />}
      <div className="form-actions">
        <button className="button" type="submit" disabled={busy}>
          재설정 메일 받기
        </button>
      </div>
      <p role="status">
        {requested &&
          '가입된 이메일이면 재설정 메일을 보냅니다. 30분 안에 메일의 링크를 열어 주세요. 새로 요청하면 앞서 받은 링크는 쓸 수 없습니다.'}
      </p>
    </form>
  );
}
