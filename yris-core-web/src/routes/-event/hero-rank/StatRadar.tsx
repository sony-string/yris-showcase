interface StatRadarProps {
  /** 시험마다 이름과 만점 대비 비율(0~1). 다섯 개를 위에서부터 시계 방향으로 놓는다. */
  stats: readonly { label: string; ratio: number }[]
}

const CENTER_X = 120
const CENTER_Y = 108
const RADIUS = 72
const LEVELS = [0.25, 0.5, 0.75, 1] as const

function pointAt(
  index: number,
  count: number,
  ratio: number,
): [number, number] {
  const angle = -Math.PI / 2 + (index * 2 * Math.PI) / count
  return [
    CENTER_X + Math.cos(angle) * RADIUS * ratio,
    CENTER_Y + Math.sin(angle) * RADIUS * ratio,
  ]
}

function polygon(count: number, ratioAt: (index: number) => number): string {
  return Array.from({ length: count }, (_, index) =>
    pointAt(index, count, ratioAt(index)).join(','),
  ).join(' ')
}

/**
 * 능력치 오각형 — 시험 다섯 가지의 만점 대비 비율을 그린다. 그림은 장식이라 읽지 않는다(기록은 시험별 기록 표에
 * 글로 있다). 뒤집을 때 안쪽에서 커지며 나타난다.
 */
export function StatRadar({ stats }: StatRadarProps) {
  const count = stats.length
  return (
    <svg viewBox="0 0 240 212" aria-hidden="true" className="w-full max-w-60">
      {LEVELS.map((level) => (
        <polygon
          key={level}
          points={polygon(count, () => level)}
          fill={level === 1 ? 'var(--hr-paper)' : 'none'}
          stroke="var(--hr-ink)"
          strokeOpacity={level === 1 ? 1 : 0.2}
          strokeWidth={level === 1 ? 2.5 : 1.5}
        />
      ))}
      <polygon
        points={polygon(count, (index) => Math.max(0.04, stats[index].ratio))}
        fill="var(--hr-red)"
        fillOpacity="0.45"
        stroke="var(--hr-red)"
        strokeWidth="3"
        strokeLinejoin="round"
        className="animate-[hr-pop_0.6s_ease-out_both] motion-reduce:animate-none"
        style={{
          transformOrigin: `${CENTER_X}px ${CENTER_Y}px`,
          transformBox: 'view-box',
        }}
      />
      {stats.map((stat, index) => {
        const [x, y] = pointAt(index, count, 1.27)
        return (
          <text
            key={stat.label}
            x={x}
            y={y + 4}
            textAnchor="middle"
            fontSize="12"
            fontWeight="900"
            fill="var(--hr-ink)"
          >
            {stat.label}
          </text>
        )
      })}
    </svg>
  )
}
