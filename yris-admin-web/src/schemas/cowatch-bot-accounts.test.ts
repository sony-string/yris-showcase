import { describe, expect, it } from 'vitest'
import { cowatchBotAccountListSchema } from './cowatch-bot-accounts'

/**
 * 봇 계정 스키마 (SPEC-FDH-336-admin-fe §4 케이스 52, §3.2 Zod 스키마).
 *
 * 모든 객체가 strict라 모르는 키·빠진 키는 실패하고, `status`는 세 값만 받는다. 와이어 꼴은
 * SPEC-FDH-336-admin-be §3.1 예시를 따른다.
 */

const server = {
  reachable: true,
  instanceId: 'b7e1c0d2-0000-4000-8000-000000000001',
  startedAt: '2026-10-24T00:30:00Z',
}

function account(bot: unknown = null): Record<string, unknown> {
  return {
    uid: '0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d07',
    nickname: '진격봇',
    nicknameCode: '004213',
    createdAt: '2026-10-24T01:00:00.123456Z',
    bot,
  }
}

const runningBot = {
  botId: '5f0c2b1e-0000-4000-8000-000000000001',
  status: 'RUNNING',
  titleKo: '진격의 거인',
}

function parse(items: unknown[], botServer: unknown = server) {
  return cowatchBotAccountListSchema.safeParse({ botServer, items }).success
}

describe('케이스 52 — 계정 목록 스키마 strict·enum', () => {
  it('admin-be §3.1 예시 그대로는 통과한다', () => {
    expect(parse([account(), account(runningBot)])).toBe(true)
  })

  it('모르는 키는 실패한다(행·봇·최상위)', () => {
    expect(parse([{ ...account(), createdBy: 'admin-example' }])).toBe(false)
    expect(parse([account({ ...runningBot, roomTitle: 'x' })])).toBe(false)
    expect(
      cowatchBotAccountListSchema.safeParse({
        botServer: server,
        items: [],
        total: 0,
      }).success,
    ).toBe(false)
  })

  it('빠진 키는 실패한다', () => {
    const rest = account()
    delete rest.createdAt
    expect(parse([rest])).toBe(false)
    const noTitle: Record<string, unknown> = { ...runningBot }
    delete noTitle.titleKo
    expect(parse([account(noTitle)])).toBe(false)
  })

  it('`status` 「PAUSED」는 실패한다', () => {
    expect(parse([account({ ...runningBot, status: 'PAUSED' })])).toBe(false)
  })

  it('`titleKo` null은 통과한다', () => {
    expect(parse([account({ ...runningBot, titleKo: null })])).toBe(true)
  })

  it('`bot` null은 통과한다(연결 실패면 두 칸 null인 botServer와 함께)', () => {
    expect(parse([account(null)])).toBe(true)
    expect(
      parse([account(null)], {
        reachable: false,
        instanceId: null,
        startedAt: null,
      }),
    ).toBe(true)
  })

  it('`botServer`만 있으면 실패한다', () => {
    expect(
      cowatchBotAccountListSchema.safeParse({ botServer: server }).success,
    ).toBe(false)
  })
})
