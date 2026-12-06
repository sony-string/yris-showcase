interface WeekStripRailArrowProps {
  direction: 'prev' | 'next'
  label: string
  onClick: () => void
}

/** 넓은 폭에서만 뜨는 둥근 넘김 버튼 — 「‹」는 왼쪽, 「›」는 오른쪽 가장자리. */
export function WeekStripRailArrow({
  direction,
  label,
  onClick,
}: WeekStripRailArrowProps) {
  return (
    <button
      type="button"
      aria-label={label}
      onClick={onClick}
      className={`bg-schedule-pill text-on-schedule-pill absolute top-12 hidden size-11 cursor-pointer items-center justify-center rounded-full shadow-md md:flex ${direction === 'prev' ? 'left-4' : 'right-4'}`}
    >
      <svg
        aria-hidden
        viewBox="0 0 24 24"
        className="size-[18px]"
        fill="none"
        stroke="currentColor"
        strokeWidth="2.2"
        strokeLinecap="round"
        strokeLinejoin="round"
      >
        <path d={direction === 'prev' ? 'm15 18-6-6 6-6' : 'm9 18 6-6-6-6'} />
      </svg>
    </button>
  )
}
