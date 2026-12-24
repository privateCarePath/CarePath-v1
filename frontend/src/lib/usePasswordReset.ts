import { useEffect, useState } from 'react';
import { passwordResetByEmail } from '../api/staff';

/** Whether staff can get a new password by email here. Null until the server has said so, or when it can't be asked. */
export function usePasswordReset(): boolean | null {
  const [on, setOn] = useState<boolean | null>(null);
  useEffect(() => {
    let current = true;
    passwordResetByEmail()
      .then((answer) => current && setOn(answer))
      .catch(() => undefined);
    return () => {
      current = false;
    };
  }, []);
  return on;
}
