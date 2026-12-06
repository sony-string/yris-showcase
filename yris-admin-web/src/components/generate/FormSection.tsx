import type { ReactNode } from 'react'

interface FormSectionProps {
  /** 이 값이 발주 본문에 어떻게 실리는지 알리는 짧은 꼬리표 — 화면 전용인지 선택인지. */
  chip: string
  /** 짙은 꼬리표는 발주 본문에 실리지 않는 화면 전용 축에 쓴다. */
  tone?: 'accent' | 'coral'
  title: string
  /** 계약 파라미터 이름. 미리보기의 플래그와 이 자리가 같은 값을 가리킨다. */
  contractName?: string
  children: ReactNode
}

/** 발주 폼의 한 구획 — 꼬리표·제목·계약 이름을 같은 자리에 두어 구획마다 모양이 같아진다. */
export function FormSection({
  chip,
  tone = 'coral',
  title,
  contractName,
  children,
}: FormSectionProps) {
  return (
    <section
      aria-label={title}
      className="border-border flex flex-col gap-3 rounded-[12px] border px-5 py-4"
    >
      <div className="flex flex-wrap items-center gap-2">
        <span
          className={`rounded-[6px] px-1.5 py-0.5 text-[10px] font-bold ${
            tone === 'accent'
              ? 'bg-accent-bg text-on-accent'
              : 'bg-brand-coral-soft text-brand-coral'
          }`}
        >
          {chip}
        </span>
        <h3 className="text-primary text-[13px] font-bold">{title}</h3>
        {contractName && (
          <code className="text-secondary font-mono text-[11px]">
            {contractName}
          </code>
        )}
      </div>
      {children}
    </section>
  )
}
