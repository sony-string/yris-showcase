import { beforeEach, describe, expect, it } from 'vitest'
import {
  cowatchBotAccountListSchema,
  cowatchBotAccountSchema,
} from '@/schemas/cowatch-bot-accounts'
import {
  cowatchBotDetailResultSchema,
  cowatchBotDetailSchema,
  cowatchBotEventListSchema,
  cowatchBotListSchema,
} from '@/schemas/cowatch-bots'
import type { CowatchBotSettings } from '@/schemas/cowatch-bots'
import {
  ATTACK_EPISODE,
  MOCK_BOT_ACCOUNT_UIDS,
  MOCK_BOT_IDS,
  MOCK_BOT_SERVER,
  MOCK_BOT_TITLES,
  clearCowatchBotMocks,
  resetCowatchBotMocks,
  setMockBotServerReachable,
} from './cowatch-bot-handlers'
import {
  addTvingSceneMock,
  attachTvingSceneMock,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from './cowatch-title-handlers'

/**
 * 봇 방·봇 계정 목 계약 (SPEC-FDH-307-admin-fe §4 케이스 129·§3.8, SPEC-FDH-336-admin-fe §4 케이스 53·54·§3.8).
 *
 * 봇 8경로·계정 3경로 응답이 스키마를 통과하고, 처음 상태와 판정 순서가 §3.8 표와 같은지 본다.
 */

const ORIGIN = 'http://localhost:3000'
const BASE = `${ORIGIN}/v1/cowatch-bots`
const ACCOUNTS = `${ORIGIN}/v1/cowatch-bot-accounts`

beforeEach(() => {
  resetCowatchTitleMocks()
  resetCowatchBotMocks()
})

async function call(path: string, method = 'GET', body?: unknown) {
  return send(`${BASE}${path}`, method, body)
}

async function accountsCall(path: string, method = 'GET', body?: unknown) {
  return send(`${ACCOUNTS}${path}`, method, body)
}

async function send(url: string, method: string, body?: unknown) {
  const response = await fetch(url, {
    method,
    headers:
      body === undefined ? undefined : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return { status: response.status, json: (await response.json()) as unknown }
}

function settings(
  overrides: Partial<CowatchBotSettings> = {},
): CowatchBotSettings {
  return {
    cowatchTitleId: MOCK_BOT_TITLES.attack,
    startCowatchEpisodeId: ATTACK_EPISODE.first,
    endCowatchEpisodeId: ATTACK_EPISODE.s4e35,
    roomTitle: '새 방',
    reopenAfterFinal: true,
    endTrimSec: 0,
    waitNotice: {
      leadSec: 120,
      nextEpisodeText: '곧!',
      finalEpisodeText: '끝!',
    },
    provider: 'NETFLIX',
    ...overrides,
  }
}

describe('케이스 129 — 목 계약: 봇 8경로가 스키마를 통과한다', () => {
  it('목록 — 봇 넷이 추가한 순서, 운영 중 2, 봇 서버 시작 시각', async () => {
    const { status, json } = await call('')
    expect(status).toBe(200)
    const list = cowatchBotListSchema.parse(json)
    expect(list.items.map((bot) => bot.botId)).toEqual([
      MOCK_BOT_IDS.attack,
      MOCK_BOT_IDS.frieren,
      MOCK_BOT_IDS.chainsaw,
      MOCK_BOT_IDS.jujutsu,
    ])
    expect(list.items.map((bot) => bot.run.status)).toEqual([
      'RUNNING',
      'OPENING',
      'OFF',
      'OFF',
    ])
    expect(list.items.map((bot) => bot.run.endReason)).toEqual([
      null,
      null,
      'ADMIN',
      'LOGIN_REJECTED',
    ])
    expect(list.runningCount).toBe(2)
    expect(list.botServer).toEqual({
      reachable: true,
      instanceId: MOCK_BOT_SERVER.instanceId,
      startedAt: MOCK_BOT_SERVER.startedAt,
    })
    const attack = list.items[0]
    expect(attack.account.nickname).toBe('진격봇')
    expect(attack.title.titleKo).toBe('진격의 거인')
    expect(attack.playableCount).toBe(94)
    expect(attack.run.progress).toMatchObject({
      positionMs: 750_000,
      episodeLengthMs: 1_560_000,
      viewerCount: 3,
      roundIndex: 7,
      roundTotal: 94,
      connection: 'CONNECTED',
    })
    expect(list.items[1].run.progress).toBeNull()
    expect(JSON.stringify(json)).not.toContain('refreshToken')
  })

  it('상세·기록 — 진격봇 기록 25건(9종), 주술봇 7건', async () => {
    const detail = cowatchBotDetailSchema.parse(
      (await call(`/${MOCK_BOT_IDS.attack}`)).json,
    )
    expect(detail.settings.waitNotice.leadSec).toBe(120)
    expect(detail.createdBy).toBe('admin-example')

    const attack = cowatchBotEventListSchema.parse(
      (await call(`/${MOCK_BOT_IDS.attack}/events`)).json,
    )
    expect(attack.items).toHaveLength(25)
    expect(new Set(attack.items.map((event) => event.type)).size).toBe(9)
    // 최신순
    expect(attack.items[0].seq).toBe(25)

    const jujutsu = cowatchBotEventListSchema.parse(
      (await call(`/${MOCK_BOT_IDS.jujutsu}/events`)).json,
    )
    expect(jujutsu.items.map((event) => event.type)).toContain('BOT_ENDED')
    expect(jujutsu.items).toHaveLength(7)
  })

  it('없는 봇은 404, UUID가 아니면 400', async () => {
    const missing = await call('/00000000-0000-4000-8000-000000000000')
    expect(missing.status).toBe(404)
    expect(missing.json).toMatchObject({ type: 'cowatch-bot-not-found' })
    expect((await call('/12')).status).toBe(400)
  })

  it('봇 서버 연결 실패 — 조회 셋은 200, 명령은 503', async () => {
    setMockBotServerReachable(false)
    const list = cowatchBotListSchema.parse((await call('')).json)
    expect(list).toEqual({
      botServer: { reachable: false, instanceId: null, startedAt: null },
      runningCount: null,
      items: [],
    })
    expect(
      cowatchBotDetailResultSchema.parse(
        (await call(`/${MOCK_BOT_IDS.attack}`)).json,
      ),
    ).toEqual({
      botServer: { reachable: false, instanceId: null, startedAt: null },
    })
    expect(
      cowatchBotEventListSchema.parse(
        (await call(`/${MOCK_BOT_IDS.attack}/events`)).json,
      ).items,
    ).toEqual([])
    const stop = await call(`/${MOCK_BOT_IDS.attack}/stop`, 'POST', {})
    expect(stop).toMatchObject({
      status: 503,
      json: { type: 'bot-server-unavailable' },
    })
    const run = await call(`/${MOCK_BOT_IDS.chainsaw}/run`, 'POST', {})
    expect(run.status).toBe(503)
  })
})

describe('케이스 129 — 봇 추가', () => {
  it('고른 계정으로 200 OPENING, 목록 끝에 붙고 그 계정 이름을 쓴다', async () => {
    const result = await call('', 'POST', {
      accountUid: MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
      settings: settings({ roomTitle: '  새 방  ' }),
    })
    expect(result.status).toBe(200)
    const detail = cowatchBotDetailSchema.parse(result.json)
    expect(detail.run.status).toBe('OPENING')
    expect(detail.roomTitle).toBe('새 방')
    expect(detail.account).toEqual({
      uid: MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
      nickname: '귀멸봇',
      nicknameCode: '221007',
    })
    const list = cowatchBotListSchema.parse((await call('')).json)
    expect(list.items.at(-1)?.botId).toBe(detail.botId)
    expect(list.runningCount).toBe(3)
  })

  it.each([
    [{ roomTitle: '금칙어 방' }, 'roomTitle', 'ROOM_TITLE_REJECTED'],
    [{ endTrimSec: 181 }, 'endTrimSec', 'END_TRIM_RANGE'],
    [
      {
        waitNotice: {
          leadSec: 120,
          nextEpisodeText: '',
          finalEpisodeText: '금칙어',
        },
      },
      'waitNotice.finalEpisodeText',
      'NOTICE_TEXT_REJECTED',
    ],
  ])('설정 검사 %o → 422 %s·%s', async (patch, field, reason) => {
    const result = await call('', 'POST', {
      accountUid: MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
      settings: settings(patch),
    })
    expect(result.status).toBe(422)
    expect(result.json).toMatchObject({
      type: 'cowatch-bot-settings-invalid',
      field,
      reason,
    })
  })

  it('시작 회차에 링크가 없으면 START_EPISODE_UNLINKED', async () => {
    // 프리렌 26화(526)는 링크가 빈 회차다(작품 목 픽스처).
    const result = await call('', 'POST', {
      accountUid: MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
      settings: settings({
        cowatchTitleId: 12,
        startCowatchEpisodeId: 526,
        endCowatchEpisodeId: 538,
      }),
    })
    expect(result.json).toMatchObject({
      field: 'startCowatchEpisodeId',
      reason: 'START_EPISODE_UNLINKED',
    })
  })

  it('`accountUid`가 UUID가 아니거나 없으면 400, 옛 `refreshToken` 본문도 400', async () => {
    for (const body of [
      { accountUid: '12', settings: settings() },
      { settings: settings() },
      { refreshToken: 'eyJ.old', settings: settings() },
    ]) {
      const result = await call('', 'POST', body)
      expect(result).toMatchObject({
        status: 400,
        json: { type: 'invalid-request' },
      })
    }
  })
})

describe('케이스 129 — 실행·중지·설정·지우기', () => {
  const chainsaw = `/${MOCK_BOT_IDS.chainsaw}`

  it('실행 → 200 OPENING(그 봇 계정), 돌고 있으면 409 running, 본문 칸은 읽지 않는다', async () => {
    const ok = await call(`${chainsaw}/run`, 'POST', {
      refreshToken: 'ignored',
    })
    const detail = cowatchBotDetailSchema.parse(ok.json)
    expect(detail.run.status).toBe('OPENING')
    expect(detail.account.nickname).toBe('체인소봇')
    const again = await call(`${chainsaw}/run`, 'POST', {})
    expect(again).toMatchObject({
      status: 409,
      json: { type: 'cowatch-bot-running' },
    })
  })

  it('중지 → OFF·ADMIN, 기록에 「봇 종료」 한 줄', async () => {
    const result = await call(`/${MOCK_BOT_IDS.attack}/stop`, 'POST', {})
    const detail = cowatchBotDetailSchema.parse(result.json)
    expect(detail.run).toMatchObject({ status: 'OFF', endReason: 'ADMIN' })
    expect(detail.botServer.startedAt).toBeNull()
    const events = cowatchBotEventListSchema.parse(
      (await call(`/${MOCK_BOT_IDS.attack}/events`)).json,
    )
    expect(events.items[0]).toMatchObject({
      seq: 26,
      type: 'BOT_ENDED',
      detail: { reason: 'ADMIN' },
    })
  })

  it('설정 — 돌고 있으면 다음 바퀴 대기 버전, 꺼진 봇은 설정만', async () => {
    const running = await call(`/${MOCK_BOT_IDS.attack}/settings`, 'PUT', {
      settings: settings({ roomTitle: '바뀐 방' }),
      applyMode: 'NEXT_ROUND',
    })
    expect(cowatchBotDetailSchema.parse(running.json).run).toMatchObject({
      status: 'RUNNING',
      pendingConfigVersion: 4,
    })
    const off = await call(`${chainsaw}/settings`, 'PUT', {
      settings: settings({
        cowatchTitleId: MOCK_BOT_TITLES.chainsaw,
        startCowatchEpisodeId: 5201,
        endCowatchEpisodeId: 5212,
      }),
      applyMode: null,
    })
    expect(cowatchBotDetailSchema.parse(off.json).run.status).toBe('OFF')
    const bad = await call(`${chainsaw}/settings`, 'PUT', {
      settings: settings({ endTrimSec: 200 }),
      applyMode: null,
    })
    expect(bad.json).toMatchObject({
      field: 'endTrimSec',
      reason: 'END_TRIM_RANGE',
    })
  })

  it('지우기 — 돌고 있으면 409, 꺼진 봇은 200 {} 뒤 목록에서 빠짐', async () => {
    const running = await call(`/${MOCK_BOT_IDS.attack}`, 'DELETE')
    expect(running).toMatchObject({
      status: 409,
      json: { type: 'cowatch-bot-running' },
    })
    const ok = await call(chainsaw, 'DELETE')
    expect(ok).toEqual({ status: 200, json: {} })
    const list = cowatchBotListSchema.parse((await call('')).json)
    expect(list.items.map((bot) => bot.botId)).not.toContain(
      MOCK_BOT_IDS.chainsaw,
    )
  })
})

/* ─────────────── 봇 계정(SPEC-FDH-336-admin-fe §3.8) ─────────────── */

const UID_PREFIX = '0199a1b2-c3d4-7e5f-8a6b-7c8d9e0f'

async function accountList() {
  return cowatchBotAccountListSchema.parse((await accountsCall('')).json)
}

describe('케이스 53 — 목 계약: 계정 3경로', () => {
  it('처음 계정 여섯이 §3.8 표 그대로(만든 시각 최신순·uid·코드·쓰는 봇)', async () => {
    const list = await accountList()
    expect(list.botServer).toEqual({
      reachable: true,
      instanceId: MOCK_BOT_SERVER.instanceId,
      startedAt: MOCK_BOT_SERVER.startedAt,
    })
    expect(
      list.items.map((item) => [
        `${item.nickname} #${item.nicknameCode}`,
        item.uid.slice(UID_PREFIX.length),
        item.createdAt,
        item.bot?.status ?? null,
      ]),
    ).toEqual([
      ['하이큐봇 #640118', '1a26', '2026-10-18T07:20:00.000Z', null],
      ['귀멸봇 #221007', '1a25', '2026-10-18T00:12:00.000Z', null],
      ['주술봇 #072254', '1a24', '2026-10-16T17:50:00.000Z', 'OFF'],
      ['체인소봇 #330915', '1a23', '2026-10-16T02:05:00.000Z', 'OFF'],
      ['프리렌봇 #118207', '1a22', '2026-10-15T09:40:00.000Z', 'OPENING'],
      ['진격봇 #004213', '1a21', '2026-10-15T01:00:00.000Z', 'RUNNING'],
    ])
    for (const item of list.items) {
      expect(item.uid.startsWith(UID_PREFIX)).toBe(true)
    }
    expect(list.items[5].bot).toEqual({
      botId: MOCK_BOT_IDS.attack,
      status: 'RUNNING',
      titleKo: '진격의 거인',
    })
    expect(list.items[4].bot?.titleKo).toBe('장송의 프리렌')
  })

  it('봇 넷의 `account.uid`가 계정 uid와 같다', async () => {
    const bots = cowatchBotListSchema.parse((await call('')).json)
    const uids = new Set((await accountList()).items.map((item) => item.uid))
    expect(bots.items).toHaveLength(4)
    for (const bot of bots.items) expect(uids.has(bot.account.uid)).toBe(true)
    expect(bots.items.map((bot) => bot.account.uid)).toEqual([
      MOCK_BOT_ACCOUNT_UIDS.attack,
      MOCK_BOT_ACCOUNT_UIDS.frieren,
      MOCK_BOT_ACCOUNT_UIDS.chainsaw,
      MOCK_BOT_ACCOUNT_UIDS.jujutsu,
    ])
  })

  it('만들기 응답·지우기 응답이 §3.2 스키마를 통과한다', async () => {
    const created = await accountsCall('', 'POST', { nickname: '스파이봇' })
    expect(created.status).toBe(200)
    const account = cowatchBotAccountSchema.parse(created.json)
    expect(account).toMatchObject({ nickname: '스파이봇', bot: null })
    expect(account.nicknameCode).toMatch(/^\d{6}$/)
    const removed = await accountsCall(`/${account.uid}`, 'DELETE')
    expect(removed).toEqual({ status: 200, json: {} })
  })

  it('연결 실패면 `bot` 모두 null, `reachable` false, 행은 그대로', async () => {
    setMockBotServerReachable(false)
    const list = await accountList()
    expect(list.botServer).toEqual({
      reachable: false,
      instanceId: null,
      startedAt: null,
    })
    expect(list.items).toHaveLength(6)
    expect(list.items.every((item) => item.bot === null)).toBe(true)
  })

  it('봇 서버 재시작(봇 비움)이면 계정은 남고 `bot`이 모두 null', async () => {
    clearCowatchBotMocks()
    const list = await accountList()
    expect(list.items).toHaveLength(6)
    expect(list.items.every((item) => item.bot === null)).toBe(true)
  })
})

describe('케이스 54 — 목 상태: 차례로', () => {
  it('만들기 → 지우기 → 실행 422 → 409 → 봇 추가 → 같은 계정 409 → 연결 실패 503 → 51자 400', async () => {
    // 계정 만들기 — 맨 위에 생긴다.
    const created = cowatchBotAccountSchema.parse(
      (await accountsCall('', 'POST', { nickname: '  새 봇  ' })).json,
    )
    expect(created.nickname).toBe('  새 봇  ')
    expect((await accountList()).items[0].uid).toBe(created.uid)

    // 체인소봇 계정 지우기(꺼진 봇) → 체인소봇 실행 422, 봇 목록의 닉네임·코드는 null.
    expect(
      (await accountsCall(`/${MOCK_BOT_ACCOUNT_UIDS.chainsaw}`, 'DELETE'))
        .status,
    ).toBe(200)
    expect(
      (await accountList()).items.map((item) => item.nickname),
    ).not.toContain('체인소봇')
    const run = await call(`/${MOCK_BOT_IDS.chainsaw}/run`, 'POST', {})
    expect(run).toMatchObject({
      status: 422,
      json: { type: 'cowatch-bot-account-deleted' },
    })
    const bots = cowatchBotListSchema.parse((await call('')).json)
    expect(
      bots.items.find((bot) => bot.botId === MOCK_BOT_IDS.chainsaw)?.account,
    ).toEqual({
      uid: MOCK_BOT_ACCOUNT_UIDS.chainsaw,
      nickname: null,
      nicknameCode: null,
    })

    // 진격봇 계정 지우기(운영 중) → 409.
    expect(
      await accountsCall(`/${MOCK_BOT_ACCOUNT_UIDS.attack}`, 'DELETE'),
    ).toMatchObject({
      status: 409,
      json: { type: 'cowatch-bot-account-running' },
    })

    // 귀멸봇으로 봇 추가 → 계정 목록의 귀멸봇 `bot`이 OPENING.
    const added = await call('', 'POST', {
      accountUid: MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
      settings: settings(),
    })
    expect(added.status).toBe(200)
    const demon = (await accountList()).items.find(
      (item) => item.uid === MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
    )
    expect(demon?.bot?.status).toBe('OPENING')

    // 같은 계정으로 또 봇 추가 → 409 in-use.
    expect(
      await call('', 'POST', {
        accountUid: MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
        settings: settings(),
      }),
    ).toMatchObject({
      status: 409,
      json: { type: 'cowatch-bot-account-in-use' },
    })

    // 연결 실패에서 지우기 → 503.
    setMockBotServerReachable(false)
    expect(
      await accountsCall(`/${MOCK_BOT_ACCOUNT_UIDS.haikyu}`, 'DELETE'),
    ).toMatchObject({
      status: 503,
      json: { type: 'bot-server-unavailable' },
    })
    setMockBotServerReachable(true)

    // 51자 만들기 → 400.
    expect(
      await accountsCall('', 'POST', { nickname: '가'.repeat(51) }),
    ).toMatchObject({ status: 400, json: { type: 'invalid-request' } })
  })

  it('판정 순서 — 지우기 400 → 404, 봇 추가 404·422, 실행 404', async () => {
    expect((await accountsCall('/12', 'DELETE')).status).toBe(400)
    expect(
      await accountsCall('/00000000-0000-4000-8000-000000000000', 'DELETE'),
    ).toMatchObject({
      status: 404,
      json: { type: 'cowatch-bot-account-not-found' },
    })
    expect(
      await call('', 'POST', {
        accountUid: '00000000-0000-4000-8000-000000000000',
        settings: settings(),
      }),
    ).toMatchObject({
      status: 404,
      json: { type: 'cowatch-bot-account-not-found' },
    })
    await accountsCall(`/${MOCK_BOT_ACCOUNT_UIDS.haikyu}`, 'DELETE')
    expect(
      await call('', 'POST', {
        accountUid: MOCK_BOT_ACCOUNT_UIDS.haikyu,
        settings: settings(),
      }),
    ).toMatchObject({
      status: 422,
      json: { type: 'cowatch-bot-account-deleted' },
    })
    // 이미 지운 계정을 또 지우면 404.
    expect(
      await accountsCall(`/${MOCK_BOT_ACCOUNT_UIDS.haikyu}`, 'DELETE'),
    ).toMatchObject({
      status: 404,
      json: { type: 'cowatch-bot-account-not-found' },
    })
  })

  it('만들기 — 빈 값·이모지 50개·공백 한 칸', async () => {
    expect((await accountsCall('', 'POST', { nickname: '' })).status).toBe(400)
    expect(
      (await accountsCall('', 'POST', { nickname: '😀'.repeat(50) })).status,
    ).toBe(200)
    expect((await accountsCall('', 'POST', { nickname: ' ' })).status).toBe(200)
    expect((await accountsCall('', 'POST', { nickname: 1 })).status).toBe(400)
  })
})

describe('W19 — 목 `settings.provider` (SPEC-FDH-409-admin §3.6)', () => {
  /** 주술회전(17) 47화에 TVING을 다 붙이고 1기 2화(4128)만 뗀다. 넷플릭스는 1기만. */
  beforeEach(() => {
    addTvingSceneMock()
    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      for (const episode of title.episodes) {
        if (episode.cowatchEpisodeId === 4128) episode.tving = null
      }
    })
  })

  const JUJUTSU = {
    cowatchTitleId: 17,
    startCowatchEpisodeId: 4127,
    endCowatchEpisodeId: 4174,
  }

  function add(patch: Record<string, unknown>) {
    return call('', 'POST', {
      accountUid: MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
      settings: { ...settings(JUJUTSU), ...patch },
    })
  }

  it('TVING 봇 — 상세 `settings.provider` TVING, `playableCount`는 TVING 링크 수', async () => {
    const result = await add({ provider: 'TVING' })
    expect(result.status).toBe(200)
    const detail = cowatchBotDetailSchema.parse(result.json)
    expect(detail.settings.provider).toBe('TVING')
    expect(detail.playableCount).toBe(46)
  })

  it('봇 추가에서 없거나 null이면 NETFLIX — 넷플릭스 링크(1기 24화)만 센다', async () => {
    for (const provider of [undefined, null]) {
      resetCowatchBotMocks()
      const result = await add({ provider })
      const detail = cowatchBotDetailSchema.parse(result.json)
      expect(detail.settings.provider).toBe('NETFLIX')
      expect(detail.playableCount).toBe(24)
    }
  })

  it('다른 값(`WAVVE`·소문자·숫자)은 400 `invalid-request`, 칸 `settings.provider`', async () => {
    for (const provider of ['WAVVE', 'tving', 1]) {
      const result = await add({ provider })
      expect(result).toMatchObject({
        status: 400,
        json: { type: 'invalid-request', field: 'settings.provider' },
      })
    }
  })

  it('시작 회차에 고른 OTT 링크가 없으면 422 START_EPISODE_UNLINKED — 넷플릭스는 통과', async () => {
    const tving = await add({ provider: 'TVING', startCowatchEpisodeId: 4128 })
    expect(tving.json).toMatchObject({
      field: 'startCowatchEpisodeId',
      reason: 'START_EPISODE_UNLINKED',
    })
    const netflix = await add({
      provider: 'NETFLIX',
      startCowatchEpisodeId: 4128,
    })
    expect(netflix.status).toBe(200)
  })

  it('설정 바꾸기에서 없거나 null이면 그 봇의 지금 값, 봇 서버 연결 실패면 503', async () => {
    const created = cowatchBotDetailSchema.parse(
      (await add({ provider: 'TVING' })).json,
    )
    // 넷플릭스 칸이 있는 본문에서 칸을 뺀다 — 서버는 봇의 지금 값(TVING)을 쓴다.
    const { provider, ...withoutProvider } = settings({
      ...JUJUTSU,
      roomTitle: '바꾼 방',
    })
    expect(provider).toBe('NETFLIX')
    const kept = await call(`/${created.botId}/settings`, 'PUT', {
      settings: withoutProvider,
      applyMode: 'NEXT_ROUND',
    })
    expect(cowatchBotDetailSchema.parse(kept.json).settings.provider).toBe(
      'TVING',
    )
    // 지금 값(TVING)으로 시작 회차를 본다.
    const unlinked = await call(`/${created.botId}/settings`, 'PUT', {
      settings: { ...withoutProvider, startCowatchEpisodeId: 4128 },
      applyMode: 'NEXT_ROUND',
    })
    expect(unlinked.json).toMatchObject({ reason: 'START_EPISODE_UNLINKED' })

    setMockBotServerReachable(false)
    const down = await call(`/${created.botId}/settings`, 'PUT', {
      settings: { ...withoutProvider, provider: null },
      applyMode: 'NEXT_ROUND',
    })
    expect(down).toMatchObject({
      status: 503,
      json: { type: 'bot-server-unavailable' },
    })
  })
})
