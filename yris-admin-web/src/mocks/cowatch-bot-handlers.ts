import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { hasPlayableLink, isProvider } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import type {
  CowatchBotAccount,
  CowatchBotDetail,
  CowatchBotEpisode,
  CowatchBotEvent,
  CowatchBotProgress,
  CowatchBotServer,
  CowatchBotSettings,
  CowatchBotSummary,
} from '@/schemas/cowatch-bots'
import type {
  CowatchBotAccountItem,
  CowatchBotAccountList,
} from '@/schemas/cowatch-bot-accounts'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import {
  addCowatchTitleMocks,
  cowatchTitleMockResponse,
} from './cowatch-title-handlers'
import type { ExtraCowatchTitleSpec } from './cowatch-title-handlers'
import { currentMockAccountId } from './session-state'

/**
 * 같이보기 시계 봇 관리 목 — ARCH-FDH-307 §5 ① 어드민 API 8개와 봇 시스템 계정 API 3개(ARCH-FDH-336 §5 ①)를
 * 한 메모리 상태로 흉내 낸다(SPEC-FDH-307-admin-fe §3.8 · SPEC-FDH-336-admin-fe §3.8).
 *
 * - 계정 목은 봇 목과 같은 파일·같은 메모리에 둔다 — 계정의 `bot` 칸·지우기 409·봇 추가 409·422가 봇 상태를
 *   봐야 맞기 때문이다. `handlers.ts`는 그대로 쓴다.
 * - 처음 계정 여섯(만든 시각 최신순): 하이큐봇 · 귀멸봇 · 주술봇 · 체인소봇 · 프리렌봇 · 진격봇. 뒤의 넷은
 *   처음 봇 넷의 계정이고, 앞의 둘은 쓰는 봇이 없다.
 *
 * - 처음 봇 넷(추가한 순서): 진격봇(운영 중) · 프리렌봇(새 방 여는 중) · 체인소봇(꺼짐 · 어드민 중지) ·
 *   주술봇(꺼짐 · 로그인 거절).
 * - 작품은 같이보기 작품 목(`cowatch-title-handlers.ts`)에서 읽는다 — 설정 화면이 작품 조회를 하기
 *   때문이다. 프리렌은 기본 픽스처, 진격의 거인·체인소 맨·주술회전은 이 목이 초기화 때 작품 목에 더한다
 *   (`addCowatchTitleMocks`, 작품 화면의 기본 6작품은 그대로).
 * - 응답에 로그인 값 칸이 없다. 시각은 UTC ISO.
 * - 운영 중·여는 중 봇의 `lastReportAt`은 응답 시각이다(보고가 늘 막 들어온 상태). 기록 시각은 초기화 뒤
 *   첫 요청 시각에서 거꾸로 센다 — 「오늘 끊김」이 어느 날 돌려도 1번이게.
 *
 * 봇 추가는 `accountUid`로 계정을 찾는다 — 없으면 404, 지운 계정이면 422, 같은 계정 봇이 있으면 409. 실행은
 * 그 봇의 계정을 다시 읽는다. `upstream-unavailable`을 내는 스위치는 없다 — 테스트마다 `server.use`로 준다.
 *
 * `settings.provider`(SPEC-FDH-409-admin §3.6): `NETFLIX`·`TVING`·`COUPANG_PLAY`만 받고 다른 값은 400 `invalid-request`
 * (`field` `settings.provider`). 봇 추가에서 없거나 null이면 `NETFLIX`, 설정 바꾸기에서 없거나 null이면 그
 * 봇의 지금 값(감독 조회 — 봇 서버 연결 실패면 503). 시작 회차 링크·`playableCount`는 그 OTT로 본다. 처음
 * 봇 넷은 모두 넷플릭스다.
 */

/* ─────────────── 고정 값 ─────────────── */

export const MOCK_BOT_IDS = {
  attack: '5f0c9a12-6b3e-4d7a-8c21-0e4f7b9d3a15',
  frieren: '7b2e4c90-1d5f-4a63-9e08-3c6a1f2b8d44',
  chainsaw: '9c4a7e31-2f8b-4c10-b5d6-7e1a0c3f9b62',
  jujutsu: 'a1d3f5b7-4c2e-4f81-9a6d-5b0e8c2f7d39',
} as const

/** 봇 서버 — `instanceId` 고정, 2026-10-19 10:05(KST) 시작. */
export const MOCK_BOT_SERVER = {
  instanceId: 'd4e5f6a7-1b2c-4d3e-8f90-a1b2c3d4e5f6',
  startedAt: '2026-10-19T01:05:00.000Z',
} as const

/** 시스템 계정 uid — 앞부분은 같고 끝 네 자리만 다르다(SPEC-FDH-336-admin-fe §3.8). */
export const MOCK_BOT_ACCOUNT_UIDS = {
  haikyu: '0199a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a26',
  demonSlayer: '0199a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a25',
  jujutsu: '0199a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a24',
  chainsaw: '0199a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a23',
  frieren: '0199a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a22',
  attack: '0199a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a21',
} as const

/** 작품 번호 — 프리렌(12)은 작품 목 기본 픽스처. */
export const MOCK_BOT_TITLES = {
  attack: 51,
  chainsaw: 52,
  jujutsu: 53,
  frieren: 12,
} as const

/** 진격의 거인 회차 번호: 시즌 25·12·22·35화, 첫 회차 5001. */
export const ATTACK_EPISODE = {
  first: 5001,
  s1e7: 5007,
  s1e8: 5008,
  s2e12: 5037,
  s4e35: 5094,
} as const

const EXTRA_TITLES: ExtraCowatchTitleSpec[] = [
  {
    cowatchTitleId: MOCK_BOT_TITLES.attack,
    tmdbId: 1429,
    titleKo: '진격의 거인',
    titleEn: 'Attack on Titan',
    firstAirDate: '2013-04-07',
    seasons: [25, 12, 22, 35],
    runtimeMin: 24,
    firstEpisodeId: ATTACK_EPISODE.first,
    netflixTitleId: 91000000,
    firstVideoId: 91000001,
    createdAt: '2026-10-01T03:00:00Z',
    episodeTitles: {
      7: '작은 칼날: 트로스트 구 공방전 Pt. 3',
      8: '들리는 심장 소리: 트로스트 구 공방전 Pt. 4',
    },
  },
  {
    cowatchTitleId: MOCK_BOT_TITLES.chainsaw,
    tmdbId: 114410,
    titleKo: '체인소 맨',
    titleEn: 'Chainsaw Man',
    firstAirDate: '2022-10-12',
    seasons: [12],
    runtimeMin: 24,
    firstEpisodeId: 5201,
    netflixTitleId: 91100000,
    firstVideoId: 91100001,
    createdAt: '2026-10-02T03:00:00Z',
  },
  {
    cowatchTitleId: MOCK_BOT_TITLES.jujutsu,
    tmdbId: 95479,
    titleKo: '주술회전',
    titleEn: 'Jujutsu Kaisen',
    firstAirDate: '2020-10-03',
    seasons: [24],
    runtimeMin: 24,
    firstEpisodeId: 5301,
    netflixTitleId: 91200000,
    firstVideoId: 91200001,
    createdAt: '2026-10-03T03:00:00Z',
  },
]

