import { useForm } from 'react-hook-form';
import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import { isEmailEnabled } from '../../shared/config/runtime';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback } from '../../shared/ui/Feedback';
import { AccountLink } from '../../shared/ui/Links';
import { passwordRules } from './credentials';
import { PasswordField } from './PasswordField';

interface Props {
  token: string;
  onChanged: () => void;
}

export function PasswordResetForm({ token, onChanged }: Props) {
  const { register, handleSubmit, formState } = useForm({ defaultValues: { newPassword: '' } });
  const canResend = isEmailEnabled();
  const { busy, error, run } = useAction((reason) =>
    errorMessage(reason, {
      400: `만료됐거나 이미 사용한 링크입니다.${canResend ? ' 메일을 다시 받아 주세요.' : ''}`,
    }),
  );
  const submit = handleSubmit(({ newPassword }) =>
    run(async () => {
      await request('confirmPasswordReset', { body: { token, newPassword } });
      onChanged();
    }),
  );
  return (
    <form noValidate aria-busy={busy || undefined} onSubmit={(event) => void submit(event)}>
      <PasswordField
        {...register('newPassword', passwordRules)}
        label="새 비밀번호"
        autoComplete="new-password"
        error={formState.errors.newPassword?.message}
      />
      {error && (
        <ErrorFeedback message={error}>
          {canResend && <AccountLink to="/account/password">재설정 메일 다시 받기</AccountLink>}
        </ErrorFeedback>
      )}
      <div className="form-actions">
        <button className="button" type="submit" disabled={busy}>
          비밀번호 바꾸기
        </button>
      </div>
    </form>
  );
}
