import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import {
  getVisitorId,
  isCoreVisitorCookie,
  normalizeVisitorId,
} from '@/lib/visitor-id'
import { flushMicrotasks, removeCookie, setCookie } from '@/test/fake-chrome'
import type { Browser } from 'wxt/browser'

const A = '3f2504e0-4f89-41d3-9a0c-0305e82c3301'
const B = '9b2c7d1e-0a4f-4c3b-8e21-6d5f4a3b2c10'
const AT_V1 = { path: '/v1' } as const

type CookiesGet = (details: {
  url: string
  name: string
}) => Promise<Browser.cookies.Cookie | null>

/** 쿠키 읽기를 지켜본다 — 진짜 대역을 그대로 부르고 호출만 센다. */
function spyCookiesGet() {
  const cookies = fakeBrowser.cookies as unknown as { get: CookiesGet }
  const original = cookies.get
  const spy = vi.fn<CookiesGet>((details) => original(details))
  cookies.get = spy
  return spy
}

let warn: ReturnType<typeof vi.spyOn>

beforeEach(() => {
  warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
})

afterEach(() => {
  warn.mockRestore()
})

describe('normalizeVisitorId', () => {
  it('8-4-4-4-12 16진이면 소문자로, 아니면 null로 준다 — #2·#3', () => {
    expect(normalizeVisitorId(A)).toBe(A)
    expect(normalizeVisitorId(A.toUpperCase())).toBe(A)
    expect(normalizeVisitorId('1-2-3-4-5')).toBeNull()
    expect(normalizeVisitorId('abc')).toBeNull()
    expect(normalizeVisitorId('')).toBeNull()
    expect(normalizeVisitorId(null)).toBeNull()
    expect(normalizeVisitorId(undefined)).toBeNull()
  })
})

