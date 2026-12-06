import type { SyncView } from '@/sync/engine/types'
import type {
  BarArg,
  BarCard,
  BarLocal,
  BarModel,
  BarText,
  BarTone,
  BarTop,
  CardButton,
  SyncBarState,
} from '@/sync/bar/bar-model'
import { countdown, episodeLabel } from '@/sync/bar/format'

type Room = NonNullable<SyncView['room']>
type Host = NonNullable<SyncView['host']>
type Notice = NonNullable<SyncView['notice']>

/** 짧은 안내(Snapped·AheadSnapped)를 보이는 시간(§3.2 참가자 15·16). */
export const NOTICE_MS = 3000
/** HostIntro를 보이는 시간(§3.2 방장 13). */
export const INTRO_MS = 10_000
/** HostRevoked를 보이는 시간(§3.2 공통 7). */
export const REVOKED_MS = 10_000

/** 방장 칸이 없는 방장 화면 모델(엔진은 방장이면 늘 채운다)을 그릴 때 쓰는 값. */
const IDLE_HOST: Host = {
  phase: 'idle',
  nextAtMs: null,
  canNext: false,
  becameHostAtMs: null,
}

/** 지금 그리는 짧은 안내. 키는 안내마다 다르다(같은 안내면 시각을 고정한다). */
export function activeNotice(
  view: SyncView | null,
): { kind: 'ahead' | 'aligned'; key: string } | null {
  const room = view?.room ?? null
  if (view === null || room === null) return null
  const { aheadCorrectedAtMs, alignedAtMs } = view.me
  if (
    aheadCorrectedAtMs !== null &&
    view.nowMs - aheadCorrectedAtMs < NOTICE_MS
  ) {
    return { kind: 'ahead', key: `ahead:${aheadCorrectedAtMs}` }
  }
  if (
    room.status === 'PLAYING' &&
    alignedAtMs !== null &&
    view.nowMs - alignedAtMs < NOTICE_MS
  ) {
    return { kind: 'aligned', key: `aligned:${alignedAtMs}` }
  }
  return null
}

/** 편성표처럼 기기 시간대와 상관없이 KST 24시간제로 쓴다 — 편성표의 주·30분 칸이 KST 기준이다. */
const SCHEDULE_CLOCK = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'Asia/Seoul',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
})

/** 방 스냅샷 `scheduledStartsAt` → KST 「21:00」. 편성 방이 아니거나 읽을 수 없으면 `null`. */
function scheduledClock(scheduledStartsAt: string | null): string | null {
  if (scheduledStartsAt === null) return null
  const ms = Date.parse(scheduledStartsAt)
  return Number.isNaN(ms) ? null : SCHEDULE_CLOCK.format(ms)
}

function episodeValue(room: Room): string {
  return room.episode.episode === null ? '?' : String(room.episode.episode)
}

function hostName(view: SyncView): BarText {
  const nickname = view.hostDisplay?.nickname ?? null
  return {
    key: 'top.host',
    values: { nickname: nickname ?? { key: 'top.unknownName' } },
  }
}

/** 「방」 = 방 상태 문구(BUFFERING·AD는 「중지」, §3.4 아래 줄). */
function roomStatusKey(room: Room): string {
  if (room.status === 'PREPARING') return 'status.preparing'
  return room.status === 'PLAYING' ? 'status.playing' : 'status.paused'
}

/** 「시각」 = 세부 `clock(room.referenceMs)`. PLAYING이면 쓰지 않는다(§3.4 아래 줄). */
function roomClock(room: Room): BarArg | null {
  return room.status === 'PLAYING'
    ? null
    : { fmt: 'clock', ms: room.referenceMs }
}

function liveTone(room: Room): BarTone {
  return room.status === 'PLAYING' ? 'live' : 'idle'
}

function top(
  view: SyncView,
  status: string,
  detail: BarArg | null,
  tone: BarTone,
): BarTop {
  const room = view.room
  return {
    episode: room === null ? null : episodeLabel(room.episode),
    host: view.role === 'participant' ? hostName(view) : null,
    status,
    detail,
    tone,
  }
}

/** 윗줄 「방 · 시각」(방장 표와 참가자 HostPaused·FinalNearEnd·InSync). */
function roomTop(view: SyncView, room: Room): BarTop {
  return top(view, roomStatusKey(room), roomClock(room), liveTone(room))
}

function card(
  title: string,
  body: string,
  values: Record<string, BarArg> = {},
  alert = false,
): BarCard {
  return { title, body, values, alert, button: null, buttonLabel: null }
}

const BUTTON_LABEL: Record<CardButton, string> = {
  resync: 'button.resync',
  openRoomEpisode: 'button.findVideo',
  reconnect: 'button.reconnect',
  nextEpisode: 'button.next',
}

