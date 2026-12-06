interface RunnerProps {
  className?: string
  /** true면 왼쪽을 보고 달린다(기본은 오른쪽). */
  facingLeft?: boolean
}

const INK = 'var(--hr-ink)'

/**
 * 달리는 사람 — 직접 그린 장식. 이모지 🏃는 기기마다 보는 방향이 달라(애플은 왼쪽) 오른쪽으로 뛰는 장면에 쓸 수
 * 없어서 그렸다. 노란 운동복에 빨간 신발, 굵은 검은 테두리로 만화 무늬에 맞춘다.
 */
export function Runner({ className, facingLeft = false }: RunnerProps) {
  return (
    <svg
      viewBox="0 0 40 48"
      aria-hidden="true"
      className={`${className ?? ''} ${facingLeft ? '-scale-x-100' : ''}`}
    >
      <g
        fill="none"
        stroke={INK}
        strokeWidth="3.5"
        strokeLinecap="round"
        strokeLinejoin="round"
      >
        {/* 뒤쪽 팔·다리 */}
        <path d="M21 18 13 22 9 17" />
        <path d="M18 29 11 36 4 35" />
        {/* 몸통 — 검은 테두리 위에 노란 운동복 */}
        <path d="M22 15 18 29" strokeWidth="10" />
        <path d="M22 15 18 29" stroke="var(--hr-yellow)" strokeWidth="6" />
        {/* 앞쪽 팔·다리 */}
        <path d="M22 17 30 21 34 15" />
        <path d="M18 29 26 34 27 43" />
      </g>
      <ellipse
        cx="4"
        cy="36"
        rx="3.5"
        ry="2.5"
        fill="var(--hr-red)"
        stroke={INK}
        strokeWidth="2"
      />
      <ellipse
        cx="29"
        cy="44"
        rx="3.5"
        ry="2.5"
        fill="var(--hr-red)"
        stroke={INK}
        strokeWidth="2"
      />
      <circle
        cx="25"
        cy="8"
        r="6"
        fill="#ffe0bd"
        stroke={INK}
        strokeWidth="2.5"
      />
    </svg>
  )
}
