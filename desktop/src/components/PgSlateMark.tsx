export function PgSlateMark({ size = 28 }: { size?: number }) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 64 64"
      width={size}
      height={size}
      fill="none"
      aria-hidden="true"
      style={{ display: "block", flexShrink: 0 }}
    >
      <defs>
        <linearGradient id="pgs-d8-top" x1="11" y1="8" x2="53" y2="25" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#2FF5BB" />
          <stop offset="100%" stopColor="#00B58E" />
        </linearGradient>
      </defs>
      <ellipse cx="32" cy="17" rx="20.5" ry="7.4" fill="url(#pgs-d8-top)" />
      <path
        d="M11.5 24 A20.5 7.4 0 0 0 52.5 24 V33.8 A20.5 7.4 0 0 1 11.5 33.8 Z"
        fill="var(--pgs-brand-mid)"
      />
      <path
        d="M11.5 39.6 A20.5 7.4 0 0 0 52.5 39.6 V49.4 A20.5 7.4 0 0 1 11.5 49.4 Z"
        fill="var(--pgs-brand-bot)"
        fillOpacity="0.92"
      />
    </svg>
  );
}
