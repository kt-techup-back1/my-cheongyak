import { useId } from 'react';
import { useForm, type UseFormRegisterReturn } from 'react-hook-form';
import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import type { Credentials } from '../../shared/api/types';
import { useAuth } from '../../shared/auth/AuthProvider';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback } from '../../shared/ui/Feedback';
import { PrivacyLink } from '../../shared/ui/Links';
import { TextField } from '../../shared/ui/TextField';
import { emailRules, passwordRules } from './credentials';
import { PasswordField } from './PasswordField';

interface ChoiceProps {
  title: string;
  field: UseFormRegisterReturn;
  error?: string;
}

/** 수신 여부는 사용자가 직접 골라야 하므로 미리 선택해 두지 않습니다. */
function NotificationChoice({ title, field, error }: ChoiceProps) {
  const id = useId();
  return (
    <div
      className="choice-field"
      role="radiogroup"
      aria-labelledby={id}
      aria-describedby={error ? `${id}-error` : undefined}
    >
      <p id={id}>{title}</p>
      <div className="choice-options">
        <label>
          <input {...field} type="radio" value="yes" />
          받을게요
        </label>
        <label>
          <input {...field} type="radio" value="no" />
          받지 않을게요
        </label>
      </div>
      {error && (
        <p id={`${id}-error`} className="field-error">
          {error}
        </p>
      )}
    </div>
  );
}

interface Values extends Credentials {
  inApp: 'yes' | 'no' | null;
  byEmail: 'yes' | 'no' | null;
}

interface Props {
  /** 다음 화면으로 옮길 때까지 기다린 뒤 로그인 상태를 바꿉니다. 로그인까지 됐는지 알려 줍니다. */
  onJoined: (signedIn: boolean) => void | Promise<void>;
}

export function SignUpForm({ onJoined }: Props) {
  const { signIn } = useAuth();
  const { register, handleSubmit, formState } = useForm<Values>({
    defaultValues: { email: '', password: '', inApp: null, byEmail: null },
  });
  const { errors } = formState;
  const { busy, error, run } = useAction((reason) =>
    errorMessage(reason, { 409: '이미 가입된 이메일입니다. 로그인해 주세요.' }),
  );
  const submit = handleSubmit(({ email, password, inApp, byEmail }) =>
    run(async () => {
      await request('signUp', {
        body: {
          email,
          password,
          notificationChoice: { inApp: inApp === 'yes', email: byEmail === 'yes' },
        },
      });
      // 계정은 만들어졌으므로 로그인만 실패하면 가입 실패로 알리지 않고 로그인 화면으로 보냅니다.
      const token = await request('login', { body: { email, password } }).catch(() => null);
      await onJoined(token !== null);
      if (token) signIn(token);
    }),
  );
  const required = { required: '받을지 골라 주세요.' };
  return (
    <form noValidate aria-busy={busy || undefined} onSubmit={(event) => void submit(event)}>
      <TextField
        {...register('email', emailRules)}
        label="이메일"
        type="email"
        autoComplete="username"
        hint="로그인과 비밀번호 재설정에 씁니다."
        error={errors.email?.message}
      />
      <PasswordField
        {...register('password', passwordRules)}
        label="비밀번호"
        autoComplete="new-password"
        error={errors.password?.message}
      />
      <NotificationChoice
        title="화면 안 알림"
        field={register('inApp', required)}
        error={errors.inApp?.message}
      />
      <NotificationChoice
        title="이메일 알림"
        field={register('byEmail', required)}
        error={errors.byEmail?.message}
      />
      <p>이메일 알림은 가입 뒤 이메일 소유를 확인해야 보냅니다.</p>
      <p>
        가입하면 계정을 만드는 데 필요한 정보를 저장합니다. <PrivacyLink />
      </p>
      {error && <ErrorFeedback message={error} />}
      <div className="form-actions">
        <button className="button" type="submit" disabled={busy}>
          가입하기
        </button>
      </div>
    </form>
  );
}
