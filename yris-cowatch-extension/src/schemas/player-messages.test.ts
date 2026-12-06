import { describe, expect, it } from 'vitest'
import {
  panelToTabMessageSchema,
  tabToPanelMessageSchema,
} from '@/schemas/player-messages'

const STATE = {
  type: 'player/state',
  videoId: '81234567',
  positionMs: 724000,
  durationMs: 1485200,
  paused: false,
  ended: false,
  seeking: false,
  buffering: false,
}

describe('panelToTabMessageSchema', () => {
  it('문자열 위치의 이동과 모르는 type은 받지 않는다 — #5', () => {
    expect(
      panelToTabMessageSchema.safeParse({
        type: 'player/seek',
        positionMs: '1000',
      }).success,
    ).toBe(false)
    expect(
      panelToTabMessageSchema.safeParse({ type: 'player/open' }).success,
    ).toBe(false)
  })

  it('ARCH §5.6의 패널 → 탭 다섯 가지를 받는다', () => {
    for (const message of [
      { type: 'player/play' },
      { type: 'player/pause' },
      { type: 'player/seek', positionMs: 870000 },
      { type: 'player/lock', on: true },
      { type: 'player/detach' },
    ]) {
      expect(panelToTabMessageSchema.parse(message)).toEqual(message)
    }
  })
})

describe('tabToPanelMessageSchema', () => {
  it('player/state는 일곱 칸을 그대로 통과시키고 칸이 더 붙으면 받지 않는다 — #22', () => {
    const parsed = tabToPanelMessageSchema.parse(STATE)

    expect(parsed).toEqual(STATE)
    expect(Object.keys(parsed).filter((key) => key !== 'type')).toHaveLength(7)
    expect(
      tabToPanelMessageSchema.safeParse({ ...STATE, title: '프리렌' }).success,
    ).toBe(false)
  })

  it('player/state의 adPlaying은 없어도 받고, 있으면 boolean만 받는다(칸 더하기) — #67c', () => {
    expect(tabToPanelMessageSchema.parse(STATE)).not.toHaveProperty('adPlaying')
    for (const adPlaying of [true, false]) {
      expect(tabToPanelMessageSchema.parse({ ...STATE, adPlaying })).toEqual({
        ...STATE,
        adPlaying,
      })
    }
    for (const adPlaying of ['true', 1, null]) {
      expect(
        tabToPanelMessageSchema.safeParse({ ...STATE, adPlaying }).success,
      ).toBe(false)
    }
  })

  it('영상 번호는 숫자 1~20자리, 길이는 양의 정수만 받는다', () => {
    const invalid = [
      { ...STATE, videoId: 'abc' },
      { ...STATE, videoId: '1'.repeat(21) },
      { ...STATE, durationMs: 0 },
      { ...STATE, positionMs: 1.5 },
      { ...STATE, positionMs: -1 },
    ]
    for (const message of invalid) {
      expect(tabToPanelMessageSchema.safeParse(message).success).toBe(false)
    }
  })

  it('막은 입력은 pointer·key 둘로만 알린다', () => {
    expect(
      tabToPanelMessageSchema.safeParse({
        type: 'player/blocked',
        input: 'pointer',
      }).success,
    ).toBe(true)
    expect(
      tabToPanelMessageSchema.safeParse({
        type: 'player/blocked',
        input: 'play',
      }).success,
    ).toBe(false)
  })

  it('막은 다음 화 누름 player/next-pressed는 본문 없이만 받는다 — FDH-233 SD-38', () => {
    const message = { type: 'player/next-pressed' }

    expect(tabToPanelMessageSchema.parse(message)).toEqual(message)
    expect(
      tabToPanelMessageSchema.safeParse({ ...message, input: 'pointer' })
        .success,
    ).toBe(false)
  })
})

describe('tabToPanelMessageSchema — TVING(SPEC-FDH-409-extension §3.4 표 1)', () => {
  it('videoId는 두 OTT 코드 식을 받고, 틀린 코드·옛 키 netflixVideoId는 받지 않는다 — FDH-409 #24', () => {
    const rest: Record<string, unknown> = { ...STATE }
    delete rest.videoId
    expect(
      tabToPanelMessageSchema.safeParse({ ...rest, videoId: 'E003278306' })
        .success,
    ).toBe(true)
    expect(
      tabToPanelMessageSchema.safeParse({ ...rest, videoId: '81234567' })
        .success,
    ).toBe(true)
    expect(
      tabToPanelMessageSchema.safeParse({ ...rest, videoId: 'E00327830' })
        .success,
    ).toBe(false)
    expect(
      tabToPanelMessageSchema.safeParse({ ...rest, netflixVideoId: '81234567' })
        .success,
    ).toBe(false)
  })

  it('TVING 영화 코드 M+1~9자리도 받고, 꼴이 다른 M·P 코드는 받지 않는다 — FDH-409 #86', () => {
    const ok = (videoId: string) =>
      tabToPanelMessageSchema.safeParse({ ...STATE, videoId }).success

    expect(ok('M000369589')).toBe(true)
    expect(ok('M38433')).toBe(true)
    expect(ok('M')).toBe(false)
    expect(ok('M0003695890')).toBe(false)
    expect(ok('P000000001')).toBe(false)
  })

  it('pageOpeningSec·pageRecapSec은 optional이고 0 이상 정수·끝 > 시작 두 칸 배열만 받는다 — FDH-409 #78 · SD-36', () => {
    const ok = (extra: Record<string, unknown>) =>
      tabToPanelMessageSchema.safeParse({ ...STATE, ...extra }).success

    expect(ok({})).toBe(true)
    expect(ok({ pageOpeningSec: [0, 11] })).toBe(true)
    expect(ok({ pageOpeningSec: [0, 11], pageRecapSec: [0, 90] })).toBe(true)
    expect(ok({ pageOpeningSec: [0, 0] })).toBe(false)
    expect(ok({ pageOpeningSec: [11, 0] })).toBe(false)
    expect(ok({ pageOpeningSec: [-1, 11] })).toBe(false)
    expect(ok({ pageRecapSec: [0, 11.5] })).toBe(false)
    expect(ok({ pageRecapSec: [0, 11, 12] })).toBe(false)
    expect(ok({ pageRecapSec: null })).toBe(false)
  })
})
