import { afterEach, describe, expect, it, vi } from 'vitest'
import { roomShareUrl } from '@/lib/share-link'

afterEach(() => {
  vi.unstubAllEnvs()
})

describe('roomShareUrl', () => {
  it('공유 주소(VITE_SHARE_BASE_URL) 뒤에 웹 방 화면 경로를 붙인다', () => {
    expect(roomShareUrl('room-1')).toBe(
      'http://localhost:5173/cowatch/rooms/room-1',
    )
  })

  it('웹 주소(VITE_WEB_BASE_URL)가 아니라 공유 주소를 쓴다 — 운영값 https://yris.moe', async () => {
    vi.stubEnv('VITE_SHARE_BASE_URL', 'https://yris.moe')
    vi.resetModules()
    const fresh = await import('@/lib/share-link')
    expect(fresh.roomShareUrl('R')).toBe('https://yris.moe/cowatch/rooms/R')
  })

  it('방 ID에 주소 예약 문자가 있으면 경로 한 칸으로 감싼다', () => {
    expect(roomShareUrl('a/b?c')).toBe(
      'http://localhost:5173/cowatch/rooms/a%2Fb%3Fc',
    )
  })
})