/** 서버 기본값과 같은 문구(admin-be §3.3). 끔 문구는 화면 전용(SD-18). */
const NEXT_NOTICE = '곧 다음 화가 시작돼요. 잠시만 기다려 주세요!'
const FINAL_NOTICE_REOPEN =
  '마지막 화예요. 곧 방이 닫히고 로비에 처음부터 새 방이 열려요.'
const FINAL_NOTICE_CLOSE =
  '마지막 화예요. 곧 방이 닫혀요. 함께 봐 주셔서 고마워요!'

/* ─────────────── 상태 ─────────────── */

/** 기록 시각 — 고정 시각이거나, 초기화 뒤 첫 요청 시각에서 `ago`밀리초 전. */
type When = { at: string } | { ago: number }

interface MockEvent {
  seq: number
  type: string
  when: When
  detail: Record<string, unknown>
}

export interface MockBotRun {
  status: string
  endReason: string | null
  startedAt: string | null
  endedAt: string | null
  /** `null`이면 보고 없음, `'live'`면 응답 시각. */
  lastReportAt: string | null | 'live'
  configVersion: number | null
  pendingConfigVersion: number | null
  progress: CowatchBotProgress | null
}

export interface MockBot {
  botId: string
  account: CowatchBotAccount
  settings: CowatchBotSettings
  configVersion: number
  playableCount: number | null
  /** 운영팀이 작품을 지운 것처럼 — 작품 이름·회차 번호가 null, `playableCount` 0. */
  titleDeleted: boolean
  run: MockBotRun
  createdAt: string
  createdBy: string
  updatedAt: string
  updatedBy: string
  events: MockEvent[]
  nextSeq: number
}

/** 시스템 계정 — 지우면 줄을 빼지 않고 `deleted` 표시만 한다(조건부 UPDATE와 같게). */
interface MockBotAccount {
  uid: string
  nickname: string
  nicknameCode: string
  createdAt: string
  deleted: boolean
  /** 같은 시각이면 나중에 만든 것이 먼저다(`users.id` 내림차순). */
  seq: number
}

let bots: MockBot[] = []
let accounts: MockBotAccount[] = []
let nextAccountNumber = 1
let reachable = true
let clockBase: number | null = null
let nextBotNumber = 1

function clock(): number {
  clockBase ??= Date.now()
  return clockBase
}

function nowIso(): string {
  return new Date().toISOString()
}

function whenIso(when: When): string {
  return 'at' in when ? when.at : new Date(clock() - when.ago).toISOString()
}

/* ─────────────── 작품 조회 ─────────────── */

function titleOf(cowatchTitleId: number): CowatchTitle | null {
  try {
    return cowatchTitleMockResponse(cowatchTitleId)
  } catch {
    return null
  }
}

function fragment(
  title: CowatchTitle | null,
  cowatchEpisodeId: number,
): CowatchBotEpisode {
  const episode = title?.episodes.find(
    (candidate) => candidate.cowatchEpisodeId === cowatchEpisodeId,
  )
  return {
    cowatchEpisodeId,
    seasonNumber: episode?.seasonNumber ?? null,
    episodeNumber: episode?.episodeNumber ?? null,
    titleKo: episode?.titleKo ?? null,
  }
}

/** (시즌, 화) 순서 키. */
function orderOf(title: CowatchTitle, cowatchEpisodeId: number) {
  const episode = title.episodes.find(
    (candidate) => candidate.cowatchEpisodeId === cowatchEpisodeId,
  )
  return episode === undefined
    ? null
    : episode.seasonNumber * 100_000 + episode.episodeNumber
}

/** 설정의 OTT — 목 상태에는 검사를 통과한 값만 들어가지만 모르는 값이면 넷플릭스로 본다. */
function providerOf(settings: CowatchBotSettings): Provider {
  return isProvider(settings.provider) ? settings.provider : 'NETFLIX'
}

function rangePlayable(title: CowatchTitle, settings: CowatchBotSettings) {
  const from = orderOf(title, settings.startCowatchEpisodeId)
  const to = orderOf(title, settings.endCowatchEpisodeId)
  if (from === null || to === null) return 0
  const provider = providerOf(settings)
  return title.episodes.filter((episode) => {
    const key = episode.seasonNumber * 100_000 + episode.episodeNumber
    return key >= from && key <= to && hasPlayableLink(episode, provider)
  }).length
}

function episodeAt(
  cowatchTitleId: number,
  cowatchEpisodeId: number,
): CowatchBotEpisode {
  return fragment(titleOf(cowatchTitleId), cowatchEpisodeId)
}

/* ─────────────── 처음 상태 ─────────────── */

function waitNotice(
  overrides: Partial<CowatchBotSettings['waitNotice']> = {},
): CowatchBotSettings['waitNotice'] {
  return {
    leadSec: 120,
    nextEpisodeText: NEXT_NOTICE,
    finalEpisodeText: FINAL_NOTICE_REOPEN,
    ...overrides,
  }
}

const MINUTE = 60_000
const DAY = 24 * 60 * MINUTE

function ep(titleId: number, episodeId: number) {
  const episode = episodeAt(titleId, episodeId)
  return {
    cowatchEpisodeId: episode.cowatchEpisodeId,
    seasonNumber: episode.seasonNumber,
    episodeNumber: episode.episodeNumber,
  }
}

