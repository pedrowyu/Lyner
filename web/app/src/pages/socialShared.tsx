import { useNavigate } from 'react-router';
import { useT } from '@/i18n';

/** A person's photo, or an initial tile when there is none (as on the profile page). */
export function SocialAvatar({ src, name, size }: { src: string; name: string; size: number }) {
  return src ? (
    <img src={src} alt="" width={size} height={size} className="rounded-full object-cover" referrerPolicy="no-referrer" />
  ) : (
    <span
      className="grid flex-none place-items-center rounded-full bg-key text-white type-title-2-emphasized"
      style={{ width: size, height: size }}
      aria-hidden="true"
    >
      {name.slice(0, 1).toUpperCase()}
    </span>
  );
}

/** Shown on the social pages when no Lyner profile is signed in on this browser. */
export function SocialSignInPrompt() {
  const t = useT();
  const navigate = useNavigate();
  return (
    <div className="mx-auto mt-6 max-w-[640px]">
      <p className="type-body text-secondary">{t.social.signInRequired}</p>
      <button
        className="mt-6 h-14 w-full rounded-pill bg-key type-[700_18px/24px] text-white hover:brightness-[1.08]"
        onClick={() => navigate('/profile')}
      >
        {t.social.goToProfile}
      </button>
    </div>
  );
}
