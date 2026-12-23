import { useForm } from 'react-hook-form';
import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import type { Credentials } from '../../shared/api/types';
import { useAuth } from '../../shared/auth/AuthProvider';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback } from '../../shared/ui/Feedback';
import { emailRules, passwordRules } from './credentials';
import { PasswordField } from './PasswordField';
import { TextField } from '../../shared/ui/TextField';

export function LoginForm({ onSignedIn }: { onSignedIn: () => void }) {
  const { signIn } = useAuth();
  const { register, handleSubmit, formState } = useForm<Credentials>({
    defaultValues: { email: '', password: '' },
  });
  const { errors } = formState;
  const { busy, error, run } = useAction((reason) =>
    errorMessage(reason, { 401: '이메일 또는 비밀번호가 맞지 않습니다.' }),
  );
  const submit = handleSubmit((body) =>
    run(async () => {
      signIn(await request('login', { body }));
      onSignedIn();
    }),
  );
  return (
    <form noValidate aria-busy={busy || undefined} onSubmit={(event) => void submit(event)}>
      <TextField
        {...register('email', emailRules)}
        label="이메일"
        type="email"
        autoComplete="username"
        error={errors.email?.message}
      />
      <PasswordField
        {...register('password', passwordRules)}
        label="비밀번호"
        autoComplete="current-password"
        error={errors.password?.message}
      />
      {error && <ErrorFeedback message={error} />}
      <div className="form-actions">
        <button className="button" type="submit" disabled={busy}>
          로그인
        </button>
      </div>
    </form>
  );
}