/** 진격봇 기록 25건(오래된 것 먼저) — 9종을 섞고, 오늘 `DISCONNECTED`는 마지막 한 건뿐이다. */
function attackEvents(): MockEvent[] {
  const t = MOCK_BOT_TITLES.attack
  const old = (n: number): When => ({ ago: 3 * DAY + (30 - n) * 10 * MINUTE })
  const recent = (minutes: number): When => ({ ago: minutes * MINUTE })
  const rows: Array<Omit<MockEvent, 'seq'>> = [
    {
      type: 'ROOM_OPENED',
      when: old(1),
      detail: {
        roomId: 'r_01a0aaaa0000000000000001',
        roomTitle: '진격의 거인 정주행',
        episode: ep(t, 5001),
      },
    },
    {
      type: 'WAIT_NOTICE_SENT',
      when: old(2),
      detail: { final: false, episode: ep(t, 5001) },
    },
    {
      type: 'NEXT_EPISODE',
      when: old(3),
      detail: { from: ep(t, 5001), to: ep(t, 5002) },
    },
    {
      type: 'DISCONNECTED',
      when: old(4),
      detail: { code: 1006, reason: null, cause: 'NETWORK' },
    },
    { type: 'RECONNECTED', when: old(5), detail: { afterMs: 3200 } },
    {
      type: 'LOGIN_REJECTED',
      when: old(6),
      detail: { loginState: 'REJECTED' },
    },
    {
      type: 'BOT_ENDED',
      when: old(7),
      detail: {
        reason: 'LOGIN_REJECTED',
        cause: null,
        exitCode: 0,
        signal: null,
      },
    },
    {
      type: 'ROOM_OPENED',
      when: old(8),
      detail: {
        roomId: 'r_01a0bbbb0000000000000002',
        roomTitle: '진격의 거인 정주행',
        episode: ep(t, 5001),
      },
    },
    {
      type: 'NEXT_EPISODE',
      when: old(9),
      detail: { from: ep(t, 5001), to: ep(t, 5002) },
    },
    {
      type: 'DISCONNECTED',
      when: old(10),
      detail: { code: 1012, reason: null, cause: 'SERVER_CLOSED' },
    },
    { type: 'RECONNECTED', when: old(11), detail: { afterMs: 1800 } },
    {
      type: 'FINAL_EPISODE_ENDED',
      when: old(12),
      detail: { reopen: true },
    },
    {
      type: 'ROOM_OPENED',
      when: recent(130),
      detail: {
        roomId: 'r_01a1b2c3d4e5f6a7b8c94d7e',
        roomTitle: '진격의 거인 정주행',
        episode: ep(t, 5001),
      },
    },
    { type: 'LOGIN_REFRESHED', when: recent(125), detail: {} },
    {
      type: 'WAIT_NOTICE_SENT',
      when: recent(110),
      detail: { final: false, episode: ep(t, 5001) },
    },
    {
      type: 'NEXT_EPISODE',
      when: recent(108),
      detail: { from: ep(t, 5001), to: ep(t, 5002) },
    },
    {
      type: 'WAIT_NOTICE_SENT',
      when: recent(84),
      detail: { final: false, episode: ep(t, 5002) },
    },
    {
      type: 'NEXT_EPISODE',
      when: recent(82),
      detail: { from: ep(t, 5002), to: ep(t, 5003) },
    },
    {
      type: 'NEXT_EPISODE',
      when: recent(56),
      detail: { from: ep(t, 5003), to: ep(t, 5004) },
    },
    {
      type: 'NEXT_EPISODE',
      when: recent(30),
      detail: { from: ep(t, 5004), to: ep(t, 5005) },
    },
    {
      type: 'NEXT_EPISODE',
      when: recent(26),
      detail: { from: ep(t, 5005), to: ep(t, 5006) },
    },
    {
      type: 'DISCONNECTED',
      when: recent(20),
      detail: { code: 1006, reason: null, cause: 'NETWORK' },
    },
    { type: 'RECONNECTED', when: recent(19), detail: { afterMs: 2400 } },
    {
      type: 'WAIT_NOTICE_SENT',
      when: recent(15),
      detail: { final: false, episode: ep(t, 5006) },
    },
    {
      type: 'NEXT_EPISODE',
      when: recent(13),
      detail: { from: ep(t, 5006), to: ep(t, 5007) },
    },
  ]
  return rows.map((row, index) => ({ ...row, seq: index + 1 }))
}

/** 주술봇 기록 7건 — 로그인 거절로 끝났다. */
function jujutsuEvents(): MockEvent[] {
  const t = MOCK_BOT_TITLES.jujutsu
  const rows: Array<Omit<MockEvent, 'seq'>> = [
    {
      type: 'ROOM_OPENED',
      when: { at: '2026-10-20T09:00:00.000Z' },
      detail: {
        roomId: 'r_02b7c8d9e0f1a2b3c4d5e6f7',
        roomTitle: '주술회전 1기 몰아보기',
        episode: ep(t, 5301),
      },
    },
    {
      type: 'WAIT_NOTICE_SENT',
      when: { at: '2026-10-20T09:24:00.000Z' },
      detail: { final: false, episode: ep(t, 5301) },
    },
    {
      type: 'NEXT_EPISODE',
      when: { at: '2026-10-20T09:26:00.000Z' },
      detail: { from: ep(t, 5301), to: ep(t, 5302) },
    },
    {
      type: 'DISCONNECTED',
      when: { at: '2026-10-20T09:40:00.000Z' },
      detail: { code: 1006, reason: null, cause: 'NETWORK' },
    },
    {
      type: 'RECONNECTED',
      when: { at: '2026-10-20T09:40:05.000Z' },
      detail: { afterMs: 4100 },
    },
    {
      type: 'LOGIN_REJECTED',
      when: { at: '2026-10-20T15:26:00.000Z' },
      detail: { loginState: 'REJECTED' },
    },
    {
      type: 'BOT_ENDED',
      when: { at: '2026-10-20T15:26:01.000Z' },
      detail: {
        reason: 'LOGIN_REJECTED',
        cause: null,
        exitCode: 0,
        signal: null,
      },
    },
  ]
  return rows.map((row, index) => ({ ...row, seq: index + 1 }))
}

function chainsawEvents(): MockEvent[] {
  const t = MOCK_BOT_TITLES.chainsaw
  const rows: Array<Omit<MockEvent, 'seq'>> = [
    {
      type: 'ROOM_OPENED',
      when: { at: '2026-10-21T04:00:00.000Z' },
      detail: {
        roomId: 'r_03c4d5e6f7a8b9c0d1e2f3a4',
        roomTitle: '체인소 맨 정주행',
        episode: ep(t, 5201),
      },
    },
    {
      type: 'NEXT_EPISODE',
      when: { at: '2026-10-21T04:26:00.000Z' },
      detail: { from: ep(t, 5201), to: ep(t, 5202) },
    },
    {
      type: 'BOT_ENDED',
      when: { at: '2026-10-21T09:00:00.000Z' },
      detail: { reason: 'ADMIN', cause: null, exitCode: 0, signal: null },
    },
  ]
  return rows.map((row, index) => ({ ...row, seq: index + 1 }))
}

function attackProgress(): CowatchBotProgress {
  const t = MOCK_BOT_TITLES.attack
  return {
    roomId: 'r_01a1b2c3d4e5f6a7b8c94d7e',
    roomTitle: '진격의 거인 정주행',
    // 10-20 08:40(KST)
    roomOpenedAt: '2026-10-19T23:40:00.000Z',
    episode: episodeAt(t, ATTACK_EPISODE.s1e7),
    nextEpisode: episodeAt(t, ATTACK_EPISODE.s1e8),
    positionMs: 750_000,
    episodeLengthMs: 1_560_000,
    viewerCount: 3,
    roundIndex: 7,
    roundTotal: 94,
    connection: 'CONNECTED',
  }
}

