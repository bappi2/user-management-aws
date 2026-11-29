import { useEffect, useState, type FormEvent } from 'react';
import { ApiError, getProfile, updateProfile, type FieldError, type Profile } from '../api';

type ErrorState = {
  message: string | null;
  requestId: string | null;
  fieldErrors: FieldError[];
  sessionExpired: boolean;
};

const NO_ERROR: ErrorState = { message: null, requestId: null, fieldErrors: [], sessionExpired: false };

/** Turn anything thrown into what the screen should show. */
function toErrorState(e: unknown): ErrorState {
  if (e instanceof ApiError) {
    if (e.isAuthError) {
      return { ...NO_ERROR, sessionExpired: true };
    }
    return {
      message: e.problem?.title ?? `Request failed (HTTP ${e.status})`,
      requestId: e.problem?.requestId ?? null,
      fieldErrors: e.problem?.errors ?? [],
      sessionExpired: false,
    };
  }
  return { ...NO_ERROR, message: e instanceof Error ? e.message : String(e) };
}

/** The messages for one input, matched by the JSON field name the API reports. */
function errorsFor(fieldErrors: FieldError[], field: string): FieldError[] {
  return fieldErrors.filter((fieldError) => fieldError.field === field);
}

type Props = {
  onSessionExpired: () => void;
};

export function ProfileForm({ onSessionExpired }: Props) {
  const [profile, setProfile] = useState<Profile | null>(null);
  const [firstName, setFirstName] = useState('');
  const [lastName, setLastName] = useState('');
  const [errorState, setErrorState] = useState<ErrorState>(NO_ERROR);
  const [saved, setSaved] = useState(false);
  const [busy, setBusy] = useState(false);

  // Load the profile once, when the page appears
  useEffect(() => {
    let active = true;
    getProfile()
      .then((loaded) => {
        if (active) {
          setProfile(loaded);
          setFirstName(loaded.firstName);
          setLastName(loaded.lastName);
        }
      })
      .catch((e) => {
        if (active) {
          setErrorState(toErrorState(e));
        }
      });
    return () => {
      active = false;
    };
  }, []);

  // Token rejected (401/403) → tell the parent to sign out
  useEffect(() => {
    if (errorState.sessionExpired) {
      onSessionExpired();
    }
  }, [errorState.sessionExpired, onSessionExpired]);

  async function handleSave(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setErrorState(NO_ERROR);
    setSaved(false);
    setBusy(true);
    try {
      await updateProfile({ firstName, lastName });
      setProfile(await getProfile());   // read back what the server stored
      setSaved(true);
    } catch (e) {
      setErrorState(toErrorState(e));
    } finally {
      setBusy(false);
    }
  }

  if (!profile && !errorState.message) {
    return <p className="hint">Loading profile…</p>;
  }

  const firstNameErrors = errorsFor(errorState.fieldErrors, 'firstName');
  const lastNameErrors = errorsFor(errorState.fieldErrors, 'lastName');

  return (
    <form className="form" onSubmit={handleSave}>
      <h2>Your profile</h2>
      {profile && <p className="hint">Email: {profile.email} · id: {profile.id}</p>}

      {/* No `required` here on purpose: lets you see the API's own validation in action */}
      <label>
        First name
        <input value={firstName} onChange={(e) => setFirstName(e.target.value)} autoComplete="given-name"
               aria-invalid={firstNameErrors.length > 0} />
      </label>
      {firstNameErrors.map((fieldError) => (
        <p key={fieldError.code} className="error">{fieldError.message}</p>
      ))}

      <label>
        Last name
        <input value={lastName} onChange={(e) => setLastName(e.target.value)} autoComplete="family-name"
               aria-invalid={lastNameErrors.length > 0} />
      </label>
      {lastNameErrors.map((fieldError) => (
        <p key={fieldError.code} className="error">{fieldError.message}</p>
      ))}

      {errorState.message && <p className="error">{errorState.message}</p>}
      {errorState.requestId && <p className="hint">Request ID: {errorState.requestId}</p>}
      {saved && <p className="info">Saved.</p>}

      <button type="submit" disabled={busy || !profile}>{busy ? 'Saving…' : 'Save'}</button>
    </form>
  );
}
