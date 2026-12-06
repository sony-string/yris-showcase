import { useEffect, useId, useRef, type ReactNode } from 'react'
import { Icon } from '@astryxdesign/core/Icon'
import { CowatchTextScope } from '@/components/cowatch/CowatchTextScope'

/** 단계 칸 하나 — `todo` 번호 · `done` 체크 표시 · `dim` 아직 오지 않은 단계(흐리게). */
export interface HandoffStep {
  title: string
  body: string
  state: 'todo' | 'done' | 'dim'
}

interface HandoffLayoutProps {
  /** 제목 위 동그라미 안의 아이콘(장식). */
  icon: ReactNode
  title: string
  body: string
  /** 단계 셋 — 새로고침 필요·설치 불가·끝난 방에는 없다. */
  steps?: readonly HandoffStep[]
  /** 대상 칸(들어가려던 방·만들던 방·추천 카드). */
  target?: ReactNode
  actions: ReactNode
  /** 버튼 아래 줄과 알림. */
  footer?: ReactNode
  /** 화면 상태 — 바뀌면 새 제목으로 포커스를 옮긴다. 처음 그릴 때는 옮기지 않는다. */
  focusKey: string
}

/**
 * 설치 안내 셋(W10·U1~U3·R·W11·W10b·W12)의 공통 틀 — 아이콘 → 제목 → 설명 → 단계 셋 → 대상 칸 →
 * 버튼 → 아래 줄을 가운데 정렬로 쌓는다.
 */
export function HandoffLayout({
  icon,
  title,
  body,
  steps,
  target,
  actions,
  footer,
  focusKey,
}: HandoffLayoutProps) {
  const titleId = useId()
  const titleRef = useRef<HTMLHeadingElement>(null)
  const shownKey = useRef(focusKey)

  useEffect(() => {
    if (shownKey.current === focusKey) return
    shownKey.current = focusKey
    titleRef.current?.focus()
  }, [focusKey])

  return (
    <CowatchTextScope>
      <section
        data-page="cowatch"
        aria-labelledby={titleId}
        className="mx-auto flex w-full max-w-3xl flex-col items-center gap-6 py-8 text-center md:py-12"
      >
        <span
          aria-hidden
          className="bg-surface text-primary flex size-16 items-center justify-center rounded-full"
        >
          {icon}
        </span>
        <div className="flex flex-col gap-2">
          <h1
            id={titleId}
            ref={titleRef}
            tabIndex={-1}
            className="text-primary font-heading text-2xl font-bold outline-none"
          >
            {title}
          </h1>
          <p className="text-secondary text-sm">{body}</p>
        </div>
        {steps !== undefined && <HandoffSteps steps={steps} />}
        {target}
        <div className="flex flex-wrap justify-center gap-2">{actions}</div>
        {footer}
      </section>
    </CowatchTextScope>
  )
}

function HandoffSteps({ steps }: { steps: readonly HandoffStep[] }) {
  return (
    <ol className="m-0 grid w-full list-none grid-cols-1 gap-3 p-0 text-left sm:grid-cols-3">
      {steps.map((step, index) => (
        <li
          key={index}
          className={`flex flex-col gap-2 rounded-lg p-4 ${
            step.state === 'dim' ? 'bg-body border-border border' : 'bg-surface'
          }`}
        >
          <StepMark state={step.state} number={index + 1} />
          <p
            className={`text-sm font-bold ${step.state === 'dim' ? 'text-secondary' : 'text-primary'}`}
          >
            {step.title}
          </p>
          <p className="text-secondary text-[13px]">{step.body}</p>
        </li>
      ))}
    </ol>
  )
}

function StepMark({
  state,
  number,
}: {
  state: HandoffStep['state']
  number: number
}) {
  if (state === 'done') {
    return (
      <span
        aria-hidden
        className="bg-success text-on-success flex size-6 items-center justify-center rounded-full"
      >
        <Icon icon="check" size="sm" />
      </span>
    )
  }
  return (
    <span
      aria-hidden
      className={`flex size-6 items-center justify-center rounded-full text-xs font-bold ${
        state === 'dim'
          ? 'bg-disabled text-on-accent'
          : 'bg-accent text-on-accent'
      }`}
    >
      {number}
    </span>
  )
}
