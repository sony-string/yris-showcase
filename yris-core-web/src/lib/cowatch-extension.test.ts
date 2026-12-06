import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  checkProtocol,
  hasTransientActivation,
  isSupportedBrowser,
  probeExtension,
  probeForRoom,
  sendOpenRoom,
  type ProbeResult,
} from '@/lib/cowatch-extension'
import {
  installTestExtension,
  sentOfType,
  setUserActivation,
  setUserAgentData,
} from '@/test/fake-extension'
import { useAuthStore } from '@/stores/auth-store'

afterEach(() => {
  vi.useRealTimers()
})

describe('isSupportedBrowser', () => {
  it.each([
    ['PC 크롬', 'Google Chrome'],
    ['PC 엣지', 'Microsoft Edge'],
    ['PC 웨일', 'Whale'],
    ['PC 브레이브', 'Brave'],
    ['PC 오페라', 'Opera'],
  ])('%s는 브랜드와 상관없이 지원 브라우저다', (_label, brand) => {
    setUserAgentData({ brands: ['Chromium', brand], mobile: false })

    expect(isSupportedBrowser()).toBe(true)
  })

  it('판별 정보가 없으면 지원 브라우저가 아니다', () => {
    expect(isSupportedBrowser()).toBe(false)
  })

  it.each([
    ['모바일 크롬', 'Google Chrome'],
    ['모바일 엣지', 'Microsoft Edge'],
    ['모바일 웨일', 'Whale'],
  ])('%s는 지원 브라우저가 아니다', (_label, brand) => {
    setUserAgentData({ brands: ['Chromium', brand], mobile: true })

    expect(isSupportedBrowser()).toBe(false)
  })
})

describe('probeExtension', () => {
  it('PC 크롬 계열이 아니면 메시지를 보내지 않고 unsupported다', async () => {
    installTestExtension()

    await expect(probeExtension()).resolves.toBe('unsupported')
    expect(sentOfType('ping')).toHaveLength(0)
  })

  it('확장 런타임이 없으면 기다리지 않고 missing이다', async () => {
    setUserAgentData()
    vi.useFakeTimers()

    await expect(probeExtension()).resolves.toBe('missing')
  })

  it('콜백에 오류가 실리면 기다리지 않고 missing이다', async () => {
    setUserAgentData()
    installTestExtension({ kind: 'lastError' })
    vi.useFakeTimers()

    await expect(probeExtension()).resolves.toBe('missing')
  })

  it('1초 안에 응답이 없으면 missing이다', async () => {
    setUserAgentData()
    installTestExtension({ kind: 'silent' })
    vi.useFakeTimers()

    const result = probeExtension()
    await vi.advanceTimersByTimeAsync(999)
    let settled = false
    void result.then(() => {
      settled = true
    })
    await Promise.resolve()
    expect(settled).toBe(false)
    await vi.advanceTimersByTimeAsync(1)

    await expect(result).resolves.toBe('missing')
  })

  it.each([
    { label: '한 단계 앞선 확장', version: 4, expected: 'ready' },
    { label: '두 단계 뒤처진 확장', version: 1, expected: 'outdated' },
    { label: '두 단계 앞선 확장', version: 5, expected: 'web-outdated' },
  ])('웹 규약 3에 $label이면 $expected다', async ({ version, expected }) => {
    setUserAgentData()
    installTestExtension({
      kind: 'reply',
      response: { installed: true, protocolVersion: version },
    })

    await expect(probeExtension()).resolves.toBe(expected)
  })

  it('응답 모양이 다르면 outdated다', async () => {
    setUserAgentData()
    installTestExtension({ kind: 'reply', response: { ok: true } })

    await expect(probeExtension()).resolves.toBe('outdated')
  })

  it('규약 버전이 맞으면 ready이고 ping을 한 번 보낸다', async () => {
    setUserAgentData()
    installTestExtension({
      kind: 'reply',
      response: { installed: true, protocolVersion: 4 },
    })

    await expect(probeExtension()).resolves.toBe('ready')
    expect(sentOfType('ping')).toHaveLength(1)
  })
})

describe('probeExtension — 비회원 최소 규약', () => {
  function answerVersion(protocolVersion: number) {
    setUserAgentData()
    installTestExtension({
      kind: 'reply',
      response: { installed: true, protocolVersion },
    })
  }

  it.each([
    ['회원', true],
    ['회원이 아닌 사람', false],
  ])(
    '비회원을 아는 규약 2 확장이면 넷플릭스 방에서 %s도 ready다',
    async (_label, isMember) => {
      if (isMember) useAuthStore.getState().setAccessToken('member-token')
      answerVersion(2)

      expect(probeForRoom(await probeExtension(), 'NETFLIX')).toBe('ready')
    },
  )

  it('규약 1 예전 확장은 회원이어도 웹 규약 3과 두 단계 차이라 outdated다(cowatch-extension#66)', async () => {
    useAuthStore.getState().setAccessToken('member-token')
    answerVersion(1)

    expect(probeForRoom(await probeExtension(), 'NETFLIX')).toBe('outdated')
  })

  it('규약 1 예전 확장은 회원이 아니면 업데이트가 필요한 outdated다', async () => {
    answerVersion(1)

    await expect(probeExtension()).resolves.toBe('outdated')
  })
})

