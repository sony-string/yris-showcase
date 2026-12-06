import type { ReactNode } from 'react'

/**
 * 이 탭의 꼬리표 — 시안 `Chip/*`(Figma `04.1A`) 조형이다.
 *
 * Astryx `Badge`를 쓰지 않는 이유는 조형이 다르기 때문이다 — 시안 칩은 **테두리만 있는 알약**에
 * 10.5px 글자이고, 상태 칸에서는 폭이 150px로 고정돼 배지 길이가 달라도 「교정」 열이 흔들리지
 * 않는다. 값의 정본은 Figma다(`design-system.md` §2).
 */
export type ChipTone = 'coral' | 'quiet' | 'neutral' | 'green' | 'tint'

const TONE_CLASS: Record<ChipTone, string> = {
  /* 이 표에서 닫히지 않는 상태 — 다른 자리로 가야 하거나 반영이 막힌 행 */
  coral: 'bg-surface border-brand-coral-soft text-brand-coral',
  /* 반영으로 닫히는 상태 — 테두리는 같고 글자만 가라앉힌다 */
  quiet: 'bg-surface border-brand-coral-soft text-secondary',
  /* 손댈 것이 없는 표시 — 수집 방식·반영됨 */
  neutral: 'bg-muted border-border text-secondary',
  /* 수기 교정 — 재수집이 덮지 않는다는 뜻이라 유일하게 색을 바꿔 준다 */
  green: 'bg-surface border-green-ring text-green-vivid',
  /* 영역 머리 꼬리표 — 바탕까지 칠해 제목 줄에 붙는다 */
  tint: 'bg-brand-coral-tint border-brand-coral-soft text-brand-coral',
}

interface MetadataChipProps {
  tone: ChipTone
  children: ReactNode
  /** 상태 칸처럼 열 폭을 고정해야 하는 자리만 넘긴다. */
  className?: string
}

export function MetadataChip({ tone, children, className }: MetadataChipProps) {
  return (
    <span
      className={`inline-flex shrink-0 items-center rounded-full border px-2 py-0.5 text-[10.5px] ${TONE_CLASS[tone]} ${className ?? ''}`}
    >
      {children}
    </span>
  )
}