function createBots(): MockBot[] {
  const base = {
    titleDeleted: false,
    createdBy: 'admin-example',
    updatedBy: 'admin-example',
  }
  return [
    {
      ...base,
      botId: MOCK_BOT_IDS.attack,
      account: {
        uid: MOCK_BOT_ACCOUNT_UIDS.attack,
        nickname: '진격봇',
        nicknameCode: '004213',
      },
      settings: {
        cowatchTitleId: MOCK_BOT_TITLES.attack,
        startCowatchEpisodeId: ATTACK_EPISODE.first,
        endCowatchEpisodeId: ATTACK_EPISODE.s4e35,
        roomTitle: '진격의 거인 정주행',
        reopenAfterFinal: true,
        endTrimSec: 0,
        waitNotice: waitNotice(),
        provider: 'NETFLIX',
      },
      configVersion: 3,
      playableCount: 94,
      run: {
        status: 'RUNNING',
        endReason: null,
        // 10-20 08:38(KST)
        startedAt: '2026-10-19T23:38:00.000Z',
        endedAt: null,
        lastReportAt: 'live',
        configVersion: 3,
        pendingConfigVersion: null,
        progress: attackProgress(),
      },
      createdAt: '2026-10-19T02:10:00.000Z',
      updatedAt: '2026-10-19T23:30:00.000Z',
      events: attackEvents(),
      nextSeq: 26,
    },
    {
      ...base,
      botId: MOCK_BOT_IDS.frieren,
      account: {
        uid: MOCK_BOT_ACCOUNT_UIDS.frieren,
        nickname: '프리렌봇',
        nicknameCode: '118207',
      },
      settings: {
        cowatchTitleId: MOCK_BOT_TITLES.frieren,
        startCowatchEpisodeId: 501,
        endCowatchEpisodeId: 538,
        roomTitle: '프리렌 처음부터 끝까지',
        reopenAfterFinal: true,
        endTrimSec: 0,
        waitNotice: waitNotice({ leadSec: 90 }),
        provider: 'NETFLIX',
      },
      configVersion: 1,
      playableCount: 38,
      run: {
        status: 'OPENING',
        endReason: null,
        startedAt: '2026-10-20T00:15:00.000Z',
        endedAt: null,
        lastReportAt: 'live',
        configVersion: 1,
        pendingConfigVersion: null,
        progress: null,
      },
      createdAt: '2026-10-19T02:20:00.000Z',
      updatedAt: '2026-10-19T02:20:00.000Z',
      events: [],
      nextSeq: 1,
    },
    {
      ...base,
      botId: MOCK_BOT_IDS.chainsaw,
      account: {
        uid: MOCK_BOT_ACCOUNT_UIDS.chainsaw,
        nickname: '체인소봇',
        nicknameCode: '330915',
      },
      settings: {
        cowatchTitleId: MOCK_BOT_TITLES.chainsaw,
        startCowatchEpisodeId: 5201,
        endCowatchEpisodeId: 5212,
        roomTitle: '체인소 맨 정주행',
        reopenAfterFinal: true,
        endTrimSec: 0,
        waitNotice: waitNotice({ nextEpisodeText: '' }),
        provider: 'NETFLIX',
      },
      configVersion: 2,
      playableCount: 12,
      run: {
        status: 'OFF',
        endReason: 'ADMIN',
        startedAt: '2026-10-21T03:58:00.000Z',
        endedAt: '2026-10-21T09:00:00.000Z',
        lastReportAt: '2026-10-21T08:59:50.000Z',
        configVersion: 2,
        pendingConfigVersion: null,
        progress: null,
      },
      createdAt: '2026-10-19T02:30:00.000Z',
      updatedAt: '2026-10-20T05:00:00.000Z',
      events: chainsawEvents(),
      nextSeq: 4,
    },
    {
      ...base,
      botId: MOCK_BOT_IDS.jujutsu,
      account: {
        uid: MOCK_BOT_ACCOUNT_UIDS.jujutsu,
        nickname: '주술봇',
        nicknameCode: '072254',
      },
      settings: {
        cowatchTitleId: MOCK_BOT_TITLES.jujutsu,
        startCowatchEpisodeId: 5301,
        endCowatchEpisodeId: 5324,
        roomTitle: '주술회전 1기 몰아보기',
        reopenAfterFinal: false,
        endTrimSec: 0,
        waitNotice: waitNotice({
          leadSec: 60,
          finalEpisodeText: FINAL_NOTICE_CLOSE,
        }),
        provider: 'NETFLIX',
      },
      configVersion: 1,
      playableCount: 24,
      run: {
        status: 'OFF',
        endReason: 'LOGIN_REJECTED',
        startedAt: '2026-10-20T08:58:00.000Z',
        endedAt: '2026-10-20T15:26:01.000Z',
        lastReportAt: '2026-10-20T15:25:50.000Z',
        configVersion: 1,
        pendingConfigVersion: null,
        progress: null,
      },
      createdAt: '2026-10-19T02:40:00.000Z',
      updatedAt: '2026-10-19T02:40:00.000Z',
      events: jujutsuEvents(),
      nextSeq: 8,
    },
  ]
}

/** 처음 계정 여섯 — 만든 시각은 KST(SPEC-FDH-336-admin-fe §3.8 표). */
function createAccounts(): MockBotAccount[] {
  const rows: Array<Omit<MockBotAccount, 'deleted' | 'seq'>> = [
    {
      uid: MOCK_BOT_ACCOUNT_UIDS.attack,
      nickname: '진격봇',
      nicknameCode: '004213',
      // 10-15 10:00(KST)
      createdAt: '2026-10-15T01:00:00.000Z',
    },
    {
      uid: MOCK_BOT_ACCOUNT_UIDS.frieren,
      nickname: '프리렌봇',
      nicknameCode: '118207',
      // 10-15 18:40(KST)
      createdAt: '2026-10-15T09:40:00.000Z',
    },
    {
      uid: MOCK_BOT_ACCOUNT_UIDS.chainsaw,
      nickname: '체인소봇',
      nicknameCode: '330915',
      // 10-16 11:05(KST)
      createdAt: '2026-10-16T02:05:00.000Z',
    },
    {
      uid: MOCK_BOT_ACCOUNT_UIDS.jujutsu,
      nickname: '주술봇',
      nicknameCode: '072254',
      // 10-17 02:50(KST)
      createdAt: '2026-10-16T17:50:00.000Z',
    },
    {
      uid: MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
      nickname: '귀멸봇',
      nicknameCode: '221007',
      // 10-18 09:12(KST)
      createdAt: '2026-10-18T00:12:00.000Z',
    },
    {
      uid: MOCK_BOT_ACCOUNT_UIDS.haikyu,
      nickname: '하이큐봇',
      nicknameCode: '640118',
      // 10-18 16:20(KST)
      createdAt: '2026-10-18T07:20:00.000Z',
    },
  ]
  return rows.map((row, index) => ({ ...row, deleted: false, seq: index + 1 }))
}

/* ─────────────── 응답 만들기 ─────────────── */

function serverOf(forCommand: boolean): CowatchBotServer {
  if (!reachable) return { reachable: false, instanceId: null, startedAt: null }
  return {
    reachable: true,
    instanceId: MOCK_BOT_SERVER.instanceId,
    // 명령 응답에는 감독 202 응답에 시작 시각이 없다(ARCH §5 ① botServer 주석).
    startedAt: forCommand ? null : MOCK_BOT_SERVER.startedAt,
  }
}