describe('checkProtocol', () => {
  it.each([
    { web: 3, ext: 1, expected: 'outdated' },
    { web: 3, ext: 2, expected: 'ready' },
    { web: 3, ext: 3, expected: 'ready' },
    { web: 3, ext: 4, expected: 'ready' },
    { web: 3, ext: 5, expected: 'web-outdated' },
    { web: 1, ext: 0, expected: 'ready' },
    { web: 1, ext: -1, expected: 'outdated' },
  ])('웹 규약 $web에 확장 $ext이면 $expected다', ({ web, ext, expected }) => {
    expect(checkProtocol(ext, web)).toBe(expected)
  })

  it('웹 규약을 주지 않으면 웹이 아는 지금 규약(3)으로 판정한다', () => {
    expect(checkProtocol(1)).toBe('outdated')
    expect(checkProtocol(4)).toBe('ready')
    expect(checkProtocol(5)).toBe('web-outdated')
  })
})

// SPEC-FDH-409-web §4 케이스 24·25 (LD-17)
describe('probeExtension — TVING 최소 규약', () => {
  it.each([
    {
      label: '확장 1 회원',
      version: 1,
      isMember: true,
      expected: 'outdated',
    },
    {
      label: '확장 1 비회원',
      version: 1,
      isMember: false,
      expected: 'outdated',
    },
    {
      label: '확장 2',
      version: 2,
      isMember: false,
      expected: 'tving-outdated',
    },
    {
      label: '확장 3',
      version: 3,
      isMember: false,
      expected: 'coupang-play-outdated',
    },
    { label: '확장 4', version: 4, isMember: false, expected: 'ready' },
    { label: '확장 5', version: 5, isMember: false, expected: 'web-outdated' },
  ])(
    '웹 규약 판정 — $label이면 $expected',
    async ({ version, isMember, expected }) => {
      if (isMember) useAuthStore.getState().setAccessToken('member-token')
      setUserAgentData()
      installTestExtension({
        kind: 'reply',
        response: { installed: true, protocolVersion: version },
      })

      await expect(probeExtension()).resolves.toBe(expected)
    },
  )

  it('결과 바꾸기 — tving-outdated는 TVING·쿠팡플레이면 outdated, 넷플릭스·모르는 OTT면 ready', () => {
    expect(probeForRoom('tving-outdated', 'TVING')).toBe('outdated')
    expect(probeForRoom('tving-outdated', 'COUPANG_PLAY')).toBe('outdated')
    expect(probeForRoom('tving-outdated', 'NETFLIX')).toBe('ready')
    expect(probeForRoom('tving-outdated', null)).toBe('ready')
  })

  it('결과 바꾸기 — coupang-play-outdated는 쿠팡플레이면 outdated, 넷플릭스·TVING·모르는 OTT면 ready', () => {
    expect(probeForRoom('coupang-play-outdated', 'COUPANG_PLAY')).toBe(
      'outdated',
    )
    expect(probeForRoom('coupang-play-outdated', 'TVING')).toBe('ready')
    expect(probeForRoom('coupang-play-outdated', 'NETFLIX')).toBe('ready')
    expect(probeForRoom('coupang-play-outdated', null)).toBe('ready')
  })

  it.each<ProbeResult>([
    'ready',
    'missing',
    'outdated',
    'web-outdated',
    'unsupported',
  ])('결과 바꾸기 — %s는 방 OTT와 상관없이 그대로다', (result) => {
    expect(probeForRoom(result, 'TVING')).toBe(result)
    expect(probeForRoom(result, 'COUPANG_PLAY')).toBe(result)
    expect(probeForRoom(result, 'NETFLIX')).toBe(result)
  })
})

describe('sendOpenRoom', () => {
  it('방 ID와 넷플릭스 주소를 그대로 한 번 보낸다', () => {
    const sent = installTestExtension()

    sendOpenRoom('r_1', 'https://www.netflix.com/watch/1')

    expect(sent.map((entry) => entry.message)).toStrictEqual([
      {
        type: 'open-room',
        roomId: 'r_1',
        ottUrl: 'https://www.netflix.com/watch/1',
      },
    ])
  })
})

describe('hasTransientActivation', () => {
  it('활성화가 식었으면 거짓이다', () => {
    setUserActivation(false)

    expect(hasTransientActivation()).toBe(false)
  })

  it('판별 API가 없으면 참으로 본다', () => {
    setUserActivation(undefined)

    expect(hasTransientActivation()).toBe(true)
  })
})
