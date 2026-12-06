import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { MASH_DURATION_MS } from './hero-rank-data'
import { BUTTON_PRIMARY, CARD, DOTS } from './hr-theme'
import type { TimedExam } from './use-timed-exam'

interface ExamShellProps {
  /** 몇 번째 시험인지(1부터). */
  step: number
  title: string
  /** 시작 전에 보여 주는 방법 안내. */
  guide: string
  /** 시작 전에 방법 안내 위에 보여 줄 그림(시험 기구 미리보기). */
  preview?: ReactNode
  exam: TimedExam
  /** 진행 중에 그리는 시험 화면. */
  children: ReactNode
  /** 끝난 뒤 보여 줄 기록 한 줄(예: 「연타 72회」). */
  record: string | null
  points: number | null
  maxPoints: number
  onNext: () => void
}

export const EXAM_ICONS = ['👊', '⚡', '🦘', '↔️', '📝'] as const

/**
 * 시험 한 칸의 틀 — 위에 다섯 시험 진행 칸(지난 시험은 노랑, 지금 시험은 빨강)과 시험 이름, 아래는 단계에 따라
 * 바뀐다: 기구 그림·방법 안내와 「시작」 → 3·2·1(튀어나오는 숫자) → 시험 화면(시간이 있으면 남은 시간 막대) →
 * 기록(튀어나옴)·점수 막대(차오름)와 「다음 시험」.
 */
export function ExamShell({
  step,
  title,
  guide,
  preview,
  exam,
  children,
  record,
  points,
  maxPoints,
  onNext,
}: ExamShellProps) {
  const { t } = useTranslation()
  const isLast = step === EXAM_ICONS.length

  return (
    <section
      aria-labelledby="hero-rank-exam-title"
      style={DOTS}
      className={`${CARD} flex w-full flex-col gap-5 px-5 py-6`}
    >
      <header className="flex flex-col gap-3">
        <ol
          aria-label={t('event.heroRank.exam.step', {
            step,
            total: EXAM_ICONS.length,
          })}
          className="flex items-center gap-1.5"
        >
          {EXAM_ICONS.map((icon, index) => (
            <li
              key={icon}
              aria-hidden="true"
              className={`flex size-8 items-center justify-center rounded-full border-2 border-(--hr-ink) text-sm ${
                index + 1 < step
                  ? 'bg-(--hr-yellow)'
                  : index + 1 === step
                    ? 'scale-110 bg-(--hr-red)'
                    : 'bg-(--hr-card) opacity-50'
              }`}
            >
              {icon}
            </li>
          ))}
        </ol>
        <h2
          id="hero-rank-exam-title"
          className="text-3xl font-black [text-shadow:3px_3px_0_var(--hr-yellow)]"
        >
          {title}
        </h2>
      </header>

      {exam.phase === 'ready' && (
        <div className="flex flex-col gap-5">
          {preview}
          <p className="text-base leading-relaxed font-bold break-keep whitespace-pre-line text-(--hr-ink-soft)">
            {guide}
          </p>
          <button type="button" onClick={exam.start} className={BUTTON_PRIMARY}>
            {t('event.heroRank.exam.start')}
          </button>
        </div>
      )}

      {exam.phase === 'countdown' && (
        <div className="flex items-center justify-center py-8">
          <p
            key={exam.count}
            aria-live="assertive"
            className="flex size-32 animate-[hr-pop_0.45s_ease-out] items-center justify-center rounded-full border-4 border-(--hr-ink) bg-(--hr-yellow) text-7xl font-black text-(--hr-red) shadow-[5px_5px_0_var(--hr-ink)] motion-reduce:animate-none"
          >
            {exam.count}
          </p>
        </div>
      )}

      {exam.phase === 'play' && (
        <div className="flex flex-col gap-4">
          {exam.remainingMs > 0 && (
            <div
              role="timer"
              aria-label={t('event.heroRank.exam.remaining', {
                seconds: Math.ceil(exam.remainingMs / 1000),
              })}
              className="flex items-center gap-2"
            >
              <span className="w-10 text-right text-lg font-black tabular-nums">
                {Math.ceil(exam.remainingMs / 1000)}
              </span>
              <div className="h-4 flex-1 overflow-hidden rounded-full border-2 border-(--hr-ink) bg-(--hr-paper)">
                <div
                  className={`h-full ${exam.remainingMs < 3000 ? 'bg-(--hr-red)' : 'bg-(--hr-yellow)'}`}
                  style={{
                    width: `${(exam.remainingMs / MASH_DURATION_MS) * 100}%`,
                  }}
                />
              </div>
            </div>
          )}
          {children}
        </div>
      )}

      {exam.phase === 'done' && (
        <div className="flex flex-col items-center gap-4 text-center">
          {record !== null && (
            <p className="animate-[hr-pop_0.45s_ease-out] text-4xl font-black text-(--hr-ink) [text-shadow:3px_3px_0_var(--hr-yellow)] motion-reduce:animate-none">
              {record}
            </p>
          )}
          {points !== null && (
            <div className="flex w-full flex-col items-center gap-1.5">
              <div className="h-4 w-full overflow-hidden rounded-full border-2 border-(--hr-ink) bg-(--hr-paper)">
                <div
                  className="h-full animate-[hr-fill_0.8s_ease-out] bg-(--hr-red) motion-reduce:animate-none"
                  style={{ width: `${(points / maxPoints) * 100}%` }}
                />
              </div>
              <p className="text-sm font-black text-(--hr-ink-soft)">
                {t('event.heroRank.exam.points', { points, max: maxPoints })}
              </p>
            </div>
          )}
          <button type="button" onClick={onNext} className={BUTTON_PRIMARY}>
            {isLast
              ? t('event.heroRank.exam.toResult')
              : t('event.heroRank.exam.next')}
          </button>
        </div>
      )}
    </section>
  )
}
