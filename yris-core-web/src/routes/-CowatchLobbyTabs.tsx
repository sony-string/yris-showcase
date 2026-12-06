import { forwardRef, useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Tab, TabList } from '@astryxdesign/core/TabList'
import type { LobbyVisibility } from '@/api/cowatch-rooms'
import { useOpenScheduleModal } from '@/hooks/use-open-schedule-modal'
import { useLobbyActions } from '@/lib/cowatch-lobby-actions'
import {
  ScheduleCoachmark,
  ScheduleCoachmarkHighlight,
} from './-CowatchScheduleCoachmark'
import { useScheduleCoachmark } from './-use-schedule-coachmark'

/** 탭 값 — 「전체」는 주소에 방 종류가 없는 상태다. */
const ALL = 'all'

/**
 * 탭 글자 16px — 고른 탭은 Bold·기본 글자색, 나머지는 Medium·보조 글자색(시안 1a). 탭 높이는 40이고, 34인
 * 「방 만들기」는 아래를 6 띄워 구분선에 붙지 않게 둔다 — 줄이 아래 정렬이라 그대로 두면 버튼 아래 끝이 구분선에
 * 닿아 버튼이 커 보인다. 탭의 좌우 여백은 밑줄 막대의 폭을 정하므로 그대로 두고, 탭 목록을 여백만큼 왼쪽으로
 * 당겨 글자를 제목과 맞춘다.
 */
const TAB =
  'h-10 text-[16px] font-medium text-secondary aria-[current=page]:font-bold aria-[current=page]:text-primary'

interface CowatchLobbyTabsProps {
  visibility: LobbyVisibility | undefined
  onVisibilityChange: (visibility: LobbyVisibility | undefined) => void
}

/**
 * 탭 줄 — 방 종류 탭과 오른쪽 끝 「편성표」·「방 만들기」, 그 아래 전체 폭 구분선.
 *
 * 좁은 폭(md 미만)에서는 「방 만들기」를 그리지 않는다 — 같이보기는 PC 크롬 계열에서만 쓸 수 있어 모바일
 * 로비는 둘러보기용이다. 「편성표」는 둘러보기에도 쓰여 모바일에서도 보인다. 구분선은 탭의 밑줄이 아니라
 * 줄 전체의 아래 테두리라 버튼 밑까지 간다.
 *
 * 편성표 안내를 닫기 전이면 「편성표」에 보라 링을 두르고 아래에 말풍선을 띄운다(`useScheduleCoachmark`). 말풍선은
 * 버튼 묶음 오른쪽 끝에 맞추고, 탭 순서가 「편성표」 → 안내 닫기 → 「방 만들기」가 되게 그 사이에 둔다.
 */
export const CowatchLobbyTabs = forwardRef<
  HTMLDivElement,
  CowatchLobbyTabsProps
>(function CowatchLobbyTabs({ visibility, onVisibilityChange }, ref) {
  const { t } = useTranslation()
  const actions = useLobbyActions()
  const openSchedule = useOpenScheduleModal()
  const coachmark = useScheduleCoachmark()
  const coachmarkTitleId = useId()
  const coachmarkHintId = useId()

  function handleTabChange(value: string) {
    onVisibilityChange(
      value === 'public' || value === 'private' ? value : undefined,
    )
  }

  return (
    <div
      ref={ref}
      className="border-border flex items-end justify-between gap-3 border-b"
    >
      <TabList
        value={visibility ?? ALL}
        onChange={handleTabChange}
        className="-ml-3 gap-1"
      >
        <Tab value={ALL} label={t('cowatch.lobby.tab.all')} className={TAB} />
        <Tab
          value="public"
          label={t('cowatch.lobby.tab.public')}
          className={TAB}
        />
        <Tab
          value="private"
          label={t('cowatch.lobby.tab.private')}
          className={TAB}
        />
      </TabList>
      <div className="relative mb-1.5 flex shrink-0 items-center gap-2">
        <span className="relative flex">
          <Button
            label={t('cowatch.schedule.open')}
            variant="secondary"
            className="h-[34px] rounded-[10px] px-3.5 text-base font-bold"
            aria-describedby={
              coachmark.isShown
                ? `${coachmarkTitleId} ${coachmarkHintId}`
                : undefined
            }
            onClick={openSchedule}
          />
          {coachmark.isShown && <ScheduleCoachmarkHighlight />}
        </span>
        {coachmark.isShown && (
          <ScheduleCoachmark
            titleId={coachmarkTitleId}
            hintId={coachmarkHintId}
            onDismiss={coachmark.dismiss}
          />
        )}
        <div className="hidden md:block">
          <Button
            label={t('cowatch.lobby.create')}
            variant="primary"
            className="h-[34px] rounded-[10px] px-3.5 text-base font-bold"
            onClick={() => actions.run({ kind: 'create' })}
          />
        </div>
      </div>
    </div>
  )
})
