import type { ReactNode } from 'react'
import { MetadataChip } from './MetadataChip'

interface MetadataSectionProps {
  /** 영역 이름 — 접근 가능 이름이 된다. 영역 격리 UI도 이 이름으로 지목한다. */
  title: string
  /**
   * 제목 앞 번호 — 손대는 순서다(시안 `Badge/1`~`Badge/3`). 순서 밖 영역(시즌 표시 번호)은 비워
   * 배지를 그리지 않는다.
   */
  step?: number
  description: string
  /** 제목 옆 꼬리표 — 그 영역의 쓰기가 **언제** 반영되는지를 한 마디로 말한다. */
  timing: string
  /** 우측 상단 건수·요약. 목록을 세는 영역만 쓴다. */
  countLabel?: string
  /** 머리에 붙는 조작 — 반영 실행처럼 영역 전체를 대상으로 하는 것만 여기 온다. */
  action?: ReactNode
  children: ReactNode
}

/**
 * 회차 메타 탭 영역(시즌 표시 번호·작품 제목·회차 제목·소스 매핑)이 공유하는 껍데기.
 *
 * 머리만 좌우 여백을 갖고 **본문은 폭을 통째로 쓴다** — 안쪽 줄이 카드 테두리까지 닿는 구획선으로
 * 갈리는 조형이라(Figma `04.1A`), 여백을 껍데기가 물면 그 구획선을 그릴 수 없다. 줄의 여백은
 * 각 줄이 `px-[22px]`로 직접 진다.
 */
export function MetadataSection({
  title,
  step,
  description,
  timing,
  countLabel,
  action,
  children,
}: MetadataSectionProps) {
  return (
    <section
      aria-label={title}
      className="border-border bg-surface flex flex-col overflow-hidden rounded-[16px] border"
    >
      <header className="flex items-start justify-between gap-4 px-[22px] pt-[18px] pb-[14px]">
        <div className="flex min-w-0 flex-col gap-[3px]">
          <div className="flex items-center gap-2">
            {step !== undefined && (
              <span
                aria-hidden
                className="bg-brand-coral text-on-accent flex size-[19px] shrink-0 items-center justify-center rounded-full text-[11px] font-bold"
              >
                {step}
              </span>
            )}
            <h2 className="text-primary text-[16px] font-black">{title}</h2>
            <MetadataChip tone="tint">{timing}</MetadataChip>
          </div>
          <p className="text-secondary text-[12.5px]">{description}</p>
        </div>
        <div className="flex shrink-0 items-center gap-3">
          {countLabel && (
            <p className="text-secondary text-[12px]">{countLabel}</p>
          )}
          {action}
        </div>
      </header>

      {children}
    </section>
  )
}
