import type { ReactNode } from 'react'

interface OverviewCardProps {
  /** 카드 제목 — 영역의 접근 가능 이름이 된다. 영역 격리 UI도 이 이름으로 지목한다. */
  title: string
  description?: string
  /** 우측 상단 건수. 목록을 세는 카드만 쓴다. */
  countLabel?: string
  children: ReactNode
}

/** 개요 탭 카드 3종(등록 설정·미소화 명령·실행 이력)이 공유하는 껍데기. */
export function OverviewCard({
  title,
  description,
  countLabel,
  children,
}: OverviewCardProps) {
  return (
    <section
      aria-label={title}
      className="border-border bg-surface flex flex-col gap-4 rounded-[16px] border px-6 py-5"
    >
      <header className="flex items-start justify-between gap-4">
        <div className="flex flex-col gap-1">
          <h2 className="text-primary text-[17px] font-bold">{title}</h2>
          {description && (
            <p className="text-secondary text-[13px]">{description}</p>
          )}
        </div>
        {countLabel && (
          <p className="text-secondary shrink-0 text-[13px]">{countLabel}</p>
        )}
      </header>

      {children}
    </section>
  )
}
