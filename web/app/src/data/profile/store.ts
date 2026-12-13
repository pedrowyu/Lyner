import { create } from 'zustand';
import type { ProfileAccount } from './types';

/**
 * The Lyner profile signed in on this browser — the web equivalent of the
 * Android app's ProfileClient accounts/active, kept in localStorage as
 * `lyner:profile`. Only the session token the server handed back is kept
 * (the Google token is never stored); the phone keeps several accounts,
 * the web keeps one.
 */

const PROFILE_KEY = 'lyner:profile';

function loadStored(): ProfileAccount | null {
  try {
    const raw = localStorage.getItem(PROFILE_KEY);
    if (!raw) return null;
    const parsed: unknown = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object') return null;
    const { session, id, handle, name, avatar } = parsed as Record<string, unknown>;
    if (typeof session !== 'string' || !session || typeof id !== 'string' || !id) return null;
    return {
      session,
      id,
      handle: typeof handle === 'string' && handle ? handle : null,
      name: typeof name === 'string' ? name : '',
      avatar: typeof avatar === 'string' ? avatar : '',
    };
  } catch {
    return null;
  }
}

function store(account: ProfileAccount | null): void {
  try {
    if (account) localStorage.setItem(PROFILE_KEY, JSON.stringify(account));
    else localStorage.removeItem(PROFILE_KEY);
  } catch {
    // Private mode and the like: the session just doesn't persist.
  }
}

interface ProfileState {
  /** The signed-in profile, or null when signed out. */
  account: ProfileAccount | null;
  setAccount: (account: ProfileAccount) => void;
  /** Keeps the stored copy in step with what the server just said. */
  updateAccount: (patch: Partial<ProfileAccount>) => void;
  clearAccount: () => void;
}

export const useProfile = create<ProfileState>()((set) => ({
  account: loadStored(),
  setAccount: (account) => {
    store(account);
    set({ account });
  },
  updateAccount: (patch) =>
    set((s) => {
      if (!s.account) return s;
      const account = { ...s.account, ...patch };
      store(account);
      return { account };
    }),
  clearAccount: () => {
    store(null);
    set({ account: null });
  },
}));
