import type { Language } from '@/lib/i18n'
import { clock, gap, target } from '@/sync/bar/format'

/**
 * 싱크 바 화면 모델(SPEC-FDH-233-sync-bar §3.1). `pickBar`가 만들고 컴포넌트가 그린다.
 *
 * 모델은 언어를 모른다. 언어에 따라 달라지는 값(시각 뒤 「으로」, 「12초」·`12s`)은 `BarArg`로 두고
 * 그릴 때 `resolveArg`가 그 순간 언어로 푼다. 그래서 패널 언어가 바뀌어도 모델을 다시 셈하지 않는다.
 */

/** Figma `FDH233/SyncBar`의 `State=…` 이름 그대로(§3.2·§3.3). */
export type SyncBarState =
  // 공통
  | 'Completed'
  /** 방 종료 윗줄(§3.2 #3) — Collapsed 모양 윗줄만. */
  | 'Collapsed'
  | 'ConnectionLost'
  | 'Reconnecting'
  | 'Loading'
  | 'HostRevoked'
  // 참가자
  | 'NoVideo'
  | 'OtherEpisode'
  | 'HostGone'
  | 'HostGoneSoon'
  | 'NewHostConnecting'
  | 'HostSilent'
  | 'HostAd'
  | 'HostBuffering'
  | 'NextWaiting'
  | 'WaitingStart'
  | 'Syncing'
  | 'Drift'
  | 'PausedDrift'
  | 'AheadSnapped'
  | 'Snapped'
  | 'HostPaused'
  | 'FinalNearEnd'
  | 'InSync'
  // 방장
  | 'HostNoVideoReady'
  | 'HostNoVideo'
  | 'HostOtherEpisode'
  | 'HostAligning'
  | 'HostNearEnd'
  | 'HostReady'
  | 'HostIntro'
  | 'HostPausedPlay'
  | 'HostFinalNearEnd'
  | 'Host'
  | 'HostRoomPaused'

/** `SyncBar` 컴포넌트 로컬 값(§3.1). 접힘만 패널 스토어, 나머지는 컴포넌트 상태다(§5). */
export interface BarLocal {
  collapsed: boolean
  /** Snapped·AheadSnapped를 처음 그린 순간의 `room.referenceMs`. */
  noticeTimeMs: number | null
  /** 지금 방 안에서 역할이 방장 → 참가자로 바뀐 순간의 `v.nowMs`(§2 「방장이 바뀐 옛 방장」). */
  revokedSinceMs: number | null
  /**
   * 비회원에게 곧 끝남 안내가 떠 있다 — 회원이 모두 나간 것이라 방장 부재 안내(「방장 연결 끊김」·「새 방장 연결
   * 중…」)는 그리지 않고 곧 끝남 안내를 앞세운다.
   */
  closing?: boolean
}

/** 문구 키(앞 `cowatch.sync.` 생략)와 보간 값. */
export interface BarText {
  key: string
  values?: Record<string, BarArg>
}

/** 보간 값 하나. 문자열은 그대로, `fmt`는 언어별 형식(§3.5), `BarText`는 다른 문구. */
export type BarArg =
  string | { fmt: 'clock' | 'target' | 'gap'; ms: number } | BarText

/** 상태 점 색. 재생 중 맞음 · 주의 · 그 밖. */
export type BarTone = 'live' | 'warn' | 'idle'

export interface BarTop {
  /** 회차 문구. `null`이면 자리표시(불러오는 중). */
  episode: BarText | null
  /** 방장 이름(`top.host`). 참가자 화면과 HostRevoked만, 방장 화면은 `null`. */
  host: BarText | null
  /** 상태 문구 키. */
  status: string
  /** 세부(` · ` 뒤). */
  detail: BarArg | null
  tone: BarTone
}

/** 카드 버튼 → `syncActions(roomId)`의 같은 이름 함수(§3.4). */
export type CardButton =
  'resync' | 'openRoomEpisode' | 'reconnect' | 'nextEpisode'

export interface BarCard {
  /** 제목·본문 문구 키. 보간 값은 `values` 하나를 함께 쓴다. */
  title: string
  body: string
  values: Record<string, BarArg>
  /** ConnectionLost만 `role="alert"`(§2 「접근성」). */
  alert: boolean
  button: CardButton | null
  buttonLabel: BarText | null
}

export interface BarModel {
  /** Figma State=… 이름 그대로(§3.2·§3.3 표의 값). 접힘은 `toggle`로만. */
  state: SyncBarState
  top: BarTop
  card: BarCard | null
  /** 카드가 없으면 `null`. */
  toggle: 'open' | 'closed' | null
}

export const KEY_PREFIX = 'cowatch.sync.'

/** react-i18next `t`의 좁은 모양. */
export type Translate = (key: string, values?: Record<string, string>) => string

function isText(arg: BarArg): arg is BarText {
  return typeof arg === 'object' && 'key' in arg
}

/** 보간 값 하나를 그 언어 문자열로 푼다. */
export function resolveArg(
  arg: BarArg,
  t: Translate,
  language: Language,
): string {
  if (typeof arg === 'string') return arg
  if (isText(arg)) return resolveText(arg, t, language)
  switch (arg.fmt) {
    case 'clock':
      return clock(arg.ms)
    case 'target':
      return target(arg.ms, language)
    case 'gap':
      return gap(arg.ms, language)
  }
}

/** 문구 키와 보간 값을 그 언어 문자열로 푼다. */
export function resolveText(
  text: BarText,
  t: Translate,
  language: Language,
): string {
  const values: Record<string, string> = {}
  for (const [name, arg] of Object.entries(text.values ?? {})) {
    values[name] = resolveArg(arg, t, language)
  }
  return t(KEY_PREFIX + text.key, values)
}

/** 윗줄 오른쪽 = 상태 문구, 세부가 있으면 ` · ` + 세부(§3.5). */
export function topStatusText(
  top: BarTop,
  t: Translate,
  language: Language,
): string {
  const status = t(KEY_PREFIX + top.status)
  if (top.detail === null) return status
  return `${status} · ${resolveArg(top.detail, t, language)}`
}

/** 카드의 제목·본문·버튼 문구. */
export function cardTexts(
  card: BarCard,
  t: Translate,
  language: Language,
): { title: string; body: string; button: string | null } {
  return {
    title: resolveText({ key: card.title, values: card.values }, t, language),
    body: resolveText({ key: card.body, values: card.values }, t, language),
    button:
      card.buttonLabel === null
        ? null
        : resolveText(card.buttonLabel, t, language),
  }
}
