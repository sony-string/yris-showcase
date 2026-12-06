import { QueryClient } from '@tanstack/react-query'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { clearLocalSession } from '@/lib/session'
import { STORAGE_KEYS } from '@/lib/storage'
import {
  readPreviousVisitorId,
  readVisitorId,
  rememberVisitorId,
  visitorIdHeaders,
  withVisitorHandover,
} from '@/lib/visitor-id'

const A = '6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b'
const B = '0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d'

function blockStorage() {
  const storage = window.localStorage
  vi.spyOn(storage, 'getItem').mockImplementation(() => {
    throw new Error('blocked')
  })
  vi.spyOn(storage, 'setItem').mockImplementation(() => {
    throw new Error('blocked')
  })
}

describe('방문자 번호 — 응답 헤더 저장 (케이스 63)', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('번호를 만들지 않는다 — 없으면 헤더 조각이 비어 있다', () => {
    expect(readVisitorId()).toBeNull()
    expect(visitorIdHeaders()).toStrictEqual({})
  })

  it('케이스 63 ③ — 저장소 B · 응답 A면 A로 덮고, 헤더 조각이 A를 싣는다', () => {
    window.localStorage.setItem(STORAGE_KEYS.visitorId, B)
    rememberVisitorId(A.toUpperCase())
    expect(window.localStorage.getItem(STORAGE_KEYS.visitorId)).toBe(A)
    expect(visitorIdHeaders()).toStrictEqual({ 'X-Yris-Visitor-Id': A })
  })

  it('케이스 63 ④ — 응답 값이 UUID가 아니면 그대로 둔다', () => {
    window.localStorage.setItem(STORAGE_KEYS.visitorId, A)
    rememberVisitorId('not-a-uuid')
    rememberVisitorId(null)
    expect(readVisitorId()).toBe(A)
  })

  it('저장소가 막혀 있으면 받은 번호를 메모리에 둔다', () => {
    blockStorage()
    rememberVisitorId(A)
    expect(readVisitorId()).toBe(A)
  })
})

describe('방문자 번호 — 로그아웃 뒤 유지 (케이스 64)', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('케이스 64 — 저장소 A · 로그아웃: 접두사 일괄 삭제 뒤에도 A 그대로다', () => {
    window.localStorage.setItem(STORAGE_KEYS.visitorId, A)
    window.localStorage.setItem(STORAGE_KEYS.profile, '{}')
    clearLocalSession(new QueryClient())
    expect(window.localStorage.getItem(STORAGE_KEYS.visitorId)).toBe(A)
    expect(window.localStorage.getItem(STORAGE_KEYS.profile)).toBeNull()
  })

  it('케이스 64 — 저장소가 막힌 환경의 메모리 값도 로그아웃 뒤 그대로다', () => {
    blockStorage()
    rememberVisitorId(A)
    clearLocalSession(new QueryClient())
    expect(readVisitorId()).toBe(A)
  })
})

describe('방문자 번호 — 예전 번호 넘겨주기', () => {
  it('케이스 65 — 다른 번호로 덮이면 덮인 번호를 넘겨줄 예전 번호로 두고, 처음 받는 번호에는 두지 않는다', () => {
    rememberVisitorId(A)
    expect(readPreviousVisitorId()).toBeNull()

    rememberVisitorId(B)

    expect(readVisitorId()).toBe(B)
    expect(readPreviousVisitorId()).toBe(A)
  })

  it('케이스 65 ②③ — 가이드 요청은 예전 번호를 싣고, 성공하면 비운다 — 실패하면 남겨 다음 요청이 다시 싣는다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.visitorId, A)
    rememberVisitorId(B)
    const sent: Record<string, string>[] = []

    await expect(
      withVisitorHandover((headers) => {
        sent.push(headers)
        return Promise.reject(new Error('mock'))
      }),
    ).rejects.toThrow()
    expect(readPreviousVisitorId()).toBe(A)

    await withVisitorHandover((headers) => {
      sent.push(headers)
      return Promise.resolve()
    })
    await withVisitorHandover((headers) => {
      sent.push(headers)
      return Promise.resolve()
    })

    expect(sent).toStrictEqual([
      { 'X-Yris-Visitor-Id': A },
      { 'X-Yris-Visitor-Id': A },
      { 'X-Yris-Visitor-Id': B },
    ])
    expect(readPreviousVisitorId()).toBeNull()
  })

  it('케이스 65 ④ — 넘겨줄 예전 번호도 로그아웃 뒤에 남고, 챗봇 요청은 지금 번호를 싣는다', () => {
    window.localStorage.setItem(STORAGE_KEYS.visitorId, A)
    rememberVisitorId(B)
    clearLocalSession(new QueryClient())
    expect(readPreviousVisitorId()).toBe(A)
    expect(visitorIdHeaders()).toStrictEqual({ 'X-Yris-Visitor-Id': B })
  })
})
