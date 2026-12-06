import { BODY_FONT, HEAVY_FONT } from './kurumi-theme'

/**
 * 장식 그림 — 리본·물결·스탬프·캔들. 모두 뜻이 없는 꾸밈이라 보조 기술에서 감춘다(`aria-hidden`).
 * 시안 A에 움직임 지정이 없어 모두 멈춘 그림이다.
 */

const RIBBON_REPEAT = 15

/** 리본 — 민트 띠 위아래 먹 줄에 「BUY! ★ SELL! ★」를 되풀이한다(시안 60개). 넘치는 쪽은 잘린다. */
export function KurumiRibbon() {
  return (
    <div
      aria-hidden="true"
      className="flex h-9 items-center gap-4.5 overflow-hidden border-y-2 border-(--ku-ink) bg-(--ku-band) px-4 whitespace-nowrap"
    >
      {Array.from({ length: RIBBON_REPEAT }, (_, index) => (
        <RibbonUnit key={index} />
      ))}
    </div>
  )
}

function RibbonUnit() {
  const star = `${BODY_FONT} text-xs font-bold text-(--ku-primary)`
  const word = `${HEAVY_FONT} text-[15px] leading-none text-(--ku-ink)`
  return (
    <>
      <span className={word}>BUY!</span>
      <span className={star}>★</span>
      <span className={word}>SELL!</span>
      <span className={star}>★</span>
    </>
  )
}

/**
 * 물결 테두리 — 표지 바로 아래 14px 민트 띠에 줄무늬색 지름 22 원을 22px 간격으로 위쪽 -11에 걸어, 표지
 * 바탕이 반원으로 처져 내려온 모양을 만든다(아래 3px은 민트).
 */
export function KurumiWave() {
  return (
    <div
      aria-hidden="true"
      className="h-3.5 [background:radial-gradient(circle_at_11px_0,var(--ku-stripe)_10.5px,transparent_11px)_0_0/22px_14px_repeat-x,var(--ku-band)]"
    />
  )
}

/** 스탬프 — 노랑 바탕 2.5 먹 테두리 반경 12, 3,3 그림자. 기울기·자리는 쓰는 쪽이 준다. */
export function KurumiStamp({
  label,
  className,
}: {
  label: string
  className: string
}) {
  return (
    <span
      aria-hidden="true"
      className={`absolute z-10 rounded-xl border-[2.5px] border-(--ku-ink) bg-(--ku-highlight) px-3 py-1.5 text-lg leading-[1.2] text-(--ku-ink) shadow-(--ku-shadow-3) ${HEAVY_FONT} ${className}`}
    >
      {label}
    </span>
  )
}

/** 캔들 글머리(6×16) — 심지 2×3 · 몸통 6×10 반경 2 + 1.5 먹 테두리 · 심지 2×3. 강점은 양봉, 위험 요인은 음봉. */
export function CandleBullet({ direction }: { direction: 'up' | 'down' }) {
  return (
    <svg
      viewBox="0 0 6 16"
      aria-hidden="true"
      className="mt-px h-4 w-1.5 shrink-0 overflow-visible"
    >
      <rect x="2" y="0" width="2" height="3" fill="var(--ku-ink)" />
      <rect
        x="0.75"
        y="3.75"
        width="4.5"
        height="8.5"
        rx="1.5"
        fill={direction === 'up' ? 'var(--ku-primary)' : 'var(--ku-secondary)'}
        stroke="var(--ku-ink)"
        strokeWidth="1.5"
      />
      <rect x="2" y="13" width="2" height="3" fill="var(--ku-ink)" />
    </svg>
  )
}

/** 캐릭터 자리 안 캔들 6개 — 폭 10, 간격 6, 바닥 맞춤. ↑ 핑크 · ↓ 청록. */
const CLUSTER = [
  { height: 28, direction: 'up' },
  { height: 44, direction: 'up' },
  { height: 22, direction: 'down' },
  { height: 58, direction: 'up' },
  { height: 36, direction: 'down' },
  { height: 70, direction: 'up' },
] as const

export function CandleCluster() {
  return (
    <div aria-hidden="true" className="flex items-end gap-1.5">
      {CLUSTER.map(({ height, direction }, index) => (
        <div key={index} className="flex w-2.5 flex-col items-center">
          <span className="h-1.5 w-0.5 bg-(--ku-ink)" />
          <span
            className={`w-2.5 rounded-xs border-[1.5px] border-(--ku-ink) ${direction === 'up' ? 'bg-(--ku-primary)' : 'bg-(--ku-secondary)'}`}
            style={{ height }}
          />
          <span className="h-1.5 w-0.5 bg-(--ku-ink)" />
        </div>
      ))}
    </div>
  )
}
