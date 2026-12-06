import { Icon, type IconType } from '@astryxdesign/core/Icon'
import { Skeleton } from '@astryxdesign/core/Skeleton'
import {
  resolveText,
  topStatusText,
  type BarModel,
  type BarTone,
  type SyncBarState,
} from '@/sync/bar/bar-model'
import { CrownIcon, PauseIcon, SyncIcon } from '@/sync/bar/icons'
import { SyncToggle } from '@/sync/bar/SyncToggle'
import { useBarTranslate } from '@/sync/bar/use-bar-translate'

const DOT_CLASS: Record<BarTone, string> = {
  live: 'bg-success',
  warn: 'bg-warning',
  idle: 'bg-disabled',
}

const STATUS_CLASS: Record<BarTone, string> = {
  live: 'text-secondary',
  warn: 'text-warning',
  idle: 'text-secondary',
}

/** 왕관이 붙는 방장 상태 문구(Figma `3544:118`, SPEC §3.7, SD-39). */
const CROWN_STATUS_CLASS = 'text-primary'

/** 윗줄 왕관 14px. Astryx 아이콘 눈금(12·16·20·24) 밖이라 크기만 덮는다(SPEC §3.7, SD-39). */
const CROWN_SIZE = { width: '0.875rem', height: '0.875rem' }

const SYNC_STATES = new Set<SyncBarState>([
  'Loading',
  'Syncing',
  'Snapped',
  'AheadSnapped',
  'NewHostConnecting',
  'HostAligning',
])

const CROWN_STATES = new Set<SyncBarState>([
  'Host',
  'HostIntro',
  'HostRoomPaused',
  'HostPausedPlay',
  'HostNearEnd',
  'HostFinalNearEnd',
])

const CLOCK_STATES = new Set<SyncBarState>([
  'NextWaiting',
  'HostAd',
  'HostBuffering',
])

/** 상태 문구 앞 아이콘(Figma 변형마다). 장식이라 읽히지 않는다. */
function statusIcon(model: BarModel): IconType | 'clock' | 'warning' | null {
  if (SYNC_STATES.has(model.state)) return SyncIcon
  if (CROWN_STATES.has(model.state)) return CrownIcon
  if (model.state === 'HostNoVideo') return 'warning'
  if (CLOCK_STATES.has(model.state)) return 'clock'
  if (model.top.status === 'status.preparing') return 'clock'
  if (model.top.status === 'status.paused') return PauseIcon
  return null
}

interface TopLineProps {
  model: BarModel
  onToggle(): void
}

/**
 * 싱크 바 윗줄(§2 「윗줄」). 회차와 상태 문구는 줄이지 않고 방장 이름만 한 줄 말줄임한다. 불러오는
 * 중에는 회차·이름 자리를 자리표시로 둔다.
 */
export function TopLine({ model, onToggle }: TopLineProps) {
  const { t, language } = useBarTranslate()
  const { top } = model
  const icon = statusIcon(model)
  const crown = icon === CrownIcon

  return (
    <div className="flex min-h-11 items-center gap-2 px-4 py-2">
      <span
        aria-hidden="true"
        className={`size-2 shrink-0 rounded-full ${DOT_CLASS[top.tone]}`}
      />
      {top.episode === null ? (
        <>
          <Skeleton width={72} height={12} radius="rounded" />
          <Skeleton width={44} height={12} radius="rounded" />
        </>
      ) : (
        <span className="text-primary shrink-0 text-sm font-bold whitespace-nowrap">
          {resolveText(top.episode, t, language)}
        </span>
      )}
      {top.host !== null && (
        <span className="text-secondary min-w-0 truncate text-xs">
          {resolveText(top.host, t, language)}
        </span>
      )}
      <span
        className={`ml-auto flex shrink-0 items-center gap-1 text-xs whitespace-nowrap ${crown ? CROWN_STATUS_CLASS : STATUS_CLASS[top.tone]}`}
      >
        {icon !== null && (
          <Icon icon={icon} size="xsm" style={crown ? CROWN_SIZE : undefined} />
        )}
        <span>{topStatusText(top, t, language)}</span>
      </span>
      {model.toggle !== null && (
        <SyncToggle expanded={model.toggle === 'open'} onToggle={onToggle} />
      )}
    </div>
  )
}
