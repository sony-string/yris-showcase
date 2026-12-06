import { Fragment } from 'react'
import { Link } from '@tanstack/react-router'
import { STEP_MARKS } from './display'
import type { StepNumber, StepState } from './display'

const STEPS: StepNumber[] = [1, 2, 3, 4]

/** 시안 Stepper의 이름·설명 줄(Figma 1D·2B·3A·4). */
const STEP_COPY: Record<StepNumber, { name: string; hint: string }> = {
  1: { name: 'TMDB 회차', hint: '검색해서 회차·러닝타임 받기' },
  2: { name: 'OTT 링크', hint: '회차마다 시청 링크 끼우기' },
  3: { name: '우리 회차 연결', hint: '메타 DB 이름 검색 · 1화부터 매칭' },
  4: { name: '검토 · 저장', hint: '빠진 것 확인하고 저장' },
}

interface TitleStepperProps {
  current: StepNumber
  /** 작품 화면의 단계 상태. 없으면 작품 추가(`/new`) — ①만 켜고 나머지는 끈다. */
  states: StepState[] | null
  cowatchTitleId?: number
}

/**
 * 네 단계 스테퍼 — 흰 카드 안에 번호 원·이름·설명을 두고 사이를 선으로 잇는다(시안 Stepper).
 *
 * 원: 지금 단계는 진한 번호, 끝난 단계는 코랄 ✓, 나머지는 회색 번호. 「끝났다」는 작품 조회에서
 * 계산한 단계 상태다(`stepStates`). **이동을 막지 않는다**(SD-10) — 작품 화면에서는 네 칸 모두 링크다.
 * 영화 작품의 ③은 설명 줄 대신 「해당 없음」이다(SD-32).
 */
export function TitleStepper({
  current,
  states,
  cowatchTitleId,
}: TitleStepperProps) {
  return (
    <nav
      aria-label="단계"
      className="bg-surface rounded-[14px] px-[22px] py-[18px]"
    >
      <ol className="flex items-center">
        {STEPS.map((step) => {
          const state = states?.find((candidate) => candidate.step === step)
          const isCurrent = step === current
          const isDone = !isCurrent && state?.done === true
          const isEnabled = states !== null && cowatchTitleId !== undefined
          const copy = STEP_COPY[step]

          const body = (
            <>
              <span
                aria-hidden
                className={`flex h-[26px] w-[26px] shrink-0 items-center justify-center rounded-full border text-[11px] font-bold ${
                  isCurrent
                    ? 'bg-accent border-accent text-on-accent'
                    : isDone
                      ? 'bg-brand-coral border-brand-coral text-on-accent'
                      : 'border-border text-secondary/70 bg-surface'
                }`}
              >
                {isDone ? '✓' : step}
              </span>
              <span className="flex flex-col gap-0.5 text-left">
                <span
                  className={`text-[12px] font-bold ${
                    isCurrent || isDone ? 'text-primary' : 'text-secondary/70'
                  }`}
                >
                  {copy.name}
                </span>
                <span className="text-secondary/70 text-[10px]">
                  {state?.notApplicable ? state.label : copy.hint}
                </span>
              </span>
            </>
          )

          return (
            <Fragment key={step}>
              {step > 1 && (
                <li
                  aria-hidden
                  className="bg-border mx-3 h-px min-w-6 flex-1"
                />
              )}
              <li className="shrink-0">
                {isEnabled ? (
                  <Link
                    to="/cowatch/titles/$cowatchTitleId"
                    params={{ cowatchTitleId: String(cowatchTitleId) }}
                    search={{ step }}
                    aria-label={`${STEP_MARKS[step]} ${copy.name}${
                      state === undefined
                        ? ''
                        : state.done
                          ? ' · 완료'
                          : ` · ${state.label}`
                    }`}
                    aria-current={isCurrent ? 'step' : undefined}
                    className="flex items-center gap-2.5"
                  >
                    {body}
                  </Link>
                ) : (
                  <span
                    aria-current={isCurrent ? 'step' : undefined}
                    aria-disabled={step === 1 ? undefined : true}
                    className="flex items-center gap-2.5"
                  >
                    {body}
                  </span>
                )}
              </li>
            </Fragment>
          )
        })}
      </ol>
    </nav>
  )
}
