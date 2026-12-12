import markSvg from '@/assets/logo-mark.svg?raw';

// Lyner's "L" mark (web/app/src/assets/logo-mark.svg — the same glyph as
// the Android app's ic_logo.xml and the Lyner site's favicon), recoloured to
// currentColor so it follows the text colour it sits in.
const markup = markSvg.replace(/width="\d+" height="\d+"/, 'width="100%" height="100%"');

export function LogoMark({ size = 20, className }: { size?: number; className?: string }) {
  return (
    <span
      aria-hidden="true"
      className={className}
      style={{ display: 'inline-flex', width: size, height: (size * 270) / 420 }}
      dangerouslySetInnerHTML={{ __html: markup }}
    />
  );
}
