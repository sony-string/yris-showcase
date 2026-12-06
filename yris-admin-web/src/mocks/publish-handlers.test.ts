import { afterEach, describe, expect, it } from 'vitest'
import { BLOCK_RENDERERS } from '@/blocks/registry'
import {
  animeVisibilitySchema,
  publishAxisSchema,
  publishComparisonSchema,
  publishEpisodePageSchema,
} from '@/schemas/publish'
import type { PublishLang } from '@/schemas/publish'
import { resetPublishMocks } from './publish-handlers'
import { server } from './server'

/**
 * 목이 내주는 **모든 판 대조가 실제로 그려지는지** 본다.
 *
 * 대조 모달은 payload가 블록 view 스키마와 어긋나면 미리보기를 접고 「계약과 어긋남」 폴백으로
 * 떨어진다. 그 폴백이 목 때문에 뜨면 화면 결함이 아니라 **목이 계약을 어긴 것**인데, 블록마다
 * 모달을 열어 보기 전까지는 드러나지 않는다.
 *
 * 그래서 `BLOCK_TYPES` 전량이 아니라 **화면이 실제로 누를 수 있는 것**을 돈다 — 표에 선 행만
 * 「비교」 버튼을 갖기 때문이다. 작품·언어·경계 조합마다 그 표의 행을 그대로 따라간다.
 */

const CASES: { animeId: number; boundary: number; lang: PublishLang }[] = [
  { animeId: 21, boundary: 12, lang: 'ko' },
  { animeId: 21, boundary: 12, lang: 'en' },
  { animeId: 35, boundary: 12, lang: 'ko' },
  { animeId: 36, boundary: 200, lang: 'ko' },
]

async function getJson(path: string) {
  const response = await fetch(`http://localhost${path}`)
  expect(response.status).toBe(200)
  return response.json()
}

describe('publishHandlers 판 대조 payload', () => {
  it.each(CASES)(
    'anime $animeId · $boundary화 · $lang의 표에 선 블록이 전부 미리보기로 그려진다',
    async ({ animeId, boundary, lang }) => {
      const axis = publishAxisSchema.parse(
        await getJson(
          `/v1/anime/${animeId}/publish?boundary=${boundary}&lang=${lang}`,
        ),
      )
      expect(axis.rows.length).toBeGreaterThan(0)

      for (const row of axis.rows) {
        const comparison = publishComparisonSchema.parse(
          await getJson(
            `/v1/anime/${animeId}/publish/comparison?boundary=${boundary}&lang=${lang}&blockType=${row.blockType}`,
          ),
        )
        const schema = BLOCK_RENDERERS[row.blockType].schema

        // 좌우 두 판 모두 — 한쪽만 맞으면 대조가 반쪽만 그려진다.
        for (const [side, version] of [
          ['활성 판', comparison.active],
          ['현재 게시본', comparison.current],
        ] as const) {
          if (version === null) continue

          /*
           * **봉투를 벗기고 판다** — 화면(`BlockPreview`)이 하는 그대로다. 여기서 봉투째로
           * 파싱하면 목이 봉투를 안 씌워도 초록이라, 이 테스트가 막으려던 바로 그 어긋남을
           * 놓친다(실제로 그렇게 놓쳤다).
           */
          expect(
            version.payload,
            `${row.blockType} ${side}: payload가 {view,…} 봉투가 아니다`,
          ).toHaveProperty('view')

          const parsed = schema.safeParse(
            (version.payload as { view?: unknown }).view,
          )
          expect(
            parsed.success,
            `${row.blockType} ${side}: ${parsed.error?.message}`,
          ).toBe(true)
        }
      }
    },
  )
})

/**
 * 회차 식별자 인코딩은 **작품을 가리지 않는다**.
 *
 * 목록(`block-layout-handlers`)과 토글(`publish-handlers`)이 같은 인코딩을 써야 화면이
 * 목록에서 받은 `episodeId`를 그대로 토글에 넘길 수 있다. 한쪽만 조건부로 걸었더니 명부 밖
 * 작품에서 회차 공개가 전부 404였고, 기존 테스트가 명부 안 작품(21·36)만 써서 못 잡았다.
 */
describe('회차 식별자 인코딩', () => {
  // 21은 게시 목이 명부까지 쥔 작품, 23은 대시보드에서 들어오는 명부 밖 작품이다.
  it.each([21, 23])(
    'anime %i의 회차 목록이 준 episodeId로 공개 토글이 성립한다',
    async (animeId) => {
      const page = publishEpisodePageSchema.parse(
        await getJson(`/v1/anime/${animeId}/episodes?page=1&size=3`),
      )
      const row = page.items[0]
      expect(row.episodeId).not.toBe(row.absoluteNumber)

      const toggled = await fetch(
        `http://localhost/v1/anime/${animeId}/episodes/${row.episodeId}/visibility`,
        {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ status: 'closed' }),
        },
      )
      expect(toggled.status, `anime ${animeId} 회차 토글`).toBe(200)
    },
  )

  it('회차 예외를 반영하면 목록의 overridden이 따라 선다', async () => {
    // 회차 층 맵의 키와 목록의 조회 키가 갈리면 여기서 어긋난다.
    const page = publishEpisodePageSchema.parse(
      await getJson('/v1/anime/21/episodes?page=1&size=3'),
    )
    const { episodeId } = page.items[0]

    await fetch(
      `http://localhost/v1/anime/21/episodes/${episodeId}/block-layout/publish`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          items: [{ blockType: 'episode-summary', displayOrder: 1 }],
        }),
      },
    )

    const after = publishEpisodePageSchema.parse(
      await getJson('/v1/anime/21/episodes?page=1&size=3'),
    )
    expect(after.items[0].overridden).toBe(true)
  })
})

/**
 * 목록 강조 목은 **저장한 값을 기억한다** — 화면이 저장 뒤 재조회로 값을 다시 읽으므로, 목이
 * 고정 응답만 내면 dev에서 눌러도 선택이 제자리로 돌아온다.
 */
describe('목록 강조 목', () => {
  afterEach(() => {
    resetPublishMocks()
  })

  async function putListBadge(animeId: number, body: unknown) {
    return fetch(`http://localhost/v1/anime/${animeId}/list-badge`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    })
  }

  it('저장한 값이 공개 축 응답에 실리고 끄면 null로 실린다', async () => {
    const saved = await putListBadge(34, { listBadge: 'new' })
    expect(saved.status).toBe(200)
    expect(await saved.json()).toStrictEqual({ listBadge: 'new' })
    expect(
      animeVisibilitySchema.parse(await getJson('/v1/anime/34/visibility'))
        .listBadge,
    ).toBe('new')

    await putListBadge(34, { listBadge: null })
    const after = await getJson('/v1/anime/34/visibility')
    // 꺼져도 키는 남는다 — 키가 빠지는 것은 옛 서버의 모양이다.
    expect(after).toHaveProperty('listBadge', null)
  })

  it.each([
    { label: '키 누락', body: {} },
    { label: '어휘 밖 값', body: { listBadge: 'hot' } },
  ])('$label 이면 400 invalid-request로 거절한다', async ({ body }) => {
    const rejected = await putListBadge(34, body)
    expect(rejected.status).toBe(400)
    expect(await rejected.json()).toHaveProperty('type', 'invalid-request')
  })
})

// MSW 서버는 전역 셋업이 켠다 — 여기서는 목이 응답한다는 것만 전제한다.
void server
