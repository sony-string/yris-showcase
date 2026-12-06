import { describe, expect, it } from 'vitest'
import {
  blockedBotLine,
  checkNickname,
  isPickable,
  usingBotCount,
  usingBotText,
} from './display'

/**
 * 봇 계정 표기 (SPEC-FDH-336-admin-fe §4 케이스 6·17, §3.3 입력 규칙 · §3.4 쓰는 봇 표시).
 */

const bot = (
  status: 'OFF' | 'OPENING' | 'RUNNING',
  titleKo: string | null,
) => ({ botId: '5f0c2b1e-0000-4000-8000-000000000001', status, titleKo })

describe('케이스 6 — 쓰는 봇 표시(§3.4 표)', () => {
  it.each([
    ['bot null', null, true, '쓰는 봇 없음', true],
    [
      'RUNNING',
      bot('RUNNING', '진격의 거인'),
      true,
      '운영 중 · 진격의 거인',
      false,
    ],
    [
      'OPENING',
      bot('OPENING', '장송의 프리렌'),
      true,
      '새 방 여는 중 · 장송의 프리렌',
      false,
    ],
    ['OFF', bot('OFF', '체인소 맨'), true, '꺼짐 · 체인소 맨', false],
    ['titleKo null', bot('RUNNING', null), true, '운영 중 · —', false],
    ['reachable false', null, false, '알 수 없음', false],
  ] as const)('%s → 「%s」', (_label, value, reachable, text, pickable) => {
    expect(usingBotText(value, reachable)).toBe(text)
    expect(isPickable({ bot: value }, reachable)).toBe(pickable)
  })

  it('도구 카드 「쓰는 봇 {m}」은 `bot`이 있는 행 수(`OFF` 포함)', () => {
    expect(
      usingBotCount([
        { bot: null },
        { bot: bot('OFF', 'a') },
        { bot: bot('OPENING', 'b') },
        { bot: bot('RUNNING', 'c') },
      ]),
    ).toBe(3)
  })

  it('6C 작은 줄은 `OPENING`·`RUNNING`만', () => {
    expect(blockedBotLine(bot('RUNNING', '진격의 거인'))).toBe(
      '쓰는 봇: 운영 중 · 진격의 거인',
    )
    expect(blockedBotLine(bot('OPENING', '장송의 프리렌'))).toBe(
      '쓰는 봇: 새 방 여는 중 · 장송의 프리렌',
    )
    expect(blockedBotLine(bot('OFF', '체인소 맨'))).toBeNull()
    expect(blockedBotLine(null)).toBeNull()
  })
})

describe('케이스 17 — 닉네임 글자 수(코드 포인트)', () => {
  it.each([
    ['50자', '가'.repeat(50), '50 / 50', false, true],
    ['51자', '가'.repeat(51), '51 / 50', true, false],
    ['이모지 50개', '😀'.repeat(50), '50 / 50', false, true],
    ['빈칸', '', '0 / 50', false, false],
  ])('%s → 「%s」', (_label, value, counter, tooLong, canSubmit) => {
    expect(checkNickname(value)).toStrictEqual({
      length: [...value].length,
      counter,
      tooLong,
      canSubmit,
    })
  })

  it('앞뒤 공백·공백만은 다듬지 않고 센다(SD-2)', () => {
    expect(checkNickname('  진격봇  ')).toMatchObject({
      length: 7,
      canSubmit: true,
    })
    expect(checkNickname(' ')).toMatchObject({ length: 1, canSubmit: true })
  })
})