function summaryOf(bot: MockBot): CowatchBotSummary {
  const title = bot.titleDeleted ? null : titleOf(bot.settings.cowatchTitleId)
  const lastReportAt =
    bot.run.lastReportAt === 'live' ? nowIso() : bot.run.lastReportAt
  return {
    botId: bot.botId,
    account: { ...bot.account },
    title: {
      cowatchTitleId: bot.settings.cowatchTitleId,
      titleKo: title?.titleKo ?? null,
    },
    range: {
      start: fragment(title, bot.settings.startCowatchEpisodeId),
      end: fragment(title, bot.settings.endCowatchEpisodeId),
    },
    playableCount:
      title === null
        ? 0
        : (bot.playableCount ?? rangePlayable(title, bot.settings)),
    roomTitle: bot.settings.roomTitle,
    run: {
      status: bot.run.status,
      endReason: bot.run.endReason,
      startedAt: bot.run.startedAt,
      endedAt: bot.run.endedAt,
      lastReportAt,
      configVersion: bot.run.configVersion,
      pendingConfigVersion: bot.run.pendingConfigVersion,
      progress: liveProgress(bot),
    },
  }
}

/**
 * 보고가 늘 막 들어온 봇(`lastReportAt` `'live'`)은 위치도 시계처럼 흐른다 — 초기화 뒤 첫 요청 시각부터
 * 지난 만큼 더한다(연결됐을 때만, 회차 길이에서 멈춤). 다시 받을 때 위치가 뒤로 튀지 않게 한다.
 */
function liveProgress(bot: MockBot): CowatchBotProgress | null {
  const progress = bot.run.progress
  if (progress === null) return null
  const copy = structuredClone(progress)
  if (
    bot.run.lastReportAt === 'live' &&
    bot.run.status === 'RUNNING' &&
    progress.connection === 'CONNECTED'
  ) {
    const elapsed = Math.max(0, Date.now() - clock())
    copy.positionMs = Math.min(
      progress.episodeLengthMs,
      progress.positionMs + elapsed,
    )
  }
  return copy
}

function detailOf(bot: MockBot, forCommand = false): CowatchBotDetail {
  return {
    ...summaryOf(bot),
    botServer: serverOf(forCommand),
    settings: structuredClone(bot.settings),
    configVersion: bot.configVersion,
    createdAt: bot.createdAt,
    createdBy: bot.createdBy,
    updatedAt: bot.updatedAt,
    updatedBy: bot.updatedBy,
  }
}

function eventsOf(bot: MockBot): CowatchBotEvent[] {
  return [...bot.events].reverse().map((event) => ({
    seq: event.seq,
    type: event.type,
    occurredAt: whenIso(event.when),
    detail: structuredClone(event.detail),
  }))
}

function findAccount(uid: string): MockBotAccount | undefined {
  const lower = uid.toLowerCase()
  return accounts.find((account) => account.uid === lower)
}

/** 그 계정을 쓰는 첫 봇(감독 순서) — `OFF` 봇도 붙는다. */
function botOfAccount(uid: string): MockBot | undefined {
  return bots.find((bot) => bot.account.uid === uid)
}

function accountItemOf(account: MockBotAccount): CowatchBotAccountItem {
  const bot = reachable ? botOfAccount(account.uid) : undefined
  return {
    uid: account.uid,
    nickname: account.nickname,
    nicknameCode: account.nicknameCode,
    createdAt: account.createdAt,
    bot:
      bot === undefined
        ? null
        : ({
            botId: bot.botId,
            status: bot.run.status,
            titleKo: summaryOf(bot).title.titleKo,
          } as CowatchBotAccountItem['bot']),
  }
}

/** 계정 목록 — 지우지 않은 계정을 만든 시각 최신순. 연결 실패면 `bot` 모두 null, `reachable` false. */
function accountListOf(): CowatchBotAccountList {
  const live = accounts
    .filter((account) => !account.deleted)
    .sort(
      (a, b) =>
        Date.parse(b.createdAt) - Date.parse(a.createdAt) || b.seq - a.seq,
    )
  return { botServer: serverOf(false), items: live.map(accountItemOf) }
}

function newAccountUid(n: number): string {
  return `019a0b1c-0000-7000-8000-${String(n).padStart(12, '0')}`
}

/** 6자리 식별 코드 — 지금 있는 계정 코드와 겹치지 않게 고른다. */
function newNicknameCode(n: number): string {
  let candidate = (n * 104_729 + 518_402) % 1_000_000
  const taken = new Set(accounts.map((account) => account.nicknameCode))
  while (taken.has(String(candidate).padStart(6, '0'))) {
    candidate = (candidate + 7_919) % 1_000_000
  }
  return String(candidate).padStart(6, '0')
}

/** 지우기 — 지움 표시를 하고, 그 계정을 쓰던 봇의 닉네임·코드를 null로 둔다(ARCH-FDH-307 §5 ① `account`). */
function markAccountDeleted(account: MockBotAccount): void {
  account.deleted = true
  for (const bot of bots) {
    if (bot.account.uid === account.uid) {
      bot.account = { uid: bot.account.uid, nickname: null, nicknameCode: null }
    }
  }
}

function addEvent(
  bot: MockBot,
  type: string,
  detail: Record<string, unknown>,
): void {
  bot.events.push({ seq: bot.nextSeq, type, when: { at: nowIso() }, detail })
  bot.nextSeq += 1
  if (bot.events.length > 200) bot.events.shift()
}

/* ─────────────── 오류 ─────────────── */

