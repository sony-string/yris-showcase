import { describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { createTestQueryClient } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import {
  curationSectionItemsQueryOptions,
  fetchCurationSectionItems,
} from '@/api/curation-sections'

/**
 * 섹션별 카드 계약의 FE 소비부 — fetch 함수와 queryOptions.
 *
 * queryKey 배치가 이 파일의 주제다: "`lang`을 첫 가변 세그먼트에 고정하고 `slug`를 마지막
 * 세그먼트로 상속한다. 이래야 언어 스코프 무효화(`['curation-sections', lang]` prefix)와 섹션
 * 단위 무효화(`['curation-sections', lang, slug]`)가 **둘 다** 위치 기반 prefix 매칭으로
 * 성립한다." 두 무효화를 각각 케이스로 고정했다.
 */

describe('fetchCurationSectionItems', () => {
  // slug는 쿼리 파라미터가 아니라 **경로 세그먼트**다 — "`slug`를 경로 세그먼트로 두면 쿼리
  // 키가 곧 URL이라 섹션 단위 무효화가 실수 여지 없이 성립한다." 두 값의 위치를 함께 확인한다.
  it('slug를 경로 세그먼트로, 언어를 lang 쿼리로 보낸다', async () => {
    let requestedUrl = ''
    server.use(
      http.get('*/v1/curation-sections/:slug/items', ({ request }) => {
        requestedUrl = request.url
        return HttpResponse.json({ items: [] })
      }),
    )

    await fetchCurationSectionItems('en', 'now-trending')

    const url = new URL(requestedUrl)
    expect(url.pathname).toBe('/v1/curation-sections/now-trending/items')
    expect(url.searchParams.get('lang')).toBe('en')
  })

  // 이 엔드포인트의 인증은 "불요(공개 화면)"다. 인증을 붙이면 토큰 만료가 큐레이션 렌더 실패로
  // 번진다 — 부트스트랩과 달리 여기 응답에는 사용자 스코프 데이터가 아예 없다.
  it('로그인 상태여도 Authorization 헤더를 싣지 않는다', async () => {
    useAuthStore.getState().setAccessToken('test-access-token')
    let hasAuthorization = true
    server.use(
      http.get('*/v1/curation-sections/:slug/items', ({ request }) => {
        hasAuthorization = request.headers.has('Authorization')
        return HttpResponse.json({ items: [] })
      }),
    )

    await fetchCurationSectionItems('ko', 'now-trending')

    expect(hasAuthorization).toBe(false)
  })

  // 5xx를 삼키고 빈 배열을 돌려주면 그 섹션이 "오류"가 아니라 "빈 섹션"으로 숨겨진다 —
  // "그 섹션만 인라인 오류 + 재시도"가 성립하려면 여기서 throw해야 한다.
  it('서버 오류면 throw 한다', async () => {
    server.use(
      http.get(
        '*/v1/curation-sections/:slug/items',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await expect(
      fetchCurationSectionItems('ko', 'now-trending'),
    ).rejects.toThrow()
  })

  // 404도 실패다. 정상 흐름에선 부트스트랩이 준 slug만 부르므로 404가 나오면 계약이 어긋난
  // 상태(게시 철회 등)이고, 조용히 빈 섹션으로 흡수하면 그 어긋남이 관측되지 않는다.
  it('존재하지 않는 섹션이면 throw 한다', async () => {
    await expect(
      fetchCurationSectionItems('ko', 'no-such-slug'),
    ).rejects.toThrow()
  })

  // 네트워크 경계 Zod 파싱이 실제로 걸려 있는지 — `title`이 빠진 카드를 넣는다.
  // 파싱을 건너뛰면 카드 렌더 시점에 undefined가 터져 실패 지점이 계약에서 멀어진다.
  it('required 필드가 빠진 카드가 오면 throw 한다', async () => {
    server.use(
      http.get('*/v1/curation-sections/:slug/items', () =>
        HttpResponse.json({
          items: [
            {
              animeId: 101,
              coverAssetUrl: 'https://cdn.yris.test/covers/101.jpg',
              genreCode: null,
              totalEpisodes: null,
              recommendationReason: null,
            },
          ],
        }),
      ),
    )

    await expect(
      fetchCurationSectionItems('ko', 'now-trending'),
    ).rejects.toThrow()
  })
})

describe('curationSectionItemsQueryOptions', () => {
  // 세그먼트 순서가 계약이다 — 아래 두 무효화 케이스가 모두 이 배치에 의존한다.
  it('언어를 첫 가변 세그먼트에, slug를 마지막에 둔 queryKey를 쓴다', () => {
    expect(
      curationSectionItemsQueryOptions('ko', 'now-trending').queryKey,
    ).toStrictEqual(['curation-sections', 'ko', 'now-trending'])
  })

  // 언어 전환 시 필요한 연산 — 그 언어의 **전 섹션**을 한 번에 버린다.
  // 섹션 두 개를 적재해 "prefix가 여러 항목을 잡는다"를 확인하고, 다른 언어는 남는지도 본다.
  it('언어 스코프 무효화가 그 언어의 전 섹션만 제거한다', async () => {
    const queryClient = createTestQueryClient()
    await queryClient.ensureQueryData(
      curationSectionItemsQueryOptions('ko', 'now-trending'),
    )
    await queryClient.ensureQueryData(
      curationSectionItemsQueryOptions('ko', 'beginner-friendly'),
    )
    await queryClient.ensureQueryData(
      curationSectionItemsQueryOptions('en', 'now-trending'),
    )

    queryClient.removeQueries({ queryKey: ['curation-sections', 'ko'] })

    expect(
      queryClient.getQueryData(['curation-sections', 'ko', 'now-trending']),
    ).toBeUndefined()
    expect(
      queryClient.getQueryData([
        'curation-sections',
        'ko',
        'beginner-friendly',
      ]),
    ).toBeUndefined()
    expect(
      queryClient.getQueryData(['curation-sections', 'en', 'now-trending']),
    ).toBeDefined()
  })

  // 계약을 부트스트랩 + 섹션별 N으로 쪼갠 이유 그 자체다: "격리·재로딩·캐시의 단위가 화면에서
  // 사용자가 보는 단위(섹션)와 일치한다. 섹션 하나가 5xx여도 나머지는 살아 있고, 그 섹션만
  // 재시도한다." 다른 섹션이 함께 날아가면 한 섹션 실패가 전 섹션 재요청으로 번진다.
  it('섹션 단위 무효화가 그 섹션 하나만 제거한다', async () => {
    const queryClient = createTestQueryClient()
    await queryClient.ensureQueryData(
      curationSectionItemsQueryOptions('ko', 'now-trending'),
    )
    await queryClient.ensureQueryData(
      curationSectionItemsQueryOptions('ko', 'beginner-friendly'),
    )

    queryClient.removeQueries({
      queryKey: ['curation-sections', 'ko', 'now-trending'],
    })

    expect(
      queryClient.getQueryData(['curation-sections', 'ko', 'now-trending']),
    ).toBeUndefined()
    expect(
      queryClient.getQueryData([
        'curation-sections',
        'ko',
        'beginner-friendly',
      ]),
    ).toBeDefined()
  })
})
