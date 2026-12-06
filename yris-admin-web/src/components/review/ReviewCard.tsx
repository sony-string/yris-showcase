import type { ReactNode } from 'react'

interface ReviewCardProps {
  title: string
  /** 머리 오른쪽에 붙는 건수·상태 한 줄. */
  countLabel?: string
  description?: string
  children: ReactNode
}

/** 판단 컬럼의 카드 셸. 영역 이름이 곧 접근 가능 이름이라 오류·재시도도 영역 단위로 읽힌다. */
export function ReviewCard({
  title,
  countLabel,
  description,
  children,
}: ReviewCardProps) {
  return (
    <section
      aria-label={title}
      className="border-border bg-surface flex flex-col gap-3 rounded-lg border px-5 py-4"
    >
      <div className="flex items-baseline justify-between gap-3">
        <h2 className="text-primary text-[15px] font-bold">{title}</h2>
        {countLabel && (
          <span className="text-secondary text-[12px]">{countLabel}</span>
        )}
      </div>
      {description && (
        <p className="text-secondary text-[12px]">{description}</p>
      )}
      {children}
    </section>
  )
}