describe('getVisitorId', () => {
  it('core 주소 /v1/의 yris_vid를 읽어 준다 — #1', async () => {
    setCookie('yris_vid', A, AT_V1)
    const get = spyCookiesGet()

    await expect(getVisitorId()).resolves.toBe(A)
    expect(get).toHaveBeenCalledWith({
      url: 'http://localhost:8080/v1/',
      name: 'yris_vid',
    })
  })

  it('대문자 값은 소문자로 준다 — #2', async () => {
    setCookie('yris_vid', A.toUpperCase(), AT_V1)

    await expect(getVisitorId()).resolves.toBe(A)
  })

  it.each(['1-2-3-4-5', 'abc', ''])(
    '형식이 틀린 값(%j)은 null이다 — #3',
    async (value) => {
      setCookie('yris_vid', value, AT_V1)

      await expect(getVisitorId()).resolves.toBeNull()
    },
  )

  it('쿠키가 없으면 null이다 — #4', async () => {
    await expect(getVisitorId()).resolves.toBeNull()
  })

  it('쿠키 읽기가 실패하면 null이고 경고에 번호·쿠키 값이 없다 — #5', async () => {
    setCookie('yris_vid', A, AT_V1)
    const cookies = fakeBrowser.cookies as unknown as { get: CookiesGet }
    cookies.get = () => Promise.reject(new Error(`cookie ${A}`))

    await expect(getVisitorId()).resolves.toBeNull()
    expect(warn).toHaveBeenCalledTimes(1)
    expect(JSON.stringify(warn.mock.calls)).not.toContain(A)
  })

  it('값이 캐시에 있으면 다시 읽지 않는다 — #6', async () => {
    setCookie('yris_vid', A, AT_V1)
    const get = spyCookiesGet()

    await getVisitorId()
    await getVisitorId()
    await getVisitorId()

    expect(get).toHaveBeenCalledTimes(1)
  })

  it('없음은 캐시하지 않아 다음에 다시 읽는다', async () => {
    const get = spyCookiesGet()

    await expect(getVisitorId()).resolves.toBeNull()
    setCookie('yris_vid', A, AT_V1)
    await expect(getVisitorId()).resolves.toBe(A)
    expect(get).toHaveBeenCalledTimes(2)
  })

  it('설정 알림이 오면 캐시를 새 값으로 바꾼다 — #7', async () => {
    setCookie('yris_vid', A, AT_V1)
    await getVisitorId()
    const get = spyCookiesGet()

    setCookie('yris_vid', B.toUpperCase(), AT_V1)
    await flushMicrotasks()

    await expect(getVisitorId()).resolves.toBe(B)
    expect(get).not.toHaveBeenCalled()
  })

  it('덮어쓰기 제거 알림에서는 비우지 않고 뒤 설정 알림의 값을 쓴다 — #8', async () => {
    setCookie('yris_vid', A, AT_V1)
    await getVisitorId()
    const get = spyCookiesGet()

    // 이미 있는 쿠키에 다시 심으면 대역이 `overwrite` 제거 → 설정 순서로 알린다.
    setCookie('yris_vid', B, AT_V1)
    await flushMicrotasks()

    await expect(getVisitorId()).resolves.toBe(B)
    expect(get).not.toHaveBeenCalled()

    // 덮어쓰기 제거 알림만 와도 캐시는 그대로다(다시 읽지 않는다).
    removeCookie('yris_vid', 'overwrite', AT_V1)
    await flushMicrotasks()
    await expect(getVisitorId()).resolves.toBe(B)
    expect(get).not.toHaveBeenCalled()
  })

  it.each(['explicit', 'expired'] as const)(
    '제거(%s) 알림이 오면 캐시를 비워 다음에 다시 읽는다 — #9',
    async (cause) => {
      setCookie('yris_vid', A, AT_V1)
      await getVisitorId()

      removeCookie('yris_vid', cause, AT_V1)
      await flushMicrotasks()
      const get = spyCookiesGet()

      await expect(getVisitorId()).resolves.toBeNull()
      expect(get).toHaveBeenCalledTimes(1)
    },
  )

  it('다른 쿠키·다른 도메인·다른 경로의 알림은 캐시를 바꾸지 않는다 — #10', async () => {
    setCookie('yris_vid', A, AT_V1)
    await getVisitorId()
    const get = spyCookiesGet()

    setCookie('yris_rt', 'rt-2')
    setCookie('yris_vid', B, { path: '/v1', domain: 'example.com' })
    setCookie('yris_vid', B, { path: '/auth' })
    removeCookie('yris_vid', 'explicit', { path: '/auth' })
    removeCookie('yris_vid', 'explicit', { path: '/v1', domain: 'example.com' })
    await flushMicrotasks()

    await expect(getVisitorId()).resolves.toBe(A)
    expect(get).not.toHaveBeenCalled()
  })

  it('읽는 도중 설정 알림이 오면 늦게 끝난 읽기가 새 값을 덮지 않는다', async () => {
    setCookie('yris_vid', A, AT_V1)
    await flushMicrotasks()
    const reading = getVisitorId()
    setCookie('yris_vid', B, AT_V1)
    await flushMicrotasks()

    await reading
    await expect(getVisitorId()).resolves.toBe(B)
  })
})

describe('isCoreVisitorCookie', () => {
  const cookie = (overrides: Partial<Browser.cookies.Cookie>) =>
    ({
      name: 'yris_vid',
      value: A,
      domain: 'localhost',
      path: '/v1',
      ...overrides,
    }) as Browser.cookies.Cookie

  it('이름·도메인(상위 도메인 포함)·경로가 core /v1/에 닿는 쿠키만 참이다', () => {
    expect(isCoreVisitorCookie(cookie({}))).toBe(true)
    expect(isCoreVisitorCookie(cookie({ path: '/' }))).toBe(true)
    expect(isCoreVisitorCookie(cookie({ domain: '.localhost' }))).toBe(true)
    expect(isCoreVisitorCookie(cookie({ name: 'yris_rt' }))).toBe(false)
    expect(isCoreVisitorCookie(cookie({ path: '/auth' }))).toBe(false)
    expect(isCoreVisitorCookie(cookie({ domain: 'example.com' }))).toBe(false)
  })
})
