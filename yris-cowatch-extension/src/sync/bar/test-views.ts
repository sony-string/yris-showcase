import { i18n, type Language } from '@/lib/i18n'
import type { SyncView } from '@/sync/engine/types'
import {
  cardTexts,
  resolveText,
  topStatusText,
  type BarLocal,
  type BarModel,
  type Translate,
} from '@/sync/bar/bar-model'

/**
 * 싱크 바 시험의 가짜 `SyncView`(SPEC-FDH-233-sync-bar §4 고정값). 시험 전용 — 앱 코드는 import하지 않는다.
 *
 * 기본 v: 참가자, 연결 `ready`, 닫힘·안내 없음, 마지막 회차 안내 없음, 방장 미나, 시즌 1 5화 PLAYING,
 * `referenceMs` 724,000, 링크 ok, 내 영상 맞음, 차이 판정 없음, `now` 100,000.
 * 방장 기본: `role` host, `host.phase` reporting, `canNext` 거짓, `becameHostAtMs` null.
 */

type Room = NonNullable<SyncView['room']>
type Me = SyncView['me']
type Host = NonNullable<SyncView['host']>

export interface ViewPatch extends Partial<
  Omit<SyncView, 'room' | 'me' | 'host'>
> {
  room?: Partial<Room> | null
  me?: Partial<Me>
  host?: Partial<Host> | null
}

export const MINA = { nickname: '미나', nicknameCode: null }
export const JUNHO = { nickname: '준호', nicknameCode: null }

export const EP5 = { cowatchEpisodeId: 525, season: 1, episode: 5 }
export const EP12 = { cowatchEpisodeId: 532, season: 1, episode: 12 }

/** 내 영상 길이 24:45와 그 90%. */
export const DURATION_MS = 1_485_000
export const NEXT_AT_MS = 1_336_500

const BASE_ROOM: Room = {
  episode: EP5,
  status: 'PLAYING',
  referenceMs: 724_000,
  completed: false,
  finalEpisode: false,
  link: 'ok',
}

const BASE_ME: Me = {
  video: 'match',
  positionMs: 724_000,
  durationMs: DURATION_MS,
  diffMs: 0,
  syncNeeded: false,
  syncing: false,
  waitingNext: false,
  alignedAtMs: null,
  aheadCorrectedAtMs: null,
}

const BASE_HOST: Host = {
  phase: 'reporting',
  nextAtMs: NEXT_AT_MS,
  canNext: false,
  becameHostAtMs: null,
}

function buildHost(patch: ViewPatch['host'], base: Host | null): Host | null {
  if (patch === null) return null
  if (patch === undefined) return base
  return { ...(base ?? BASE_HOST), ...patch }
}

function build(base: SyncView, patch: ViewPatch): SyncView {
  const { room, me, host, ...rest } = patch
  return {
    ...base,
    ...rest,
    room: room === null ? null : { ...(base.room ?? BASE_ROOM), ...room },
    me: { ...base.me, ...me },
    host: buildHost(host, base.host),
  }
}

const BASE_VIEW: SyncView = {
  nowMs: 100_000,
  provider: 'NETFLIX',
  role: 'participant',
  hostDisplay: MINA,
  connection: 'ready',
  closed: null,
  notice: null,
  finalNearEnd: false,
  room: BASE_ROOM,
  me: BASE_ME,
  host: null,
}

/** 참가자 기본 v에 덮어쓴 값. */
export function makeView(patch: ViewPatch = {}): SyncView {
  return build(BASE_VIEW, patch)
}

/** 방장 기본 v(PLAYING, 보고 중)에 덮어쓴 값. 방장 화면엔 참가자 안내가 없다. */
export function makeHostView(patch: ViewPatch = {}): SyncView {
  return build({ ...BASE_VIEW, role: 'host', host: BASE_HOST }, patch)
}

export const LOCAL: BarLocal = {
  collapsed: false,
  noticeTimeMs: null,
  revokedSinceMs: null,
}

/** `useBarTranslate`처럼 모든 호출에 방 OTT 이름 `ott`를 더한다(SPEC-FDH-409-extension §3.9). */
export function translator(
  language: Language,
  provider: SyncView['provider'] = 'NETFLIX',
): Translate {
  const fixed = i18n.getFixedT(language)
  const ott = fixed(`ott.name.${provider}`)
  return (key, values) => fixed(key, { ott, ...values })
}

/** 모델을 그 언어 문자열로 펼친다(U 시험 단언용). */
export function barTexts(
  model: BarModel,
  language: Language = 'ko',
  provider: SyncView['provider'] = 'NETFLIX',
) {
  const t = translator(language, provider)
  const card = model.card === null ? null : cardTexts(model.card, t, language)
  return {
    state: model.state,
    toggle: model.toggle,
    episode:
      model.top.episode === null
        ? null
        : resolveText(model.top.episode, t, language),
    host:
      model.top.host === null ? null : resolveText(model.top.host, t, language),
    status: topStatusText(model.top, t, language),
    title: card?.title ?? null,
    body: card?.body ?? null,
    button: card?.button ?? null,
    alert: model.card?.alert ?? null,
  }
}
