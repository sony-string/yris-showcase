import type { ReactNode } from 'react'

/**
 * 약관·처리방침 화면의 겉모양 부품 — 값 정본은 Figma `FDH-289`(node 4200:10).
 *
 * 시안의 어드민 팔레트를 **토큰으로만** 옮긴다(design-system.md §2 — hex 금지). Astryx 버튼에는
 * 시안의 「흰 바탕 + 테두리」 모양이 없어 버튼은 클래스 묶음을 쓴다(같이보기 화면과 같은 방식).
 */

export const BUTTON = {
  /** 진한 주 버튼 — 「지금 시행」·「새 버전」·「이어서 쓰기」. 꺼지면 회색 바탕이 된다(시안 2B). */
  dark: 'bg-accent text-on-accent disabled:bg-accent/10 disabled:text-secondary/70 inline-flex items-center justify-center rounded-[10px] px-4 py-[11px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed',
  /** 흰 바탕 테두리 버튼 — 「저장」. */
  outline:
    'border-border bg-surface text-primary inline-flex items-center justify-center rounded-[10px] border px-4 py-[11px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50',
  /** 위험 조작 — 「삭제」. 코랄 글씨·연한 코랄 테두리. */
  danger:
    'border-brand-coral-soft bg-surface text-brand-coral inline-flex items-center justify-center rounded-[10px] border px-4 py-[11px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50',
  /** 표 행의 작은 버튼 — 「열기」. */
  small:
    'border-border bg-surface text-primary inline-flex items-center justify-center rounded-[8px] border px-[10px] py-[6px] text-[11px] leading-none font-bold whitespace-nowrap',
} as const

export type BannerTone = 'error' | 'success' | 'info' | 'lock'

const BANNER_TONES: Record<BannerTone, string> = {
  error: 'bg-brand-coral-tint text-brand-coral',
  success: 'bg-green-subtle text-green-vivid',
  info: 'bg-orange-subtle text-orange-vivid',
  lock: 'border-border bg-surface text-primary border',
}

function BannerIcon({ tone }: { tone: BannerTone }) {
  const common = {
    width: 18,
    height: 18,
    viewBox: '0 0 18 18',
    'aria-hidden': true,
    className: 'mt-px shrink-0',
  } as const
  if (tone === 'success') {
    return (
      <svg {...common}>
        <circle cx="9" cy="9" r="8" fill="currentColor" />
        <path
          d="M5.5 9.2 7.9 11.5 12.5 6.8"
          fill="none"
          stroke="white"
          strokeWidth="1.8"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
    )
  }
  if (tone === 'lock') {
    return (
      <svg {...common}>
        <rect
          x="3.5"
          y="8"
          width="11"
          height="8"
          rx="1.5"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.5"
        />
        <path
          d="M6 8V5.8a3 3 0 0 1 6 0V8"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.5"
        />
      </svg>
    )
  }
  return (
    <svg {...common}>
      <circle cx="9" cy="9" r="8" fill="currentColor" />
      <path
        d="M9 4.8v5"
        stroke="white"
        strokeWidth="1.8"
        strokeLinecap="round"
      />
      <circle cx="9" cy="12.8" r="1.1" fill="white" />
    </svg>
  )
}

/**
 * 머리 아래 배너 — 제목 한 줄과 선택 설명 한 줄, 오른쪽 조작(시안 2B·3B·4A).
 *
 * `live`는 그 자리에서 새로 생긴 알림(쓰기 결과·되돌아온 안내)에만 준다. 화면 상태를 늘 설명하는
 * 배너(빈 본문·잠금)는 읽기 순서로만 읽힌다.
 */
export function Banner({
  tone,
  title,
  detail,
  action,
  live,
}: {
  tone: BannerTone
  title: ReactNode
  detail?: ReactNode
  action?: ReactNode
  live?: 'status' | 'alert'
}) {
  return (
    <div
      role={live}
      className={`flex items-center gap-3 rounded-[12px] px-5 py-4 ${BANNER_TONES[tone]}`}
    >
      <BannerIcon tone={tone} />
      <div className="flex min-w-0 flex-1 flex-col gap-1">
        <p className="text-[13px] font-bold">{title}</p>
        {detail !== undefined && (
          <p
            className={`text-[11px] ${tone === 'lock' ? 'text-secondary' : ''}`}
          >
            {detail}
          </p>
        )}
      </div>
      {action}
    </div>
  )
}
