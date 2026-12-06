import { describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { createTestQueryClient } from '@/test/test-utils'
import {
  DISPLAY_LANGUAGE_HEADER,
  visitorNicknameQueryOptions,
} from '@/api/tier-list'
import { tierItemSchema } from '@/schemas/tier-list'

describe('tierItemSchema', () => {
  const item = { id: 1, title: '작품', posterUrl: null, archived: false }

  it('옛 서버가 첫 방영·인기 칸을 주지 않으면 null로 읽는다', () => {
    expect(tierItemSchema.parse(item)).toMatchObject({
      firstAiredYear: null,
      firstAiredQuarter: null,
      popularity: null,
    })
  })

  it('첫 방영 연도·분기와 인기값을 그대로 읽는다', () => {
    expect(
      tierItemSchema.parse({
        ...item,
        firstAiredYear: 2025,
        firstAiredQuarter: 3,
        popularity: 120000,
      }),
    ).toMatchObject({
      firstAiredYear: 2025,
      firstAiredQuarter: 3,
      popularity: 120000,
    })
  })
})

describe('visitorNicknameQueryOptions', () => {
  // 서버는 Accept-Language를 먼저 본다 — 두 값은 그 헤더가 없거나 깨졌을 때의 다음 단계다(SPEC-FDH-392-nickname-api).
  it('비회원 기본 이름 요청에 화면 표시 언어를 표시 언어 헤더와 lang 쿼리로 함께 싣는다', async () => {
    let requestedUrl = ''
    let displayLanguage: string | null = null
    server.use(
      http.get('*/v1/visitors/nicknames/random', ({ request }) => {
        requestedUrl = request.url
        displayLanguage = request.headers.get(DISPLAY_LANGUAGE_HEADER)
        return HttpResponse.json({ nickname: '용감한펭귄' })
      }),
    )

    const nickname = await createTestQueryClient().fetchQuery(
      visitorNicknameQueryOptions('ko'),
    )

    expect(nickname).toBe('용감한펭귄')
    expect(new URL(requestedUrl).searchParams.get('lang')).toBe('ko')
    expect(displayLanguage).toBe('ko')
  })
})
