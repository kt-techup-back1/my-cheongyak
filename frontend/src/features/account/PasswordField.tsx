import { useState, type ComponentProps } from 'react';
import { TextField } from '../../shared/ui/TextField';

type Props = Omit<ComponentProps<typeof TextField>, 'type'>;

export function PasswordField(props: Props) {
  const [shown, setShown] = useState(false);
  return (
    <div className="password-field">
      <TextField {...props} type={shown ? 'text' : 'password'} />
      <button type="button" aria-pressed={shown} onClick={() => setShown(!shown)}>
        비밀번호 표시
      </button>
    </div>
  );
}
