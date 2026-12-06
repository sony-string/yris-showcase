import type { ReactNode } from 'react'

/**
 * 같이보기 작품 화면의 겉모양 부품 — 값 정본은 Figma `💻 FDH-230 같이보기 회차 수집`(node 3242:40).
 *
 * 시안의 어드민 팔레트를 **토큰으로만** 옮긴다(design-system.md §2 — hex 금지). 시안의 회색 단계
 * (#3d3d3d·#6b6b6b·#9a9a9a)는 text-primary·text-secondary·text-secondary/70 으로 접는다.
 * Astryx 버튼에는 시안의 「흰 바탕 + 테두리」 모양이 없어서 버튼은 이 클래스 묶음을 쓴다
 * (다른 어드민 화면의 Figma 이식과 같은 방식 — 링크·버튼에 토큰 클래스).
 */

/** 버튼 모양 — 시안 btn/* 의 세 크기. */
export const BUTTON = {
  /** 카드 밖 바닥 줄·머리 줄의 큰 버튼(12px · 높이 38). */
  outline:
    'border-border bg-surface text-primary inline-flex items-center justify-center gap-1 rounded-[10px] border px-[18px] py-[10px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50',
  /** 진한 주 버튼(「②단계로」·「작품 추가」). */
  dark: 'bg-accent text-on-accent inline-flex items-center justify-center gap-1 rounded-[10px] px-[18px] py-[10px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50',
  /** 카드 안 머리 줄의 중간 버튼(「TMDB 다시 받기」·「주소로 불러오기」). */
  outlineMd:
    'border-border bg-surface text-primary inline-flex items-center justify-center gap-1 rounded-[10px] border px-[14px] py-[9px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50',
  /** 표 행·포스터 칸의 작은 버튼(10px · 높이 24~27). */
  small:
    'border-border bg-surface text-primary inline-flex items-center justify-center gap-1 rounded-[8px] border px-[10px] py-[5px] text-[10px] leading-[14px] font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50',
  /** 작은 진한 버튼(표 머리의 「빈 회차에 끼우기」 등). */
  smallDark:
    'bg-accent text-on-accent inline-flex items-center justify-center gap-1 rounded-[8px] px-[12px] py-[7px] text-[11px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50',
} as const

export type PillTone = 'green' | 'orange' | 'red' | 'gray' | 'coral' | 'blue'

const PILL_TONES: Record<PillTone, string> = {
  green: 'bg-green-subtle text-green-vivid',
  orange: 'bg-orange-subtle text-orange-vivid',
  red: 'bg-red-subtle text-red-vivid',
  gray: 'bg-muted text-secondary',
  coral: 'bg-brand-coral-soft text-brand-coral',
  blue: 'bg-blue-subtle text-blue-vivid',
}

/** 시안 pill/* — 10px 굵은 글자, 3/9 여백, 끝이 둥근 알약. */
export function Pill({
  tone,
  children,
}: {
  tone: PillTone
  children: ReactNode
}) {
  return (
    <span
      className={`inline-flex items-center rounded-full px-[9px] py-[3px] text-[10px] leading-[15px] font-bold whitespace-nowrap ${PILL_TONES[tone]}`}
    >
      {children}
    </span>
  )
}

/**
 * 켜고 끄는 토글(시안 230.7A 「정기 갱신」 칸) — 켜면 코랄 바탕, 끄면 회색. 누르면 바로 보낸다 —
 * 보내는 동안은 그 토글만 끈다(`disabled`).
 */
export function Toggle({
  label,
  checked,
  disabled = false,
  onChange,
}: {
  label: string
  checked: boolean
  disabled?: boolean
  onChange: (next: boolean) => void
}) {
  return (
    <button
      type="button"
      role="switch"
      aria-label={label}
      aria-checked={checked}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={`relative inline-flex h-[18px] w-[32px] shrink-0 items-center rounded-full transition-colors disabled:cursor-not-allowed disabled:opacity-50 ${
        checked ? 'bg-brand-coral' : 'bg-muted border-border border'
      }`}
    >
      <span
        aria-hidden
        className={`bg-surface absolute size-[14px] rounded-full shadow-sm transition-[left] ${
          checked ? 'left-[16px]' : 'left-[2px]'
        }`}
      />
    </button>
  )
}

