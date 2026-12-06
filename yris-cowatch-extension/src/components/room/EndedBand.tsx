import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { SECONDARY_BUTTON_SMALL } from '@/components/room/buttons'
import { openLobby } from '@/lib/room/panel-ui'

/**
 * P30 종료 띠(SPEC-FDH-234-ext-room §3.5 · SD-20 · Figma FDH-234 P30) — 보이는 방이 끝나면 머리줄 아래에
 * 둔다. 싱크 바·채팅 자리는 그대로다. 회원에게는 `room.ended` 사유와 상관없이 같은 문구이고, 비회원이 회원이
 * 모두 나가 끝난 방을 보면 제목을 그 사유로 바꾼다(`membersLeft` — 「끝났어요」가 두 번 나오지 않게 한 줄).
 */
export function EndedBand({ membersLeft = false }: { membersLeft?: boolean }) {
  const { t } = useTranslation()
  const titleId = useId()

  return (
    <div
      role="status"
      aria-labelledby={titleId}
      className="border-border bg-body flex items-center gap-2 border-b py-2 pr-3 pl-4"
    >
      <p
        id={titleId}
        className="text-primary min-w-0 flex-1 text-[13px] leading-[16px] font-bold"
      >
        {t(membersLeft ? 'panel.ended.membersLeft' : 'panel.ended.title')}
      </p>
      {/* P30만 작게(사용자 지시), Figma P30은 44px. */}
      <button
        type="button"
        onClick={openLobby}
        className={SECONDARY_BUTTON_SMALL}
      >
        {t('panel.toLobby')}
      </button>
    </div>
  )
}
