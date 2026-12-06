import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { EmptyState } from '@astryxdesign/core/EmptyState'
import { MonitorIcon } from '@/components/CowatchIcons'
import { useLobbyActions } from '@/lib/cowatch-lobby-actions'
import { TitleShelfBlock } from './-CowatchTitleShelf'

/** 「첫 방 만들기」 주 버튼 — 흰 상자와 띠가 같다. */
const FIRST_ROOM_BUTTON = 'h-11 rounded-md px-5 text-base font-bold'

/**
 * 열린 방 없음(시안 1f) — 제목 18px Bold, 설명 13px Regular, 한 줄로 펴지게 글 묶음 폭 제한을 푼다. 설명은 Astryx가 제목 뒤 `div`로
 * 그린다.
 */
const NONE_TEXT =
  'gap-2.5 py-0 [&_div]:max-w-none [&_h2]:text-[18px] [&_h2]:font-bold [&_h2+div]:text-[13px]'

/**
 * 조건 없이 열린 방이 0개인 로비 — 열린 방이 없다는 안내를 한 줄 띠로 줄이고, 그 아래에 방을 열 수 있는
 * 작품 칸을 둔다. 작품 목록을 못 받았거나 작품이 0개면 띠 대신 흰 상자 하나로 안내한다(시안 1f).
 */
export function CowatchLobbyNone() {
  const { t } = useTranslation()
  const actions = useLobbyActions()
  const firstRoomButton = (
    <Button
      label={t('cowatch.lobby.empty.firstRoom')}
      variant="primary"
      className={`${FIRST_ROOM_BUTTON} shrink-0`}
      onClick={() => actions.run({ kind: 'create' })}
    />
  )

  return (
    <TitleShelfBlock
      fallback={
        <div className="border-border bg-surface rounded-lg border py-18">
          <EmptyState
            className={NONE_TEXT}
            icon={<MonitorIcon className="text-border-strong size-10" />}
            title={t('cowatch.lobby.empty.none')}
            description={t('cowatch.lobby.empty.noneDescription')}
            headingLevel={2}
            actions={firstRoomButton}
          />
        </div>
      }
    >
      <div className="border-border bg-surface flex flex-wrap items-center gap-x-5 gap-y-4 rounded-lg border px-7 py-6">
        <MonitorIcon className="text-border-strong size-9 shrink-0" />
        <div className="flex min-w-0 flex-1 basis-64 flex-col gap-1.5">
          <h2 className="text-primary text-[18px] font-bold">
            {t('cowatch.lobby.empty.none')}
          </h2>
          <p className="text-secondary text-[13px] font-normal">
            {t('cowatch.lobby.empty.noneDescription')}
          </p>
        </div>
        {firstRoomButton}
      </div>
    </TitleShelfBlock>
  )
}