function withButton(
  c: BarCard,
  button: CardButton,
  label: BarText = { key: BUTTON_LABEL[button] },
): BarCard {
  return { ...c, button, buttonLabel: label }
}

/** 「N화로 이동」. 방 회차 번호가 없으면 「방 회차로 이동」(§3.5). */
function goToEpisodeLabel(room: Room): BarText {
  if (room.episode.episode === null) return { key: 'button.goToRoomEpisode' }
  return { key: 'button.goToEpisode', values: { episode: episodeValue(room) } }
}

/** 링크 없음이면 버튼을 빼고 본문을 바꾼다(§3.4 끝 줄). */
function openEpisodeCard(room: Room, c: BarCard, label?: BarText): BarCard {
  if (room.link === 'missing') return { ...c, body: 'card.linkMissing.body' }
  return withButton(c, 'openRoomEpisode', label)
}

/** 고른 변형과 윗줄·카드. 토글은 `pickBar`가 더한다. */
interface Picked {
  state: SyncBarState
  top: BarTop
  card: BarCard | null
}

const NOTICE_DETAIL = {
  ahead: 'detail.aheadSnapped',
  aligned: 'detail.snapped',
} as const

/** 짧은 안내 세부. 시각은 처음 그린 순간에 고정한 값, 아직 그리지 않았으면 지금 기준 위치. */
function noticeDetail(
  view: SyncView,
  room: Room,
  local: BarLocal,
): BarArg | null {
  const notice = activeNotice(view)
  if (notice === null) return null
  const ms = local.noticeTimeMs ?? room.referenceMs
  return {
    key: NOTICE_DETAIL[notice.kind],
    values: { target: { fmt: 'target', ms } },
  }
}

/**
 * 고른 모델의 윗줄이 짧은 안내(Snapped·AheadSnapped)를 그리는가. 더 위 변형이 윗줄을 가리면 안내
 * 조건이 참이어도 거짓이다 — 시각은 이것이 처음 참일 때 고정한다(§2 「짧은 안내」).
 */
export function isNoticeDrawn(model: BarModel | null): boolean {
  return model?.state === 'Snapped' || model?.state === 'AheadSnapped'
}

/** §3.3 참가자 안내 → 변형. 안내 카드에는 버튼이 없다. */
function pickNotice(view: SyncView, notice: Notice): Picked {
  switch (notice.kind) {
    case 'host-away': {
      const { remainingMs } = notice
      return remainingMs === null
        ? {
            state: 'HostGoneSoon',
            top: top(view, 'status.hostAway', null, 'warn'),
            card: card('card.hostAway.title', 'card.hostAway.bodySoon'),
          }
        : {
            state: 'HostGone',
            top: top(view, 'status.hostAway', null, 'warn'),
            card: card('card.hostAway.title', 'card.hostAway.body', {
              seconds: String(countdown(remainingMs)),
            }),
          }
    }
    case 'new-host':
      return {
        state: 'NewHostConnecting',
        top: top(view, 'status.newHost', null, 'idle'),
        card: null,
      }
    case 'host-silent':
      return {
        state: 'HostSilent',
        top: top(view, 'status.hostSilent', null, 'warn'),
        card: card('card.hostSilent.title', 'card.hostSilent.body'),
      }
    case 'host-ad':
      return {
        state: 'HostAd',
        top: top(view, 'status.hostAd', null, 'idle'),
        card: card('card.hostAd.title', 'card.hostAd.body'),
      }
    case 'host-buffering':
      return {
        state: 'HostBuffering',
        top: top(view, 'status.hostBuffering', null, 'idle'),
        card: null,
      }
  }
}

