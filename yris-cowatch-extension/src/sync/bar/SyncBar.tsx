import { useEffect, useRef } from 'react'
import { VisuallyHidden } from '@astryxdesign/core/VisuallyHidden'
import { useVisibleRoom } from '@/stores/open-rooms-store'
import { syncActions } from '@/sync/engine/sync-actions'
import { useSyncViewStore } from '@/sync/engine/sync-view-store'
import {
  KEY_PREFIX,
  cardTexts,
  type BarLocal,
  type BarModel,
  type CardButton,
  type SyncBarState,
  type Translate,
} from '@/sync/bar/bar-model'
import type { Language } from '@/lib/i18n'
import { pickBar } from '@/sync/bar/pick-bar'
import { SyncCard } from '@/sync/bar/SyncCard'
import { useSyncBarUiStore } from '@/sync/bar/sync-bar-ui-store'
import { TopLine } from '@/sync/bar/TopLine'
import {
  useAnnouncement,
  useNoticeTime,
  useRevokedSince,
  type AnnouncementInput,
} from '@/sync/bar/use-bar-local'
import { useBarTranslate } from '@/sync/bar/use-bar-translate'
import { useGuestClosing } from '@/hooks/use-guest-closing'

/** 접혀 있어도 이 변형으로 바뀌면 펼친다(§5 「저절로 펼침」). */
const AUTO_EXPAND = new Set<SyncBarState>([
  'NextWaiting',
  'Completed',
  'Reconnecting',
  'ConnectionLost',
  'HostGone',
  'HostGoneSoon',
  'HostSilent',
  'HostAd',
  'HostIntro',
  'HostRevoked',
  'HostNearEnd',
  'HostPausedPlay',
  'HostFinalNearEnd',
  'HostPaused',
  'FinalNearEnd',
])

/**
 * 저절로 펼침(§2 「접기·펼치기」·§5). 이 방에서 직전 변형이 있고 그와 다른 펼침 목록의 변형으로
 * 바뀔 때만 펼친다. 직전 변형은 방 인스턴스에 살아 지금 방이 바뀌면 지워진다 — 새 방의 첫 변형은
 * 바뀐 변형이 아니라 접힘을 그대로 둔다. 그리지 않음(`null`)과 Loading(첫 상태를 받기 전, 방이
 * 바뀌는 사이 `v`가 잠깐 null — §8)은 방 상태를 보인 변형이 아니라 직전 변형으로 세지 않는다.
 */
function useAutoExpand(state: SyncBarState | null, expand: () => void): void {
  const previousRef = useRef<SyncBarState | null>(null)

  useEffect(() => {
    if (state === null || state === 'Loading') return
    const previous = previousRef.current
    previousRef.current = state
    if (previous !== null && previous !== state && AUTO_EXPAND.has(state)) {
      expand()
    }
  }, [state, expand])
}

/**
 * polite 영역 문구 후보 — 카드 제목, 카드가 없으면 상태 문구. 직전에 넣은 문구와 같으면 카드
 * 본문(§2 「접근성」). ConnectionLost는 경고 카드라 넣지 않는다.
 */
function announcementOf(
  model: BarModel | null,
  t: Translate,
  language: Language,
): AnnouncementInput {
  if (model === null) return { text: '', fallback: null, isAlert: false }
  if (model.card === null) {
    return {
      text: t(KEY_PREFIX + model.top.status),
      fallback: null,
      isAlert: false,
    }
  }
  const texts = cardTexts(model.card, t, language)
  return { text: texts.title, fallback: texts.body, isAlert: model.card.alert }
}

/**
 * 싱크 바(SPEC-FDH-233-sync-bar). 골격 P01의 `syncBar` 자리에 놓인다. 지금 방(연 방 목록 맨 앞)이
 * 바뀌면 방 키로 다시 만들어 안내 시각·옛 방장 시각·직전 변형을 지운다. 접힘은 패널 스토어라
 * 그대로이고, 새 방의 첫 변형으로는 저절로 펼치지 않는다.
 */
export function SyncBar() {
  const room = useVisibleRoom()
  if (room === null) return null
  return (
    <SyncBarRoom
      key={room.roomId}
      roomId={room.roomId}
      scheduledStartsAt={room.snapshot?.scheduledStartsAt ?? null}
    />
  )
}

function SyncBarRoom({
  roomId,
  scheduledStartsAt,
}: {
  roomId: string
  /** 입장 스냅샷의 편성 시작 시각 — 편성 방이 아니거나 스냅샷 전이면 `null`. */
  scheduledStartsAt: string | null
}) {
  const view = useSyncViewStore((state) => state.view)
  const collapsed = useSyncBarUiStore((state) => state.collapsed)
  const toggleCollapsed = useSyncBarUiStore((state) => state.toggle)
  const expand = useSyncBarUiStore((state) => state.expand)
  const { t, language } = useBarTranslate()
  const actions = syncActions(roomId)
  const notice = useNoticeTime(view)
  const revoked = useRevokedSince(view)
  const closing = useGuestClosing(roomId)

  const local: BarLocal = {
    collapsed,
    noticeTimeMs: notice.noticeTimeMs,
    revokedSinceMs: revoked.revokedSinceMs,
    closing,
  }
  const model = pickBar(view, local, scheduledStartsAt)
  notice.fixIfDrawn(model)
  revoked.settle(model)
  const state = model?.state ?? null
  const announcement = useAnnouncement(
    state,
    announcementOf(model, t, language),
  )

  useAutoExpand(state, expand)

  function handleCardButton(button: CardButton) {
    actions[button]()
  }

  if (model === null) return null

  return (
    <div className="border-border bg-surface shrink-0 border-b">
      <TopLine model={model} onToggle={toggleCollapsed} />
      {model.toggle === 'open' && model.card !== null && (
        <SyncCard
          state={model.state}
          card={model.card}
          onButton={handleCardButton}
        />
      )}
      <VisuallyHidden aria-live="polite" data-testid="sync-bar-announcer">
        {/* 넣을 때마다 새 노드라 같은 글이 다시 들어와도 화면 낭독기가 읽는다. */}
        {announcement.text !== '' && (
          <span key={announcement.seq}>{announcement.text}</span>
        )}
      </VisuallyHidden>
    </div>
  )
}
