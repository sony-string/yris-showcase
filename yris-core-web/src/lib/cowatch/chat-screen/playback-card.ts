import type { TFunction } from 'i18next'
import { isNetflix, type OttProvider } from '@/lib/cowatch-ott'
import type { StatusView } from '@/lib/cowatch/realtime/types'
import type { SyncStatus } from '@/lib/cowatch/sync/schemas'
import { episodeLabel, type EpisodeRef } from '@/lib/cowatch/sync/format'
import type { SyncFeedState } from './sync-feed'

/**
 * 재생 카드 상태 줄(SPEC-FDH-344-chat-web §3.3) — 위에서부터 첫 맞는 줄이다. 줄 5~8의 순서와 문구는 확장 싱크
 * 바의 참가자 안내(`sync-engine.ts` `notice()`)와 같다. 줄 0은 표에 없는 「첫 상태를 받기 전」이다 — 처음 연결하는
 * 동안과 전체 상태(재생 상태)를 아직 받지 못한 동안이고, 카드는 자리만 그린다.
 */

export type CardTone = 'ok' | 'warn' | 'idle'

/** `open` 방 OTT 열기 · `waiting` 꺼진 열기(연결되면) · `reconnect` 「다시 연결」 · `none` 버튼 없음. */
export type CardButton = 'open' | 'waiting' | 'reconnect' | 'none'

export interface CardLine {
  row: 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9
  tone: CardTone
  /** 상태 줄 문구 키. 줄 0은 없다. */
  labelKey: string | null
  /** 상태 줄 아래 한 줄 문구 키. */
  noteKey: string | null
  button: CardButton
  /** 방 재생 위치 — `live` 1초마다 · `frozen` 끊긴 순간 값을 흐리게 · `hidden` 없음. */
  time: 'live' | 'frozen' | 'hidden'
  /** 상태 줄 옆 「회차 · 방장 닉네임」. */
  showMeta: boolean
}

export interface CardFacts {
  ended: boolean
  connection: StatusView['status']
  /** 회차가 바뀐 뒤 강조 중(1분 · 열기를 누르면 끝). */
  highlighted: boolean
  /** 복사한 방 상태의 `hostOnline` — 방장이 참여자 목록에 있음. */
  hostOnline: boolean
  feed: SyncFeedState
}

const STATUS_ROW: Record<
  SyncStatus,
  Pick<CardLine, 'row' | 'tone' | 'labelKey'>
> = {
  AD: { row: 8, tone: 'warn', labelKey: 'cowatch.sync.status.hostAd' },
  BUFFERING: {
    row: 8,
    tone: 'warn',
    labelKey: 'cowatch.sync.status.hostBuffering',
  },
  PREPARING: {
    row: 9,
    tone: 'idle',
    labelKey: 'cowatch.sync.status.preparing',
  },
  PLAYING: { row: 9, tone: 'ok', labelKey: 'cowatch.sync.status.playing' },
  PAUSED: { row: 9, tone: 'idle', labelKey: 'cowatch.sync.status.paused' },
}

const live = (line: Pick<CardLine, 'row' | 'tone' | 'labelKey'>): CardLine => ({
  ...line,
  noteKey: null,
  button: 'open',
  time: 'live',
  showMeta: true,
})

export function cardLine(facts: CardFacts): CardLine {
  const { connection, feed } = facts
  if (facts.ended) {
    return {
      row: 1,
      tone: 'idle',
      labelKey: 'cowatch.sync.status.ended',
      noteKey: 'panel.ended.title',
      button: 'none',
      time: 'hidden',
      showMeta: false,
    }
  }
  if (connection === 'stopped') {
    return {
      row: 2,
      tone: 'idle',
      labelKey: 'cowatch.sync.card.connectionLost.title',
      noteKey: 'cowatch.sync.card.connectionLost.body',
      button: 'reconnect',
      time: 'frozen',
      showMeta: false,
    }
  }
  // 「다시 연결」을 누른 뒤의 연결 중도 끊긴 것으로 본다 — 처음 연결하는 동안(받은 상태 없음)만 줄 0이다.
  if (
    connection === 'reconnecting' ||
    (connection !== 'connected' && feed.position !== null)
  ) {
    return {
      row: 3,
      tone: 'idle',
      labelKey: 'cowatch.sync.card.reconnecting.title',
      noteKey: 'cowatch.sync.card.reconnecting.body',
      button: 'waiting',
      time: 'frozen',
      showMeta: false,
    }
  }
  if (connection !== 'connected' || feed.full === null) {
    return {
      row: 0,
      tone: 'idle',
      labelKey: null,
      noteKey: null,
      button: 'waiting',
      time: 'hidden',
      showMeta: false,
    }
  }
  if (facts.highlighted) {
    return live({
      row: 4,
      tone: 'ok',
      labelKey: 'cowatch.chat.card.episodeChanged',
    })
  }
  if (!facts.hostOnline) {
    return live({
      row: 5,
      tone: 'warn',
      labelKey: 'cowatch.sync.status.hostAway',
    })
  }
  if (feed.awaitingNewHost) {
    return live({
      row: 6,
      tone: 'warn',
      labelKey: 'cowatch.sync.status.newHost',
    })
  }
  if (feed.silenced) {
    return live({
      row: 7,
      tone: 'warn',
      labelKey: 'cowatch.sync.status.hostSilent',
    })
  }
  return live(STATUS_ROW[feed.full.status])
}

/**
 * 「<방 OTT>에서 열기」 주소 — 넷플릭스 방이면 `ott.url`에 `t=<방 재생 위치의 초, 소수점 버림>`을 넣는다(준비중이면
 * 넣지 않는다). 그 밖의 OTT(TVING·쿠팡플레이·모름)는 시작 위치 없이 주소를 그대로 연다(SPEC-FDH-409-web §3.9). 주소가 없거나
 * 읽을 수 없으면 `null`(열 수 없음).
 */
export function ottHref(
  url: string | null | undefined,
  positionMs: number | null,
  status: SyncStatus | null,
  provider: OttProvider | null,
): string | null {
  if (!url) return null
  let parsed: URL
  try {
    parsed = new URL(url)
  } catch {
    return null
  }
  if (isNetflix(provider) && status !== 'PREPARING' && positionMs !== null) {
    parsed.searchParams.set('t', String(Math.floor(positionMs / 1000)))
  }
  return parsed.toString()
}

/** 회차 글자 — 복사한 `episodeLabel()`의 문구로 만든다. */
export function episodeText(episode: EpisodeRef, t: TFunction): string {
  const { key, values } = episodeLabel(episode)
  return t(`cowatch.sync.${key}`, values)
}

/**
 * 회차 바뀜의 <회차> 글자 — 시즌이 같으면 「6화」, 바뀌면 「시즌 2 · 1화」(SPEC-FDH-344-chat-web §2 「재생 카드」).
 */
export function changedEpisodeText(
  next: EpisodeRef,
  previous: EpisodeRef,
  t: TFunction,
): string {
  const isSameSeason = next.season === previous.season
  return episodeText(
    isSameSeason ? { season: null, episode: next.episode } : next,
    t,
  )
}
