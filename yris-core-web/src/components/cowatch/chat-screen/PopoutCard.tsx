import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { ottContext, type OttProvider } from '@/lib/cowatch-ott'
import type { PopoutKind } from '@/lib/cowatch/popout'
import { NewWindowIcon, PipIcon } from './icons'

const BUTTON =
  'inline-flex h-11 items-center gap-2 rounded-md pr-4 pl-3.5 text-[14.5px] font-bold disabled:cursor-default disabled:opacity-40'

/**
 * PC 배치 왼쪽 열의 띄우기 카드(SPEC-FDH-344-popout §2 「띄우기 카드」, 시안 PcChat) — 「PiP로 띄우기」·「새 창으로
 * 띄우기」. PiP를 쓸 수 없는 브라우저(사파리)는 새 창 하나다. 띄운 동안은 두 버튼을 끈다 — 다른 창으로 옮기려면
 * 먼저 돌려놓는다. 본문은 방 OTT 문장이다(SD-3).
 */
export function PopoutCard({
  provider,
  canPip,
  isPoppedOut,
  onPopout,
}: {
  /** 방 OTT — 모르면 null(두 이름 문장). */
  provider: OttProvider | null
  canPip: boolean
  isPoppedOut: boolean
  onPopout(kind: PopoutKind): void
}) {
  const { t } = useTranslation()
  const titleId = useId()

  return (
    <section
      aria-labelledby={titleId}
      className="border-border bg-surface flex flex-col gap-3.5 rounded-lg border px-6 py-5"
    >
      <div className="flex flex-col gap-1">
        <h2 id={titleId} className="text-primary text-base font-bold">
          {t('cowatch.chat.popout.title')}
        </h2>
        <p className="text-secondary text-[13.5px]">
          {t('cowatch.chat.popout.body', { context: ottContext(provider) })}
        </p>
      </div>
      <div className="flex flex-wrap gap-2">
        {canPip && (
          <button
            type="button"
            disabled={isPoppedOut}
            onClick={() => onPopout('pip')}
            className={`${BUTTON} bg-accent-bg text-on-accent`}
          >
            <PipIcon className="size-[18px]" />
            {t('cowatch.chat.popout.pip')}
          </button>
        )}
        <button
          type="button"
          disabled={isPoppedOut}
          onClick={() => onPopout('window')}
          className={`${BUTTON} ${canPip ? 'border-border-strong text-primary border' : 'bg-accent-bg text-on-accent'}`}
        >
          <NewWindowIcon className="size-[18px]" />
          {t('cowatch.chat.popout.window')}
        </button>
      </div>
    </section>
  )
}
