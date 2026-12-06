import { useTranslation } from 'react-i18next'
import type { PopoutKind } from '@/lib/cowatch/popout'
import { PipIcon } from './icons'

/**
 * 채팅을 띄운 동안 원래 탭의 채팅 열 자리(SPEC-FDH-344-popout §2 「띄우기」, 시안 PcChat `popped`) — 어디서 보고
 * 있는지와 「이 탭으로 돌려놓기」. 돌려놓기는 띄운 창을 닫기만 한다 — 채팅을 이 탭에 다시 그리는 것은 그 창의
 * 닫힘 처리 하나가 한다.
 */
export function PopoutNotice({
  kind,
  onRestore,
}: {
  kind: PopoutKind
  onRestore(): void
}) {
  const { t } = useTranslation()
  const where = kind === 'pip' ? 'inPip' : 'inWindow'

  return (
    <div className="border-border-strong bg-surface flex h-full flex-col items-center justify-center gap-2.5 rounded-lg border-[1.5px] border-dashed px-8 text-center">
      <span className="bg-hover flex size-14 items-center justify-center rounded-full">
        <PipIcon className="text-secondary size-[26px]" strokeWidth={1.9} />
      </span>
      <h2 className="text-primary mt-1 text-lg leading-[1.4] font-bold">
        {t(`cowatch.chat.popout.${where}Title`)}
      </h2>
      <p className="text-secondary text-sm">
        {t(`cowatch.chat.popout.${where}Body`)}
      </p>
      <button
        type="button"
        onClick={onRestore}
        className="border-border-strong text-primary mt-2.5 h-11 rounded-md border px-[18px] text-[14.5px] font-bold"
      >
        {t('cowatch.chat.popout.restore')}
      </button>
    </div>
  )
}