/** §3.2 참가자 표 8~17. */
function pickParticipant(
  view: SyncView,
  room: Room,
  local: BarLocal,
  scheduledStartsAt: string | null,
): Picked {
  const { me, notice } = view
  const episode = episodeValue(room)
  const base = (detail: BarArg | null = null, tone = liveTone(room)) =>
    top(view, roomStatusKey(room), detail, tone)

  if (me.video === 'none') {
    return {
      state: 'NoVideo',
      top: top(view, 'status.stopped', null, 'idle'),
      card: openEpisodeCard(
        room,
        card('card.noVideo.title', 'card.noVideo.body'),
      ),
    }
  }
  if (me.video === 'other-episode') {
    return {
      state: 'OtherEpisode',
      top: base({ key: 'detail.otherEpisode' }, 'warn'),
      card: openEpisodeCard(
        room,
        card('card.otherEpisode.title', 'card.otherEpisode.body', { episode }),
        goToEpisodeLabel(room),
      ),
    }
  }
  const isHostNotice =
    notice?.kind === 'host-away' || notice?.kind === 'new-host'
  if (notice !== null && !(local.closing === true && isHostNotice))
    return pickNotice(view, notice)
  if (me.waitingNext) {
    const title = room.finalEpisode
      ? 'card.nextWaiting.titleFinal'
      : 'card.nextWaiting.title'
    return {
      state: 'NextWaiting',
      top: top(view, 'status.waitingNext', null, 'idle'),
      card: card(title, 'card.nextWaiting.body', { episode }),
    }
  }
  if (room.status === 'PREPARING') {
    // 편성 방은 방장(봇)이 편성 시각에 시작한다 — 카드 글자만 바꾸고 변형·윗줄은 그대로다(FDH-337 Figma N9).
    const time = scheduledClock(scheduledStartsAt)
    return {
      state: 'WaitingStart',
      top: base(),
      card:
        time === null
          ? card('card.waitingStart.title', 'card.waitingStart.body', {
              episode,
            })
          : card('card.scheduledStart.title', 'card.scheduledStart.body', {
              episode,
              time,
            }),
    }
  }
  if (me.syncing) {
    return {
      state: 'Syncing',
      top: top(view, 'status.syncing', null, 'idle'),
      card: null,
    }
  }
  if (me.syncNeeded) {
    const gapArg: BarArg = { fmt: 'gap', ms: me.diffMs ?? 0 }
    const behind: BarArg = { key: 'detail.behind', values: { gap: gapArg } }
    if (room.status === 'PLAYING') {
      return {
        state: 'Drift',
        top: base(behind, 'warn'),
        card: withButton(
          card('card.drift.title', 'card.drift.body', { gap: gapArg }),
          'resync',
        ),
      }
    }
    return {
      state: 'PausedDrift',
      top: base(behind, 'warn'),
      card: withButton(
        card('card.pausedDrift.title', 'card.pausedDrift.body', {
          time: { fmt: 'clock', ms: room.referenceMs },
          target: { fmt: 'target', ms: room.referenceMs },
        }),
        'resync',
      ),
    }
  }
  const notified = activeNotice(view)
  if (notified !== null) {
    return {
      state: notified.kind === 'ahead' ? 'AheadSnapped' : 'Snapped',
      top: base(noticeDetail(view, room, local)),
      card: null,
    }
  }
  // 멈춤 안내가 마지막 회차 안내보다 먼저다. 참가자에게는 「재생 버튼」을 말하지 않는다.
  if (room.status !== 'PLAYING') {
    return {
      state: 'HostPaused',
      top: roomTop(view, room),
      card: card('card.pausedByHost.title', 'card.pausedByHost.body'),
    }
  }
  if (view.finalNearEnd) {
    return {
      state: 'FinalNearEnd',
      top: roomTop(view, room),
      card: card('card.finalNearEnd.title', 'card.finalNearEnd.body', {
        episode,
      }),
    }
  }
  return { state: 'InSync', top: roomTop(view, room), card: null }
}

/** 「내가 방장이에요」 카드. 방장이 된 직후 10초(HostIntro)와 재생 중 방장 화면(Host)이 같이 쓴다. */
function hostCard(): BarCard {
  return card('card.hostIntro.title', 'card.hostIntro.body')
}

/** §3.2 방장 표 8~16. 방장 버튼은 「다시 찾기」·「N화로 이동」·「다음 화로」뿐(SD-25). */
function pickHost(view: SyncView, room: Room, host: Host): Picked {
  const { me } = view
  const episode = episodeValue(room)
  const roomLine = roomTop(view, room)

  if (me.video === 'none') {
    const ready = room.status === 'PREPARING'
    return {
      state: ready ? 'HostNoVideoReady' : 'HostNoVideo',
      top: ready ? roomLine : top(view, 'status.hostNoVideo', null, 'warn'),
      card: openEpisodeCard(
        room,
        card(
          'card.hostNoVideo.title',
          ready ? 'card.hostNoVideo.bodyReady' : 'card.hostNoVideo.body',
        ),
      ),
    }
  }
  if (me.video === 'other-episode') {
    return {
      state: 'HostOtherEpisode',
      top: top(view, 'status.hostOtherEpisode', null, 'warn'),
      card: openEpisodeCard(
        room,
        card('card.otherEpisode.title', 'card.hostOtherEpisode.body', {
          episode,
        }),
        goToEpisodeLabel(room),
      ),
    }
  }
  if (host.phase === 'aligning') {
    return {
      state: 'HostAligning',
      top: top(view, 'status.aligning', null, 'idle'),
      card: null,
    }
  }
  if (host.canNext) {
    return {
      state: 'HostNearEnd',
      top: roomLine,
      card: withButton(
        card('card.hostNearEnd.title', 'card.hostNearEnd.body', { episode }),
        'nextEpisode',
      ),
    }
  }
  if (room.status === 'PREPARING') {
    return {
      state: 'HostReady',
      top: roomLine,
      card: card('card.hostReady.title', 'card.hostReady.body'),
    }
  }
  if (
    host.becameHostAtMs !== null &&
    view.nowMs - host.becameHostAtMs < INTRO_MS
  ) {
    return { state: 'HostIntro', top: roomLine, card: hostCard() }
  }
  // 방장이 멈춘 방(PAUSED)만 「재생 버튼」 안내. BUFFERING·AD는 카드 없는 HostRoomPaused다.
  if (room.status === 'PAUSED') {
    return {
      state: 'HostPausedPlay',
      top: roomLine,
      card: card('card.hostPausedPlay.title', 'card.hostPausedPlay.body'),
    }
  }
  if (view.finalNearEnd) {
    return {
      state: 'HostFinalNearEnd',
      top: roomLine,
      card: card('card.finalNearEnd.title', 'card.finalNearEnd.body', {
        episode,
      }),
    }
  }
  // 재생 중인 방장 화면에는 「내가 방장이에요」를 늘 둔다(SD-39). BUFFERING·AD는 카드 없는 HostRoomPaused다.
  if (room.status === 'PLAYING') {
    return { state: 'Host', top: roomLine, card: hostCard() }
  }
  return {
    state: 'HostRoomPaused',
    top: roomLine,
    card: null,
  }
}

