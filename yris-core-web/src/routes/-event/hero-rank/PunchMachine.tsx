interface PunchMachineProps {
  /** 지금까지 친 횟수 — 바뀔 때마다 미트가 흔들리고 주먹이 뻗고 「펑!」이 튄다. */
  hits: number
  /** 전광판 숫자(kg). */
  power: number
}

const WORDS = ['펑!', '쾅!', 'POW!'] as const

/** 미트가 매달린 축 — 흔들림의 중심. */
const PAD_PIVOT = {
  transformOrigin: '128px 96px',
  transformBox: 'view-box',
} as const

/**
 * 오락실 펀치 기계 그림 — 오른쪽 빨간 기계(위에 kg 전광판), 팔에 매달린 과녁 미트, 왼쪽 빨간 장갑 주먹. 칠 때마다
 * (`hits`가 바뀌면) 요소의 열쇠를 바꿔 움직임을 처음부터 다시 튼다: 주먹이 뻗고, 미트가 뒤로 젖혀졌다 돌아오고,
 * 「펑!」·「쾅!」·「POW!」가 번갈아 튄다. 그림은 직접 그린 장식이라 읽지 않는다.
 */
export function PunchMachine({ hits, power }: PunchMachineProps) {
  const isHit = hits > 0

  return (
    <svg
      viewBox="0 0 280 230"
      aria-hidden="true"
      className="mx-auto w-full max-w-80 overflow-visible"
    >
      <ellipse cx="150" cy="218" rx="120" ry="8" fill="rgba(29,29,31,0.15)" />
      {/* 기계 몸통·전광판 */}
      <rect
        x="168"
        y="30"
        width="96"
        height="186"
        rx="12"
        fill="var(--hr-red)"
        stroke="var(--hr-ink)"
        strokeWidth="4"
      />
      <rect x="178" y="44" width="76" height="40" rx="6" fill="var(--hr-ink)" />
      <text
        x="216"
        y="72"
        textAnchor="middle"
        fill="var(--hr-yellow)"
        fontSize="22"
        fontWeight="900"
        fontFamily="ui-monospace, monospace"
      >
        {power}
      </text>
      <text
        x="216"
        y="100"
        textAnchor="middle"
        fill="white"
        fontSize="11"
        fontWeight="900"
      >
        PUNCH KG
      </text>
      <rect
        x="186"
        y="150"
        width="60"
        height="44"
        rx="6"
        fill="var(--hr-yellow)"
        stroke="var(--hr-ink)"
        strokeWidth="3"
      />
      <text
        x="216"
        y="178"
        textAnchor="middle"
        fill="var(--hr-ink)"
        fontSize="14"
        fontWeight="900"
      >
        HERO
      </text>
      {/* 팔 */}
      <rect
        x="120"
        y="90"
        width="52"
        height="12"
        rx="4"
        fill="#9a9aa3"
        stroke="var(--hr-ink)"
        strokeWidth="3"
      />
      {/* 미트 — 칠 때마다 뒤로 젖혀졌다 돌아온다 */}
      <g
        key={`pad-${hits}`}
        style={PAD_PIVOT}
        className={
          isHit
            ? 'animate-[hr-swing_0.35s_ease-out] motion-reduce:animate-none'
            : ''
        }
      >
        <rect x="124" y="96" width="8" height="18" fill="var(--hr-ink)" />
        <circle
          cx="128"
          cy="146"
          r="36"
          fill="var(--hr-yellow)"
          stroke="var(--hr-ink)"
          strokeWidth="4"
        />
        <circle
          cx="128"
          cy="146"
          r="22"
          fill="var(--hr-red)"
          stroke="var(--hr-ink)"
          strokeWidth="3"
        />
        <circle
          cx="128"
          cy="146"
          r="8"
          fill="white"
          stroke="var(--hr-ink)"
          strokeWidth="2"
        />
      </g>
      {/* 주먹 — 칠 때마다 미트 쪽으로 뻗는다 */}
      <g
        key={`fist-${hits}`}
        className={
          isHit
            ? 'animate-[hr-jab_0.22s_ease-out] motion-reduce:animate-none'
            : ''
        }
      >
        <rect
          x="6"
          y="138"
          width="30"
          height="20"
          rx="6"
          fill="white"
          stroke="var(--hr-ink)"
          strokeWidth="3"
        />
        <rect
          x="30"
          y="124"
          width="56"
          height="46"
          rx="18"
          fill="var(--hr-red)"
          stroke="var(--hr-ink)"
          strokeWidth="4"
        />
        <path
          d="M44 156 q10 6 22 0"
          stroke="var(--hr-ink)"
          strokeWidth="3"
          fill="none"
          strokeLinecap="round"
        />
      </g>
      {/* 효과 글자 */}
      {isHit && (
        <g
          key={`pow-${hits}`}
          style={{ transformOrigin: '96px 70px', transformBox: 'view-box' }}
          className="animate-[hr-pow_0.5s_ease-out_forwards] motion-reduce:hidden"
        >
          <polygon
            points="96,26 108,54 138,46 118,70 140,92 110,88 100,116 88,90 58,98 76,72 54,48 84,54"
            fill="var(--hr-yellow)"
            stroke="var(--hr-ink)"
            strokeWidth="3"
          />
          <text
            x="97"
            y="78"
            textAnchor="middle"
            fill="var(--hr-red)"
            fontSize="18"
            fontWeight="900"
          >
            {WORDS[hits % WORDS.length]}
          </text>
        </g>
      )}
    </svg>
  )
}
