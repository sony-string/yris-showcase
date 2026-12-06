import { Button } from '@astryxdesign/core/Button'
import { Icon, type IconType } from '@astryxdesign/core/Icon'
import type { IconName } from '@astryxdesign/core/Icon'
import {
  cardTexts,
  type BarCard,
  type CardButton,
  type SyncBarState,
} from '@/sync/bar/bar-model'
import {
  CrownIcon,
  MonitorIcon,
  PauseIcon,
  SkipNextIcon,
  SyncIcon,
  WifiOffIcon,
} from '@/sync/bar/icons'
import { ignoreKeyRepeat } from '@/sync/bar/use-bar-local'
import { useBarTranslate } from '@/sync/bar/use-bar-translate'

type CardIcon = IconType | IconName

const CARD_ICON: Partial<Record<SyncBarState, CardIcon>> = {
  WaitingStart: 'clock',
  Drift: SyncIcon,
  PausedDrift: PauseIcon,
  OtherEpisode: MonitorIcon,
  HostOtherEpisode: MonitorIcon,
  NextWaiting: SkipNextIcon,
  HostNearEnd: SkipNextIcon,
  Completed: 'success',
  NoVideo: 'warning',
  HostNoVideo: 'warning',
  HostNoVideoReady: 'warning',
  Reconnecting: WifiOffIcon,
  ConnectionLost: WifiOffIcon,
  HostGone: WifiOffIcon,
  HostGoneSoon: WifiOffIcon,
  HostSilent: WifiOffIcon,
  HostAd: MonitorIcon,
  HostReady: CrownIcon,
  HostIntro: CrownIcon,
  Host: CrownIcon,
  HostRevoked: 'info',
  HostPausedPlay: PauseIcon,
  HostPaused: PauseIcon,
  HostFinalNearEnd: 'clock',
  FinalNearEnd: 'clock',
}

/** 카드 왕관 18px. Astryx 아이콘 눈금(12·16·20·24) 밖이라 크기만 덮는다(SPEC §3.7, SD-39). */
const CROWN_SIZE = { width: '1.125rem', height: '1.125rem' }

/**
 * 주된 동작(검은 버튼) — 「다시 찾기」만 흰 버튼이다(Figma). `openRoomEpisode`는 문구로 가른다:
 * 「N화로 이동」·「방 회차로 이동」은 검은 버튼.
 */
function isPrimary(card: BarCard): boolean {
  return card.buttonLabel?.key !== 'button.findVideo'
}

interface SyncCardProps {
  state: SyncBarState
  card: BarCard
  onButton(button: CardButton): void
}

/**
 * 싱크 바 카드(아이콘·제목·본문·버튼 하나). ConnectionLost만 `role="alert"`로 그리고, 새 카드가
 * 떠도 포커스는 옮기지 않는다(§2 「접근성」). 버튼을 키보드로 누르고 있어도 누름 한 번에 한 번만
 * 부른다(§2 「카드 버튼」).
 */
export function SyncCard({ state, card, onButton }: SyncCardProps) {
  const { t, language } = useBarTranslate()
  const texts = cardTexts(card, t, language)
  const icon = CARD_ICON[state]
  const stacked = card.button === 'nextEpisode'
  const { button } = card

  const action =
    button === null || texts.button === null ? null : (
      <Button
        label={texts.button}
        size="sm"
        variant={isPrimary(card) ? 'primary' : 'secondary'}
        onKeyDown={ignoreKeyRepeat}
        onClick={() => onButton(button)}
      />
    )

  return (
    <div
      role={card.alert ? 'alert' : undefined}
      className="bg-muted mx-4 mb-3 flex items-center gap-3 rounded-md px-3 py-3"
    >
      {icon !== undefined && (
        <Icon
          icon={icon}
          size="md"
          color="secondary"
          style={icon === CrownIcon ? CROWN_SIZE : undefined}
        />
      )}
      <div className="min-w-0 flex-1">
        <p className="text-primary text-sm font-bold">{texts.title}</p>
        <p className="text-secondary text-xs">{texts.body}</p>
        {stacked && action !== null && <div className="mt-2">{action}</div>}
      </div>
      {!stacked && action}
    </div>
  )
}