function assemble(pick: Picked, local: BarLocal): BarModel {
  return {
    ...pick,
    toggle: pick.card === null ? null : local.collapsed ? 'closed' : 'open',
  }
}

/** 카드·토글 없는 윗줄만(방 종료·Loading). */
function topOnly(state: SyncBarState, top: BarTop): BarModel {
  return { state, top, card: null, toggle: null }
}

/**
 * 변형 고르기(§3.2). 위에서부터 처음 맞는 변형 하나를 고르는 순수 함수다. `null` = 그리지 않음.
 * 판단(차이·90%·안내 순서 등)은 하지 않고 `SyncView` 값을 그대로 옮긴다.
 *
 * `scheduledStartsAt`은 지금 방 스냅샷의 편성 시작 시각이다(편성표 계약 「봇 방과 잇기」). 싱크 상태가
 * 아니라 방 응답에 실려 `SyncView` 밖에서 받는다. 참가자 시작 전 카드 문구만 바꾼다.
 */
export function pickBar(
  view: SyncView | null,
  local: BarLocal,
  scheduledStartsAt: string | null = null,
): BarModel | null {
  if (view?.closed === 'kicked') return null
  const room = view?.room ?? null

  if (view !== null && room?.completed) {
    return assemble(
      {
        state: 'Completed',
        top: top(view, 'status.completed', null, 'idle'),
        card: card('card.completed.title', 'card.completed.body', {
          episode: episodeValue(room),
        }),
      },
      local,
    )
  }
  if (view?.closed === 'ended') {
    return topOnly('Collapsed', top(view, 'status.ended', null, 'idle'))
  }
  if (
    view !== null &&
    (view.connection === 'stopped' || view.connection === 'failed')
  ) {
    return assemble(
      {
        state: 'ConnectionLost',
        top: top(view, 'status.stopped', null, 'idle'),
        card: withButton(
          card(
            'card.connectionLost.title',
            'card.connectionLost.body',
            {},
            true,
          ),
          'reconnect',
        ),
      },
      local,
    )
  }
  if (view !== null && view.connection === 'reconnecting') {
    return assemble(
      {
        state: 'Reconnecting',
        top: top(view, 'status.stopped', null, 'idle'),
        card: card('card.reconnecting.title', 'card.reconnecting.body'),
      },
      local,
    )
  }
  if (
    view === null ||
    room === null ||
    view.connection === 'subscribing' ||
    view.connection === null
  ) {
    return topOnly('Loading', {
      episode: null,
      host: null,
      status: 'status.loading',
      detail: null,
      tone: 'idle',
    })
  }
  if (
    local.revokedSinceMs !== null &&
    view.nowMs - local.revokedSinceMs < REVOKED_MS
  ) {
    const nickname: BarArg = view.hostDisplay?.nickname ?? {
      key: 'top.unknownName',
    }
    return assemble(
      {
        state: 'HostRevoked',
        top: {
          ...top(view, 'status.revoked', null, 'warn'),
          host: hostName(view),
        },
        card: card('card.hostRevoked.title', 'card.hostRevoked.body', {
          nickname,
        }),
      },
      local,
    )
  }
  if (view.role === 'host') {
    return assemble(pickHost(view, room, view.host ?? IDLE_HOST), local)
  }
  return assemble(pickParticipant(view, room, local, scheduledStartsAt), local)
}