/** 머리 오른쪽 칩(「지원 4작품」·「① 완료」) — 시안 count. */
export function CountChip({ children }: { children: ReactNode }) {
  return (
    <span className="bg-brand-coral-tint text-flag-text inline-flex items-center rounded-full px-3 py-2 text-[11px] leading-none font-bold whitespace-nowrap">
      {children}
    </span>
  )
}

/** 쪽 머리 — 제목 26 · 설명 13, 오른쪽 칸(포스터·칩). */
export function PageHeading({
  title,
  description,
  aside,
}: {
  title: string
  description: string
  aside?: ReactNode
}) {
  return (
    <div className="flex flex-wrap items-start justify-between gap-6">
      <div className="flex min-w-0 flex-col gap-[7px]">
        <h1 className="text-primary text-[26px] leading-[34px] font-bold">
          {title}
        </h1>
        <p className="text-secondary text-[13px]">{description}</p>
      </div>
      {aside !== undefined && (
        <div className="flex items-start gap-6">{aside}</div>
      )}
    </div>
  )
}

/** 단계 본문 카드 — 흰 바탕 · 둥글기 14 · 머리(제목 15 · 설명 11). */
export function StepCard({
  title,
  description,
  aside,
  children,
}: {
  title: string
  description?: ReactNode
  aside?: ReactNode
  children: ReactNode
}) {
  return (
    <section
      aria-label={title}
      className="bg-surface flex flex-col gap-3 rounded-[14px] px-7 py-[22px]"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex min-w-0 flex-col gap-1.5">
          <h2 className="text-primary text-[15px] font-bold">{title}</h2>
          {description !== undefined && (
            <p className="text-secondary text-[11px]">{description}</p>
          )}
        </div>
        {aside}
      </div>
      {children}
    </section>
  )
}

/** 카드 밖 바닥 줄 — 왼쪽 안내 한 줄, 오른쪽 버튼들(시안 ActionRow). */
export function StepActions({
  note,
  children,
}: {
  note?: ReactNode
  children: ReactNode
}) {
  return (
    <div className="flex flex-wrap items-center justify-end gap-2">
      {note !== undefined && (
        <p className="text-secondary/70 mr-auto text-[10px]">{note}</p>
      )}
      {children}
    </div>
  )
}

/** 테두리 표 카드 — 머리 줄(제목·알약·오른쪽 안내) · 표 · 바닥 안내(시안 card/*). */
export function TableCard({
  label,
  head,
  foot,
  children,
}: {
  label?: string
  head?: ReactNode
  foot?: ReactNode
  children: ReactNode
}) {
  return (
    <div
      role={label === undefined ? undefined : 'group'}
      aria-label={label}
      className="border-border bg-surface flex flex-col overflow-hidden rounded-[12px] border"
    >
      {head !== undefined && (
        <div className="flex flex-wrap items-center gap-2 px-4 py-3">
          {head}
        </div>
      )}
      {children}
      {foot !== undefined && (
        <div className="bg-muted/50 text-secondary/70 px-4 py-[9px] text-[10px]">
          {foot}
        </div>
      )}
    </div>
  )
}

/** 표 칸 클래스 — 머리 10 굵게 · 몸 11. */
export const TABLE = {
  table: 'w-full border-collapse',
  headRow: 'bg-muted/50 text-left',
  th: 'text-secondary px-3 py-[9px] text-[10px] font-bold whitespace-nowrap',
  row: 'border-border border-t align-middle',
  td: 'text-primary px-3 py-3 text-[11px]',
} as const

export type BannerTone = 'info' | 'warn' | 'error' | 'ok'

const BANNER_TONES: Record<BannerTone, string> = {
  info: 'bg-blue-subtle text-blue-vivid',
  warn: 'bg-orange-subtle text-orange-vivid',
  error: 'bg-red-subtle text-red-vivid',
  ok: 'bg-green-subtle text-green-vivid',
}

/** 시안 banner/* — 제목 12 굵게 · 본문 11. */
export function Banner({
  tone,
  title,
  children,
  role,
}: {
  tone: BannerTone
  title: ReactNode
  children?: ReactNode
  role?: 'alert' | 'status'
}) {
  return (
    <div
      role={role}
      className={`flex flex-col gap-[3px] rounded-[10px] px-4 py-[13px] ${BANNER_TONES[tone]}`}
    >
      <p className="text-[12px] font-bold">{title}</p>
      {children !== undefined && <div className="text-[11px]">{children}</div>}
    </div>
  )
}
