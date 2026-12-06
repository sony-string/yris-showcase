import { useTranslation } from 'react-i18next'
import { gaugePercent } from '@/components/chatbot/chat-rules'

/**
 * 남은 대화 게이지 — 막대 + 정수 % (Figma `FDH12/Gauge` 2461:45 · FR-8).
 *
 * `role="meter"`다 — 가이드 화면에는 「진행도를 나타내는 요소가 없다」는 약속이 있어
 * `progressbar`를 쓰지 않는다(이 값은 시청 진행도가 아니라 질문 예산이다). 소진이면 막대가 사라진다.
 */
export function ChatGauge({ remainingRatio }: { remainingRatio: number }) {
  const { t } = useTranslation()
  const percent = gaugePercent(remainingRatio)
  const label = t('chatbot.gauge.label', { percent })
  return (
    <div className="flex h-5 items-center gap-2.5 px-1">
      <div
        role="meter"
        aria-label={label}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={percent}
        className="bg-body h-1 min-w-0 flex-1 overflow-hidden rounded-full"
      >
        {percent > 0 ? (
          <div
            className="bg-accent h-full rounded-full"
            style={{ width: `${percent}%` }}
          />
        ) : null}
      </div>
      <p className="text-secondary shrink-0 text-sm leading-5 font-medium whitespace-nowrap">
        {label}
      </p>
    </div>
  )
}