function problem(
  status: number,
  type: string,
  extra: Record<string, unknown> = {},
) {
  // `detail`은 진단용 영문이다 — 화면은 이것을 그리지 않는다.
  return HttpResponse.json(
    { type, title: type, status, detail: `${type} (mock)`, ...extra },
    { status },
  )
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

function findBot(botId: string): MockBot | undefined {
  const lower = botId.toLowerCase()
  return bots.find((bot) => bot.botId === lower)
}

function isRunning(bot: MockBot) {
  return bot.run.status === 'RUNNING' || bot.run.status === 'OPENING'
}

async function readJson(request: Request): Promise<unknown> {
  try {
    return await request.json()
  } catch {
    return undefined
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/* ─────────────── 설정 검사 (admin-be §3.2) ─────────────── */

const CONTROL = /[\p{Cc}\p{Zl}\p{Zp}]/u

function codePoints(text: string) {
  return [...text.trim()].length
}

function isPositiveInt(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value > 0
}

function isInt(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value)
}

/** 형식을 통과한 설정 — `provider`는 없거나 null이면 null이다(부른 쪽이 채운다). */
type ShapedSettings = Omit<CowatchBotSettings, 'provider'> & {
  provider: Provider | null
}

/** 형식(400). 통과하면 값을 돌려준다. `provider`가 `NETFLIX`·`TVING`·없음·null 밖이면 400이다. */
function settingsShape(value: unknown): ShapedSettings | null {
  if (!isRecord(value)) return null
  const provider = value.provider
  if (provider !== undefined && provider !== null && !isProvider(provider)) {
    return null
  }
  const notice = value.waitNotice
  if (
    !isPositiveInt(value.cowatchTitleId) ||
    !isPositiveInt(value.startCowatchEpisodeId) ||
    !isPositiveInt(value.endCowatchEpisodeId) ||
    typeof value.roomTitle !== 'string' ||
    typeof value.reopenAfterFinal !== 'boolean' ||
    !isInt(value.endTrimSec)
  ) {
    return null
  }
  let waitNoticeValue: CowatchBotSettings['waitNotice']
  if (notice === undefined || notice === null) {
    waitNoticeValue = waitNotice()
  } else if (
    isRecord(notice) &&
    isInt(notice.leadSec) &&
    typeof notice.nextEpisodeText === 'string' &&
    typeof notice.finalEpisodeText === 'string'
  ) {
    waitNoticeValue = {
      leadSec: notice.leadSec,
      nextEpisodeText: notice.nextEpisodeText,
      finalEpisodeText: notice.finalEpisodeText,
    }
  } else {
    return null
  }
  return {
    cowatchTitleId: value.cowatchTitleId,
    startCowatchEpisodeId: value.startCowatchEpisodeId,
    endCowatchEpisodeId: value.endCowatchEpisodeId,
    roomTitle: value.roomTitle,
    reopenAfterFinal: value.reopenAfterFinal,
    endTrimSec: value.endTrimSec,
    waitNotice: waitNoticeValue,
    provider: provider ?? null,
  }
}

/** 400 — `provider`만 어긋났으면 칸 이름을 싣는다(SPEC-FDH-409-admin §3.6). */
function invalidSettings(body: unknown) {
  const provider =
    isRecord(body) && isRecord(body.settings)
      ? body.settings.provider
      : undefined
  return provider !== undefined && provider !== null && !isProvider(provider)
    ? problem(400, 'invalid-request', { field: 'settings.provider' })
    : problem(400, 'invalid-request')
}

/** 값 규칙(422) — 표의 위에서 아래 순서로 처음 걸린 하나. */
function settingsViolation(
  settings: CowatchBotSettings,
): { field: string; reason: string } | null {
  const title = titleOf(settings.cowatchTitleId)
  if (title === null || !title.published) {
    return { field: 'cowatchTitleId', reason: 'TITLE_NOT_PUBLISHED' }
  }
  const from = orderOf(title, settings.startCowatchEpisodeId)
  if (from === null) {
    return { field: 'startCowatchEpisodeId', reason: 'EPISODE_NOT_IN_TITLE' }
  }
  const to = orderOf(title, settings.endCowatchEpisodeId)
  if (to === null) {
    return { field: 'endCowatchEpisodeId', reason: 'EPISODE_NOT_IN_TITLE' }
  }
  if (from > to) {
    return { field: 'endCowatchEpisodeId', reason: 'RANGE_REVERSED' }
  }
  const start = title.episodes.find(
    (episode) => episode.cowatchEpisodeId === settings.startCowatchEpisodeId,
  )
  if (start !== undefined && !hasPlayableLink(start, providerOf(settings))) {
    return { field: 'startCowatchEpisodeId', reason: 'START_EPISODE_UNLINKED' }
  }
  const roomLength = codePoints(settings.roomTitle)
  if (roomLength < 1 || roomLength > 50) {
    return { field: 'roomTitle', reason: 'ROOM_TITLE_LENGTH' }
  }
  if (CONTROL.test(settings.roomTitle)) {
    return { field: 'roomTitle', reason: 'ROOM_TITLE_CHARS' }
  }
  if (settings.roomTitle.includes('금칙어')) {
    return { field: 'roomTitle', reason: 'ROOM_TITLE_REJECTED' }
  }
  if (settings.endTrimSec < 0 || settings.endTrimSec > 180) {
    return { field: 'endTrimSec', reason: 'END_TRIM_RANGE' }
  }
  const notice = settings.waitNotice
  if (notice.leadSec < 10 || notice.leadSec > 600) {
    return { field: 'waitNotice.leadSec', reason: 'NOTICE_LEAD_RANGE' }
  }
  for (const key of ['nextEpisodeText', 'finalEpisodeText'] as const) {
    const text = notice[key]
    const field = `waitNotice.${key}`
    if (codePoints(text) > 200) return { field, reason: 'NOTICE_TEXT_LENGTH' }
    if (CONTROL.test(text)) return { field, reason: 'NOTICE_TEXT_CHARS' }
    if (text.trim() !== '' && text.includes('금칙어')) {
      return { field, reason: 'NOTICE_TEXT_REJECTED' }
    }
  }
  return null
}

function trimmed(settings: CowatchBotSettings): CowatchBotSettings {
  return {
    ...settings,
    roomTitle: settings.roomTitle.trim(),
    waitNotice: {
      ...settings.waitNotice,
      nextEpisodeText: settings.waitNotice.nextEpisodeText.trim(),
      finalEpisodeText: settings.waitNotice.finalEpisodeText.trim(),
    },
  }
}

function sameSettings(a: CowatchBotSettings, b: CowatchBotSettings) {
  return JSON.stringify(a) === JSON.stringify(b)
}

/* ─────────────── 명령 공통 ─────────────── */

/** 봇 추가 `accountUid`·지우기 경로 `uid` — 대소문자를 가리지 않는 UUID 정식 표기(admin-be §3.3). */
function readAccountUid(body: unknown): string | null {
  if (!isRecord(body) || typeof body.accountUid !== 'string') return null
  return UUID.test(body.accountUid) ? body.accountUid.toLowerCase() : null
}

function actor(): string {
  return currentMockAccountId() ?? 'admin-example'
}

function newBotId(): string {
  const n = nextBotNumber
  nextBotNumber += 1
  return `e7${String(n).padStart(6, '0')}-0000-4000-8000-${String(n).padStart(12, '0')}`
}

/** 새 봇 — 꺼진 상태로 만든다. 봇 추가는 곧바로 `start`한다. */
function newBot(
  account: MockBotAccount,
  settings: CowatchBotSettings,
): MockBot {
  const at = nowIso()
  return {
    botId: newBotId(),
    account: {
      uid: account.uid,
      nickname: account.nickname,
      nicknameCode: account.nicknameCode,
    },
    settings,
    configVersion: 1,
    playableCount: null,
    titleDeleted: false,
    run: {
      status: 'OFF',
      endReason: null,
      startedAt: null,
      endedAt: null,
      lastReportAt: null,
      configVersion: null,
      pendingConfigVersion: null,
      progress: null,
    },
    createdAt: at,
    createdBy: actor(),
    updatedAt: at,
    updatedBy: actor(),
    events: [],
    nextSeq: 1,
  }
}

/** 실행 — 꺼진 봇을 새 방 여는 중으로. */
function start(bot: MockBot) {
  bot.run = {
    status: 'OPENING',
    endReason: null,
    startedAt: nowIso(),
    endedAt: null,
    lastReportAt: 'live',
    configVersion: bot.configVersion,
    pendingConfigVersion: null,
    progress: null,
  }
}

function stop(bot: MockBot, reason: string) {
  if (!isRunning(bot)) return
  bot.run = {
    ...bot.run,
    status: 'OFF',
    endReason: reason,
    endedAt: nowIso(),
    lastReportAt:
      bot.run.lastReportAt === 'live' ? nowIso() : bot.run.lastReportAt,
    pendingConfigVersion: null,
    progress: null,
  }
  addEvent(bot, 'BOT_ENDED', {
    reason,
    cause: null,
    exitCode: 0,
    signal: null,
  })
}

/* ─────────────── 테스트 도구 ─────────────── */

/** 처음 상태로 — 봇 넷·계정 여섯, 봇 서버 연결됨, 봇 작품 셋을 작품 목에 더한다. */
export function resetCowatchBotMocks(): void {
  addCowatchTitleMocks(EXTRA_TITLES)
  reachable = true
  clockBase = null
  nextBotNumber = 1
  nextAccountNumber = 1
  bots = createBots()
  accounts = createAccounts()
}

/** 감독 연결 실패를 켠다 — 봇 조회 셋·계정 목록은 200 `reachable` false, 명령은 503. */
export function setMockBotServerReachable(value: boolean): void {
  reachable = value
}

/** 봇 서버가 다시 시작된 것처럼 — 봇 목록이 빈다. 계정은 DB에 있어 그대로다(SD-11). */
export function clearCowatchBotMocks(): void {
  bots = []
}

/** 목 상태 그대로의 계정 목록 응답 — 테스트가 순서를 바꾼 응답의 바탕으로 쓴다. */
export function cowatchBotAccountMockList(): CowatchBotAccountList {
  return accountListOf()
}

/** 다른 어드민이 지운 것처럼 — 지우기 성공과 같은 결과를 바로 낸다(검사 없음). */
export function deleteCowatchBotAccountMock(uid: string): void {
  const account = findAccount(uid)
  if (!account) throw new Error(`목 계정이 없다: ${uid}`)
  markAccountDeleted(account)
}

/** 그 계정을 쓰는 봇을 하나 더한다(감독 목록 끝). 기본은 꺼진 봇이다. */
export function addCowatchBotMock(
  accountUid: string,
  status: 'OFF' | 'OPENING' | 'RUNNING' = 'OFF',
): string {
  const account = findAccount(accountUid)
  if (!account) throw new Error(`목 계정이 없다: ${accountUid}`)
  const bot = newBot(account, {
    cowatchTitleId: MOCK_BOT_TITLES.attack,
    startCowatchEpisodeId: ATTACK_EPISODE.first,
    endCowatchEpisodeId: ATTACK_EPISODE.s4e35,
    roomTitle: `${account.nickname} 방`,
    reopenAfterFinal: true,
    endTrimSec: 0,
    waitNotice: waitNotice(),
    provider: 'NETFLIX',
  })
  if (status !== 'OFF') {
    start(bot)
    bot.run.status = status
  }
  bots.push(bot)
  return bot.botId
}

/** 출발 상태를 바꾼다 — 이어지는 조회·명령도 그 상태를 본다. */
export function patchCowatchBotMock(
  botId: string,
  patch: (bot: MockBot) => void,
): void {
  const bot = findBot(botId)
  if (!bot) throw new Error(`목 봇이 없다: ${botId}`)
  patch(bot)
}

/** 목 상태 그대로의 명령 응답 상세 — 테스트가 덮어쓴 응답의 바탕으로 쓴다. */
export function cowatchBotMockDetail(botId: string): CowatchBotDetail {
  const bot = findBot(botId)
  if (!bot) throw new Error(`목 봇이 없다: ${botId}`)
  return detailOf(bot, true)
}

/** 목록 순서를 바꾼다(감독이 주는 순서). 빠진 봇은 지운다. */
export function setCowatchBotOrder(botIds: readonly string[]): void {
  bots = botIds
    .map((botId) => findBot(botId))
    .filter((bot): bot is MockBot => bot !== undefined)
}

/** 기록을 더한다(최신이 끝). `ago`는 지금부터 몇 밀리초 전. */
export function pushCowatchBotEventMock(
  botId: string,
  type: string,
  detail: Record<string, unknown>,
): void {
  const bot = findBot(botId)
  if (!bot) throw new Error(`목 봇이 없다: ${botId}`)
  addEvent(bot, type, detail)
}

/** 기록을 통째로 바꾼다(오래된 것 먼저). */
export function setCowatchBotEventsMock(
  botId: string,
  events: ReadonlyArray<{ type: string; detail: Record<string, unknown> }>,
): void {
  const bot = findBot(botId)
  if (!bot) throw new Error(`목 봇이 없다: ${botId}`)
  bot.events = events.map((event, index) => ({
    seq: index + 1,
    type: event.type,
    when: { ago: (events.length - index) * MINUTE },
    detail: event.detail,
  }))
  bot.nextSeq = events.length + 1
}

resetCowatchBotMocks()

/* ─────────────── 핸들러 ─────────────── */

export const cowatchBotHandlers: RequestHandler[] = [
  http.get('*/v1/cowatch-bots', () => {
    if (!reachable) {
      return HttpResponse.json({
        botServer: serverOf(false),
        runningCount: null,
        items: [],
      })
    }
    return HttpResponse.json({
      botServer: serverOf(false),
      runningCount: bots.filter(isRunning).length,
      items: bots.map(summaryOf),
    })
  }),

  http.post('*/v1/cowatch-bots', async ({ request }) => {
    const body = await readJson(request)
    // 본문 형식은 `accountUid`를 `settings`보다 먼저 본다(admin-be §3.3).
    const accountUid = readAccountUid(body)
    const shaped = isRecord(body) ? settingsShape(body.settings) : null
    if (accountUid === null) return problem(400, 'invalid-request')
    if (shaped === null) return invalidSettings(body)
    // 봇 추가에서 칸이 없거나 null이면 넷플릭스.
    const settings: CowatchBotSettings = {
      ...shaped,
      provider: shaped.provider ?? 'NETFLIX',
    }
    const violation = settingsViolation(settings)
    if (violation)
      return problem(422, 'cowatch-bot-settings-invalid', violation)
    const account = findAccount(accountUid)
    if (!account) return problem(404, 'cowatch-bot-account-not-found')
    if (account.deleted) return problem(422, 'cowatch-bot-account-deleted')
    if (!reachable) return problem(503, 'bot-server-unavailable')
    if (botOfAccount(account.uid) !== undefined) {
      return problem(409, 'cowatch-bot-account-in-use')
    }
    const bot = newBot(account, trimmed(settings))
    start(bot)
    bots.push(bot)
    return HttpResponse.json(detailOf(bot, true))
  }),

  http.get('*/v1/cowatch-bots/:botId', ({ params }) => {
    const botId = String(params.botId)
    if (!UUID.test(botId)) return problem(400, 'invalid-request')
    if (!reachable) return HttpResponse.json({ botServer: serverOf(false) })
    const bot = findBot(botId)
    if (!bot) return problem(404, 'cowatch-bot-not-found')
    return HttpResponse.json(detailOf(bot))
  }),

  http.get('*/v1/cowatch-bots/:botId/events', ({ params }) => {
    const botId = String(params.botId)
    if (!UUID.test(botId)) return problem(400, 'invalid-request')
    if (!reachable) {
      return HttpResponse.json({ botServer: serverOf(false), items: [] })
    }
    const bot = findBot(botId)
    if (!bot) return problem(404, 'cowatch-bot-not-found')
    return HttpResponse.json({
      botServer: serverOf(false),
      items: eventsOf(bot),
    })
  }),

  // 본문은 읽지 않는다(admin-be §3.3, 중지 선례) — 옛 `refreshToken` 칸이 와도 무시한다.
  http.post('*/v1/cowatch-bots/:botId/run', ({ params }) => {
    const botId = String(params.botId)
    if (!UUID.test(botId)) return problem(400, 'invalid-request')
    if (!reachable) return problem(503, 'bot-server-unavailable')
    const bot = findBot(botId)
    if (!bot) return problem(404, 'cowatch-bot-not-found')
    if (isRunning(bot)) return problem(409, 'cowatch-bot-running')
    const account = findAccount(bot.account.uid)
    if (!account) return problem(404, 'cowatch-bot-account-not-found')
    if (account.deleted) return problem(422, 'cowatch-bot-account-deleted')
    start(bot)
    return HttpResponse.json(detailOf(bot, true))
  }),

  http.post('*/v1/cowatch-bots/:botId/stop', ({ params }) => {
    const botId = String(params.botId)
    if (!UUID.test(botId)) return problem(400, 'invalid-request')
    if (!reachable) return problem(503, 'bot-server-unavailable')
    const bot = findBot(botId)
    if (!bot) return problem(404, 'cowatch-bot-not-found')
    stop(bot, 'ADMIN')
    return HttpResponse.json(detailOf(bot, true))
  }),

  http.put('*/v1/cowatch-bots/:botId/settings', async ({ params, request }) => {
    const botId = String(params.botId)
    if (!UUID.test(botId)) return problem(400, 'invalid-request')
    const body = await readJson(request)
    const shaped = isRecord(body) ? settingsShape(body.settings) : null
    const applyMode = isRecord(body) ? body.applyMode : undefined
    if (shaped === null) return invalidSettings(body)
    if (!(
      applyMode === undefined ||
      applyMode === null ||
      applyMode === 'NEXT_ROUND' ||
      applyMode === 'RESTART_NOW'
    )) {
      return problem(400, 'invalid-request')
    }
    // 칸이 없거나 null이면 감독에서 그 봇의 지금 값을 읽는다 — 조회 실패는 실행과 같은 오류다.
    let provider: Provider
    if (shaped.provider !== null) {
      provider = shaped.provider
    } else {
      if (!reachable) return problem(503, 'bot-server-unavailable')
      const current = findBot(botId)
      if (!current) return problem(404, 'cowatch-bot-not-found')
      provider = providerOf(current.settings)
    }
    const settings: CowatchBotSettings = { ...shaped, provider }
    const violation = settingsViolation(settings)
    if (violation)
      return problem(422, 'cowatch-bot-settings-invalid', violation)
    if (!reachable) return problem(503, 'bot-server-unavailable')
    const bot = findBot(botId)
    if (!bot) return problem(404, 'cowatch-bot-not-found')
    const next = trimmed(settings)
    if (!sameSettings(bot.settings, next)) {
      // OTT가 바뀌면 고정 `playableCount`를 버리고 새 OTT로 다시 센다.
      if (bot.settings.provider !== next.provider) bot.playableCount = null
      bot.settings = next
      bot.configVersion += 1
      bot.updatedAt = nowIso()
      bot.updatedBy = actor()
      if (isRunning(bot)) {
        if (applyMode === 'RESTART_NOW') {
          // 프로세스는 그대로 두고 방만 새로 연다 — 실행 시각은 바뀌지 않는다.
          bot.run = {
            ...bot.run,
            status: 'OPENING',
            configVersion: bot.configVersion,
            pendingConfigVersion: null,
            progress: null,
          }
        } else {
          bot.run.pendingConfigVersion = bot.configVersion
        }
      }
    }
    return HttpResponse.json(detailOf(bot, true))
  }),

  http.delete('*/v1/cowatch-bots/:botId', ({ params }) => {
    const botId = String(params.botId)
    if (!UUID.test(botId)) return problem(400, 'invalid-request')
    if (!reachable) return problem(503, 'bot-server-unavailable')
    const bot = findBot(botId)
    if (!bot) return problem(404, 'cowatch-bot-not-found')
    if (isRunning(bot)) return problem(409, 'cowatch-bot-running')
    bots = bots.filter((candidate) => candidate !== bot)
    return HttpResponse.json({})
  }),

  /* ─── 봇 시스템 계정(ARCH-FDH-336 §5 ①) ─── */

  http.get('*/v1/cowatch-bot-accounts', () =>
    HttpResponse.json(accountListOf()),
  ),

  http.post('*/v1/cowatch-bot-accounts', async ({ request }) => {
    const body = await readJson(request)
    if (!isRecord(body) || typeof body.nickname !== 'string') {
      return problem(400, 'invalid-request')
    }
    // 코드 포인트로 센다 — 다듬지 않는다(admin-be §3.2, SD-2).
    const length = [...body.nickname].length
    if (length === 0 || length > 50) return problem(400, 'invalid-request')
    const n = nextAccountNumber
    nextAccountNumber += 1
    const account: MockBotAccount = {
      uid: newAccountUid(n),
      nickname: body.nickname,
      nicknameCode: newNicknameCode(n),
      createdAt: nowIso(),
      deleted: false,
      seq: accounts.length + 1,
    }
    accounts.push(account)
    return HttpResponse.json({ ...accountItemOf(account), bot: null })
  }),

  http.delete('*/v1/cowatch-bot-accounts/:uid', ({ params }) => {
    const uid = String(params.uid)
    if (!UUID.test(uid)) return problem(400, 'invalid-request')
    if (!reachable) return problem(503, 'bot-server-unavailable')
    const running = bots.some(
      (bot) => bot.account.uid === uid.toLowerCase() && isRunning(bot),
    )
    if (running) return problem(409, 'cowatch-bot-account-running')
    const account = findAccount(uid)
    if (!account || account.deleted) {
      return problem(404, 'cowatch-bot-account-not-found')
    }
    markAccountDeleted(account)
    return HttpResponse.json({})
  }),
]
