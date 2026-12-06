import type { CSSProperties, ReactNode } from 'react'

/**
 * 보라 안내 말풍선(Figma `180/Coachmark` 5590:11787) 조각 — 같이보기 편성표 안내(core-web #180)와 회차 선택 창의
 * 「장면으로 찾기」 안내(core-web #244)가 함께 쓴다. 자리는 쓰는 쪽이 정한다(편성표는 버튼 아래 `absolute`, 회차
 * 찾기는 창 밖까지 나가야 해서 `fixed`).
 *
 * 말풍선은 초점을 가져가지 않는다 — 두 줄은 가리키는 버튼의 설명(`aria-describedby`)으로 읽힌다.
 */

interface CoachmarkBubbleProps {
  /** 가리키는 버튼이 설명으로 읽을 두 줄의 id — 버튼의 `aria-describedby`와 짝이다. */
  titleId: string
  hintId: string
  title: string
  hint: string
  /** 닫기 버튼의 접근 가능한 이름. */
  closeLabel: string
  onDismiss: () => void
  /** 자리·쌓임 순서·최대 폭. */
  className?: string
  /** 글 묶음 최대 폭 — 기본 264px(시안 `180/Coachmark`). */
  textClassName?: string
  style?: CSSProperties
  /** 꼬리처럼 말풍선에 붙여 그릴 장식. */
  children?: ReactNode
}

/** 보라 면에 흰 두 줄과 닫기 버튼. 글은 `textClassName` 폭에서 줄을 바꾼다. */
export function CoachmarkBubble({
  titleId,
  hintId,
  title,
  hint,
  closeLabel,
  onDismiss,
  className = '',
  textClassName = 'max-w-66',
  style,
  children,
}: CoachmarkBubbleProps) {
  return (
    <div
      style={style}
      className={`bg-brand-violet-ink text-on-accent shadow-element flex w-max items-start gap-2 rounded-md py-3 pr-3 pl-4 ${className}`}
    >
      <div className={`flex min-w-0 flex-col gap-0.5 pt-0.5 ${textClassName}`}>
        <p id={titleId} className="text-[14px] leading-5 font-bold">
          {title}
        </p>
        <p
          id={hintId}
          className="text-on-accent/88 text-[12px] leading-5 font-medium"
        >
          {hint}
        </p>
      </div>
      <button
        type="button"
        onClick={onDismiss}
        aria-label={closeLabel}
        className="hover:bg-on-accent/15 flex size-6 shrink-0 items-center justify-center rounded-full"
      >
        <svg
          aria-hidden
          viewBox="0 0 16 16"
          fill="none"
          stroke="currentColor"
          strokeWidth={1.5}
          strokeLinecap="round"
          strokeLinejoin="round"
          className="size-4"
        >
          <path d="M12 4L8 8M8 8L4 12M8 8L4 4M8 8L12 12" />
        </svg>
      </button>
      {children}
    </div>
  )
}

/**
 * 가리키는 버튼 둘레 강조 — 2px 바깥에 보라 링 2px를 두르고, 그 바깥으로 옅은 보라 두 겹이 안내가 뜰 때 세 번
 * 번졌다 사라진다(`--animate-coachmark-ring`). 움직임 줄이기면 번짐 없이 링만 남는다.
 *
 * 버튼(또는 버튼을 감싼 `relative` 상자) 안에 그린다. `className`이 자리·모서리를 준다(예: `-inset-1 rounded-full`).
 * 전부 장식이라 화면 읽기에서 빠지고 누름을 가로채지 않는다.
 */
export function CoachmarkRing({ className }: { className: string }) {
  return (
    <>
      <span
        aria-hidden
        className={`shadow-coachmark-ring motion-safe:animate-coachmark-ring pointer-events-none absolute opacity-0 ${className}`}
      />
      <span
        aria-hidden
        className={`border-brand-violet pointer-events-none absolute border-2 ${className}`}
      />
    </>
  )
}

const TAIL_PATHS = {
  up: 'M6.59 1.41C6.96473 1.0375 7.47163 0.828415 8 0.828415C8.52837 0.828415 9.03527 1.0375 9.41 1.41L16 8H0L6.59 1.41Z',
  down: 'M6.59 6.59C6.96473 6.9625 7.47163 7.17158 8 7.17158C8.52837 7.17158 9.03527 6.9625 9.41 6.59L16 0H0L6.59 6.59Z',
  right:
    'M6.59 6.59C6.9625 6.96473 7.17158 7.47163 7.17158 8C7.17158 8.52837 6.9625 9.03527 6.59 9.41L0 16V0L6.59 6.59Z',
} as const

/**
 * 말풍선 꼬리(Figma `tail` 16×8 — 오른쪽은 8×16). 끝이 `direction` 쪽을 가리킨다. `className`이 자리를 준다.
 */
export function CoachmarkTail({
  direction,
  className,
  style,
}: {
  direction: keyof typeof TAIL_PATHS
  className: string
  style?: CSSProperties
}) {
  const isSide = direction === 'right'
  return (
    <svg
      aria-hidden
      viewBox={isSide ? '0 0 8 16' : '0 0 16 8'}
      style={style}
      className={`text-brand-violet-ink pointer-events-none absolute ${isSide ? 'h-4 w-2' : 'h-2 w-4'} ${className}`}
    >
      <path fill="currentColor" d={TAIL_PATHS[direction]} />
    </svg>
  )
}
