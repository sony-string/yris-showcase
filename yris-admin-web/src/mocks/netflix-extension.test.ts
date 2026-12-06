import { afterEach, describe, expect, it } from 'vitest'
import {
  collectNetflixTitle,
  lookupNetflixVideos,
  probeNetflixExtension,
  resolveNetflixVideo,
  setNetflixExtensionConnect,
} from '@/lib/netflix-extension'
import {
  createFakeNetflixConnect,
  fakeNetflixReplies,
} from '@/mocks/netflix-extension'
import { extensionResponseSchema } from '@/schemas/netflix-extension'
import type { ExtensionRequest } from '@/schemas/netflix-extension'

/**
 * dev·E2E 가짜 확장 (SPEC-FDH-230-web §4 케이스 118b).
 *
 * 가짜의 답이 규약을 어기면 dev 서버와 E2E가 실물과 다른 길로 돈다 — 답 전부를 규약 스키마로 지나게
 * 하고, 포트 래퍼로 한 바퀴 돌려 본다.
 */

const QUERY = { id: '11111111-2222-3333-4444-555555555555', version: 1 }

afterEach(() => setNetflixExtensionConnect(undefined))

describe('가짜 확장의 답', () => {
  it.each<ExtensionRequest>([
    { type: 'hello' },
    { type: 'collect', netflixTitleId: 81726714, query: QUERY },
    { type: 'collect', netflixTitleId: 81653371, query: QUERY },
    { type: 'collect', netflixTitleId: 99999999, query: QUERY },
    { type: 'collect', netflixTitleId: 81700001, query: QUERY },
    { type: 'collect', netflixTitleId: 81947352, query: QUERY },
    { type: 'collect', netflixTitleId: 70106454, query: QUERY },
    {
      type: 'lookup',
      videoIds: [81700001, 81726714, 81947352, 12345],
      query: QUERY,
    },
    { type: 'resolve', videoId: 81700026 },
    { type: 'resolve', videoId: 81726714 },
    { type: 'resolve', videoId: 12345 },
  ])('케이스 118b — $type 답이 규약 스키마를 지난다', (request) => {
    const replies = fakeNetflixReplies(request)

    expect(replies.length).toBeGreaterThan(0)
    for (const reply of replies) {
      expect(extensionResponseSchema.safeParse(reply).success).toBe(true)
    }
  })

  it.each([
    [81947352, '극장판 예시'],
    [70106454, '벼랑 위의 포뇨'],
  ])(
    '케이스 118b — 영화 %d를 모으면 회차 하나인 collected다(회차 ID = 작품 ID)',
    (netflixTitleId, name) => {
      const replies = fakeNetflixReplies({
        type: 'collect',
        netflixTitleId,
        query: QUERY,
      })

      expect(replies.at(-1)).toStrictEqual({
        type: 'collected',
        title: {
          netflixTitleId,
          title: name,
          episodes: [
            {
              videoId: netflixTitleId,
              seasonName: null,
              number: 1,
              title: name,
            },
          ],
        },
      })
      expect(replies.some((reply) => reply.type === 'failed')).toBe(false)
    },
  )

  it.each([
    [81999001, 'NOT_AVAILABLE'],
    [99999999, 'NOT_FOUND'],
    [81700001, 'NOT_TITLE'],
  ])('케이스 118b — %d를 모으면 failed %s다', (netflixTitleId, reason) => {
    expect(
      fakeNetflixReplies({ type: 'collect', netflixTitleId, query: QUERY }),
    ).toStrictEqual([
      {
        type: 'failed',
        code: 'netflix-input-rejected',
        reason,
        netflixTitleId,
      },
    ])
  })

  it('케이스 118b — 포트 래퍼로 hello·collect·lookup·resolve가 한 바퀴 돈다', async () => {
    setNetflixExtensionConnect(createFakeNetflixConnect(0))

    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'ready',
      version: '0.7.0',
    })
    const title = await collectNetflixTitle(81726714, QUERY)
    expect(title.episodes).toHaveLength(38)
    expect(title.episodes[28]).toStrictEqual({
      videoId: 81700029,
      seasonName: '시즌 2',
      number: 1,
      title: '넷플릭스 시즌 2 1화',
    })
    await expect(lookupNetflixVideos([81700025], QUERY)).resolves.toStrictEqual(
      [
        {
          videoId: 81700025,
          type: 'Episode',
          title: '넷플릭스 시즌 1 25화',
          parentShowId: 81726714,
        },
      ],
    )
    await expect(resolveNetflixVideo(81736001)).resolves.toBe(81735473)
  })
})
