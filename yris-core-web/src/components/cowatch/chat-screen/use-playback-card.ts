import {
  useEffect,
  useState,
  useSyncExternalStore,
  type RefObject,
} from 'react'
import { useTranslation } from 'react-i18next'
import { useChatRoomContext } from '@/components/cowatch/chat/ChatRoom'
import { useCowatchIdentity } from '@/hooks/use-cowatch-identity'
import { track } from '@/lib/analytics'
import {
  cardLine,
  episodeText,
  ottHref,
  type CardLine,
} from '@/lib/cowatch/chat-screen/playback-card'
import {
  gaLinkProvider,
  isNetflix,
  ottContext,
  roomOtt,
} from '@/lib/cowatch-ott'
import { useConnectionStatus } from '@/lib/cowatch/realtime/react'
import { useRoomState } from '@/lib/cowatch/room/room-state'
import { clock } from '@/lib/cowatch/sync/format'
import { useChatScreen } from './chat-screen-context'

/** 카드의 버튼 — 열기(주소 있음) · 꺼진 열기 · 「다시 연결」 · 없음. */
export type CardAction =
  | { kind: 'open'; href: string; ariaLabel: string }
  | { kind: 'off'; ariaLabel: string }
  | { kind: 'reconnect' }
  | { kind: 'none' }

export interface PlaybackCardView {
  line: CardLine
  status: string | null
  /** 상태 줄 옆 「회차 · 방장 닉네임」 — 줄 1~3에는 없다. */
  meta: string[]
  /** 접힌 카드의 회차 글자. */
  episode: string | null
  time: string | null
  /** 끊긴 동안 멈춘 시각·준비중 시각은 흐린 글자다. */
  isTimeDim: boolean
  note: string | null
  /** 끝난 방의 큰 글자 — 비회원이 회원 없는 방의 기한 만료(`EMPTY_TIMEOUT`)로 끝난 방을 보면 그 까닭을 말한다. */
  endedTitle: string
  /** `ott.url`이 없을 때의 안내 — 어느 줄과도 함께 뜬다(줄 0·1 빼고). */
  noLinkNote: string | null
  action: CardAction
  /** 열기 버튼 글자 — 강조 중이면 「<회차> 열기」. */
  openLabel: string
  openShortLabel: string
  highlighted: boolean
  handleOpen(): void
  reconnect(): void
}

/**
 * 1초마다 다시 그린다 — 타이머는 카드가 그려진 창(`ownerDocument.defaultView`)의 것을 쓰고(띄운 창에 그려져도
 * 그 창 기준으로 돈다), 시각은 이 탭의 `performance.now()`다(받은 시각과 같은 시계 — SPEC-FDH-344-popout).
 */
function useSecondTick(ref: RefObject<HTMLElement | null>): number {
  const [now, setNow] = useState(() => performance.now())
  useEffect(() => {
    const view = ref.current?.ownerDocument.defaultView ?? window
    const timer = view.setInterval(() => setNow(performance.now()), 1000)
    return () => view.clearInterval(timer)
  }, [ref])
  return now
}

/**
 * 재생 카드 셋(펼친 · 접힌 · PC 큰 카드)이 같이 쓰는 값(SPEC-FDH-344-chat-web §3.3).
 *
 * 방 OTT는 방 스냅샷의 `provider`, 없으면 받은 상태의 `ott.provider`다(SPEC-FDH-409-web §3.9). 넷플릭스 방만 「…분
 * …초부터 열기」이고 그 밖은 「<방 OTT>에서 열기」로 주소를 그대로 연다.
 */
export function usePlaybackCard(
  ref: RefObject<HTMLElement | null>,
): PlaybackCardView {
  const { t } = useTranslation()
  const screen = useChatScreen()
  const identity = useCowatchIdentity()
  const chat = useChatRoomContext()
  const connection = useConnectionStatus()
  const roomState = useRoomState(screen.roomId)
  const feed = useSyncExternalStore(screen.feed.subscribe, screen.feed.getState)
  const now = useSecondTick(ref)

  const line = cardLine({
    ended: chat.ended || roomState?.ended === true,
    connection: connection.status,
    highlighted: screen.highlight !== null,
    hostOnline: roomState?.hostOnline ?? true,
    feed,
  })
  // 끊긴 동안은 처음 끊긴 순간의 값에 멈춘다(받은 시각과 같은 단조 시계).
  const at =
    line.time === 'frozen'
      ? Math.min(now, feed.lostAtMs ?? connection.since)
      : now
  const positionMs = screen.feed.referenceMs(at)
  const status = feed.full?.status ?? null
  const provider = roomOtt(screen.room.provider ?? feed.position?.ott?.provider)
  const context = ottContext(provider)
  const ottUrl = feed.position?.ott?.url ?? null
  const episode = feed.position ? episodeText(feed.position.episode, t) : null
  const host = roomState?.hostDisplay?.nickname ?? screen.room.host.nickname

  const totalSeconds = Math.floor((positionMs ?? 0) / 1000)
  const href = ottHref(ottUrl, positionMs, status, provider)
  const openAria =
    isNetflix(provider) && status !== 'PREPARING'
      ? t('cowatch.chat.card.openFrom', {
          minutes: Math.floor(totalSeconds / 60),
          seconds: totalSeconds % 60,
        })
      : t('cowatch.chat.card.open', { context })

  let action: CardAction = { kind: 'none' }
  if (line.button === 'reconnect') action = { kind: 'reconnect' }
  if (line.button === 'waiting') {
    action = { kind: 'off', ariaLabel: t('cowatch.chat.card.openAfterConnect') }
  }
  if (line.button === 'open') {
    action =
      href === null
        ? { kind: 'off', ariaLabel: t('cowatch.chat.card.noLink', { context }) }
        : { kind: 'open', href, ariaLabel: openAria }
  }

  const highlighted = line.row === 4
  return {
    line,
    status: line.labelKey === null ? null : t(line.labelKey),
    meta: line.showMeta
      ? [
          ...(episode === null ? [] : [episode]),
          ...(host === null
            ? []
            : [t('cowatch.sync.top.host', { nickname: host })]),
        ]
      : [],
    episode,
    time:
      line.time === 'hidden' || positionMs === null ? null : clock(positionMs),
    isTimeDim: line.time === 'frozen' || status === 'PREPARING',
    note: line.row === 1 || line.noteKey === null ? null : t(line.noteKey),
    // 종료 사유는 `room.ended` 알림에서만 안다 — 모르면 지금 문구다.
    endedTitle: t(
      identity === 'guest' && roomState?.endReason === 'EMPTY_TIMEOUT'
        ? 'cowatch.guest.endedNoMembers'
        : 'panel.ended.title',
    ),
    noLinkNote:
      line.row > 1 && feed.position !== null && ottUrl === null
        ? t('cowatch.chat.card.noLinkNote', { context })
        : null,
    action,
    openLabel: highlighted
      ? t('cowatch.chat.card.openEpisode', { episode: screen.highlight })
      : t('cowatch.chat.card.open', { context }),
    openShortLabel: highlighted
      ? t('cowatch.chat.card.openEpisode', { episode: screen.highlight })
      : t('cowatch.chat.card.openShort'),
    highlighted,
    handleOpen() {
      // 방문 분석 — 웹 채팅 참여자가 실제로 방 OTT를 연 수(시청으로 이어지는 가장 가까운 신호).
      track('cowatch_ott_open', { link_provider: gaLinkProvider(provider) })
      if (highlighted) screen.endHighlight()
    },
    reconnect: screen.reconnect,
  }
}
