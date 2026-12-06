import { Fragment } from 'react'
import { BOT_MESSAGES } from './messages'

interface BotStepperProps {
  current: 1 | 2
  /** 고른 계정 「닉네임 #코드」 — ②로 넘어가면 ① 칸이 완료(✓)와 이 이름으로 바뀐다. */
  accountDoneLabel: string | null
}

/**
 * 봇 추가 두 단계 — 같이보기 작품 스테퍼(`TitleStepper`) 모양을 두 칸으로 따로 둔다.
 * 지금 단계는 진한 번호, 끝난 단계는 코랄 ✓, 나머지는 회색 번호다. 이동 링크는 없다.
 */
export function BotStepper({ current, accountDoneLabel }: BotStepperProps) {
  const steps = [
    {
      step: 1 as const,
      name: BOT_MESSAGES.stepAccountName,
      hint:
        accountDoneLabel !== null && current === 2
          ? accountDoneLabel
          : BOT_MESSAGES.stepAccountHint,
      done: accountDoneLabel !== null && current === 2,
    },
    {
      step: 2 as const,
      name: BOT_MESSAGES.stepSettingsName,
      hint: BOT_MESSAGES.stepSettingsHint,
      done: false,
    },
  ]

  return (
    <nav
      aria-label="단계"
      className="bg-surface rounded-[14px] px-[22px] py-[18px]"
    >
      <ol className="flex items-center">
        {steps.map(({ step, name, hint, done }) => {
          const isCurrent = step === current && !done
          return (
            <Fragment key={step}>
              {step > 1 && (
                <li
                  aria-hidden
                  className="bg-border mx-3 h-px max-w-[160px] min-w-6 flex-1"
                />
              )}
              <li
                className="flex shrink-0 items-center gap-2.5"
                aria-current={step === current ? 'step' : undefined}
                aria-label={`${step === 1 ? '①' : '②'} ${name}${done ? ' · 완료' : ''}`}
              >
                <span
                  aria-hidden
                  className={`flex h-[26px] w-[26px] shrink-0 items-center justify-center rounded-full border text-[11px] font-bold ${
                    done
                      ? 'bg-brand-coral border-brand-coral text-on-accent'
                      : isCurrent
                        ? 'bg-accent border-accent text-on-accent'
                        : 'border-border text-secondary/70 bg-surface'
                  }`}
                >
                  {done ? '✓' : step}
                </span>
                <span className="flex flex-col gap-0.5 text-left">
                  <span
                    className={`text-[12px] font-bold ${
                      isCurrent || done ? 'text-primary' : 'text-secondary/70'
                    }`}
                  >
                    {name}
                  </span>
                  <span className="text-secondary/70 text-[10px]">{hint}</span>
                </span>
              </li>
            </Fragment>
          )
        })}
      </ol>
    </nav>
  )
}
