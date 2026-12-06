import { useTranslation } from 'react-i18next'
import { ChatButton } from '@/components/chatbot/ChatButton'
import { ChatComposer } from '@/components/chatbot/ChatComposer'
import { ChatGauge } from '@/components/chatbot/ChatGauge'
import { ChatClockIcon, LockIcon } from '@/components/chatbot/ChatIcons'
import { formatResetTime } from '@/components/chatbot/chat-time'
import { useLanguage } from '@/hooks/use-language'
import type { ChatUsage } from '@/schemas/chatbot'

/** 비로그인(비회원) 입력창 자리 — 입력창 · 소진 뒤 안내 · 번호 없음 안내. */
export type ChatVisitorFooter = 'canAsk' | 'limit' | 'unidentified'

/**
 * 패널 아래쪽 — 게이지 · 소진 안내 · 입력창 (Figma `footer` 2465:56053 · 소진 2464:89 ·
 * 비로그인 2464:79 · 불러오기 실패 4058:1412).
 *
 * - 비로그인(`visitor` — 확장에서는 비회원): 게이지 없다. 물을 수 있으면 입력창만, 다 썼거나 번호가 없으면
 *   입력창 자리에 안내 카드와 로그인 버튼(웹과 같은 틀 · 문구).
 * - 불러오기 실패 · 방문자 `canAsk`를 받기 전: 게이지 없이 비활성 입력창만.
 * - 소진: 게이지 0% · 소진 안내 · 비활성 입력창.
 */
export function ChatFooter({
  mode,
  usage,
  usageAsOf,
  composer,
  onLogin,
}: {
  mode: 'ready' | 'unavailable' | { visitor: ChatVisitorFooter }
  usage: ChatUsage
  /** 사용량을 받은 시각 — 만료 시각이 오늘인지 가릴 「지금」이다. */
  usageAsOf: number
  composer: {
    value: string
    onChange: (value: string) => void
    onSubmit: () => void
    placeholder: string
    isSendLocked: boolean
  }
  /** 비회원 안내 카드의 「로그인」 — 보던 방의 웹 페이지를 로그인 창과 함께 연다. */
  onLogin: () => void
}) {
  const { t } = useTranslation()
  const { language } = useLanguage()
  const isExhausted = mode === 'ready' && usage.remainingRatio <= 0
  const visitor = typeof mode === 'object' ? mode.visitor : null

  if (visitor === 'limit' || visitor === 'unidentified') {
    return (
      <div className="shrink-0 px-4 pt-2 pb-6 lg:px-5 lg:pt-3 lg:pb-5">
        <div className="border-border bg-surface flex flex-col gap-3 rounded-lg border p-4">
          <p
            role="status"
            className="text-primary flex items-center gap-2 text-base leading-5 font-medium"
          >
            <LockIcon className="text-secondary size-4 shrink-0" />
            {t(`chatbot.visitor.${visitor}`)}
          </p>
          <ChatButton
            variant="primary"
            className="h-12 w-full"
            onClick={onLogin}
          >
            {t('chatbot.login.button')}
          </ChatButton>
        </div>
      </div>
    )
  }

  const reset =
    isExhausted && usage.resetAt !== null
      ? formatResetTime(usage.resetAt, usageAsOf, language)
      : null
  return (
    <div className="flex shrink-0 flex-col gap-2.5 px-4 pt-2 pb-6 lg:px-5 lg:pt-3 lg:pb-5">
      {mode === 'ready' ? (
        <ChatGauge remainingRatio={usage.remainingRatio} />
      ) : null}
      {isExhausted ? (
        <p
          role="status"
          className="border-border text-primary flex items-center gap-2 rounded-lg border px-3.5 py-2.5 text-sm leading-5 font-medium"
        >
          <ChatClockIcon className="text-secondary size-3.5 shrink-0" />
          {reset === null
            ? t('chatbot.exhausted.unknown')
            : reset.day === null
              ? t('chatbot.exhausted.today', { time: reset.time })
              : t('chatbot.exhausted.later', {
                  time: reset.time,
                  day: reset.day,
                })}
        </p>
      ) : null}
      <ChatComposer
        {...composer}
        isDisabled={mode === 'unavailable' || isExhausted}
      />
    </div>
  )
}
