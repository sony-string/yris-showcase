import { describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { ApiError } from '@/lib/fetch-client'
import { jobLaunchRequestSchema } from '@/schemas/job-launch'
import {
  FACT_APPLY_REQUEST,
  REFLECTION_REQUEST,
  describeLaunchFailure,
  launchJob,
} from './job-launch'

/** 목의 기본 데이터에서 활성 잡도 결손도 없는 작품 — 발주가 성립하는 자리다. */
const LAUNCHABLE_ANIME_ID = 41

function problemResponse(type: string, status: number) {
  return HttpResponse.json({ type, title: type, status }, { status })
}

describe('launchJob', () => {
  it('빈 바디 200을 성공으로 받는다', async () => {
    await expect(
      launchJob(LAUNCHABLE_ANIME_ID, { episodeRange: { start: 6, end: 15 } }),
    ).resolves.toBeUndefined()
  })

  it('회차 범위를 생략하면 본문에 그 키를 싣지 않는다', async () => {
    let requestBody: unknown = null
    server.use(
      http.post('*/v1/anime/:animeId/jobs', async ({ request }) => {
        requestBody = await request.json()
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await launchJob(LAUNCHABLE_ANIME_ID, {})

    expect(requestBody).toStrictEqual({})
  })

  it('활성 잡 충돌이면 그 슬러그를 실은 ApiError로 throw 한다', async () => {
    server.use(
      http.post('*/v1/anime/:animeId/jobs', () =>
        problemResponse('active-job-exists', 409),
      ),
    )

    // 문면이 아니라 슬러그를 던지는 것이 공용 래퍼를 지난다는 증거다 — 문구로 옮기는 일은
    // 아래 describeLaunchFailure가 맡는다.
    await expect(launchJob(LAUNCHABLE_ANIME_ID, {})).rejects.toMatchObject({
      name: 'ApiError',
      status: 409,
      type: 'active-job-exists',
    })
  })

  it('본문 없이 부르면 요청에 바디를 싣지 않는다', async () => {
    let body: string | null = null
    server.use(
      http.post('*/v1/anime/:animeId/jobs', async ({ request }) => {
        body = await request.text()
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await launchJob('23')

    expect(body).toBe('')
  })

  it('재시도 구간을 주면 그대로 실어 보낸다', async () => {
    let body: unknown = null
    server.use(
      http.post('*/v1/anime/:animeId/jobs', async ({ request }) => {
        body = await request.json()
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await launchJob('23', { episodeRange: { start: 15, end: 20 } })

    expect(body).toStrictEqual({ episodeRange: { start: 15, end: 20 } })
  })

  it('반영 실행과 사실만 반영 본문을 그대로 실어 보낸다', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post('*/v1/anime/:animeId/jobs', async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await launchJob(12, REFLECTION_REQUEST)
    await launchJob(12, FACT_APPLY_REQUEST)

    expect(bodies).toStrictEqual([
      { jobType: 'incremental' },
      { jobType: 'fact_apply' },
    ])
  })

  it('문자열 작품 번호와 숫자 작품 번호가 같은 경로로 나간다', async () => {
    const paths: string[] = []
    server.use(
      http.post('*/v1/anime/:animeId/jobs', ({ request }) => {
        paths.push(new URL(request.url).pathname)
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await launchJob('23')
    await launchJob(23)

    expect(paths).toStrictEqual(['/v1/anime/23/jobs', '/v1/anime/23/jobs'])
  })

  it('본문 없는 5xx는 슬러그 없는 ApiError로 throw 한다', async () => {
    server.use(
      http.post(
        '*/v1/anime/:animeId/jobs',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await expect(launchJob(LAUNCHABLE_ANIME_ID, {})).rejects.toMatchObject({
      name: 'ApiError',
      status: 500,
      type: null,
    })
  })
})

describe('describeLaunchFailure', () => {
  it('카탈로그에 있는 슬러그는 그 사유 문구로 옮긴다', () => {
    expect(describeLaunchFailure(new ApiError(409, 'active-job-exists'))).toBe(
      '실행 중인 잡이 있어 발주할 수 없습니다',
    )
  })

  it('형식 거절과 원천 사실 명령 없음도 그 사유 문구로 옮긴다', () => {
    expect(describeLaunchFailure(new ApiError(400, 'invalid-request'))).toBe(
      '요청 형식이 올바르지 않아 발주하지 못했습니다',
    )
    expect(
      describeLaunchFailure(new ApiError(409, 'no-pending-fact-commands')),
    ).toBe(
      '반영할 원천 사실 명령이 없습니다 — 이미 소화·취소됐거나 성공한 실행이 아직 없습니다',
    )
  })

  it('모르는 슬러그는 일반 실패 문구로 떨어진다', () => {
    expect(describeLaunchFailure(new ApiError(400, 'teapot'))).toBe(
      '발주에 실패했습니다 — 입력을 확인하고 잠시 후 다시 시도하세요',
    )
  })

  it('슬러그를 못 읽은 실패도 일반 실패 문구로 떨어진다', () => {
    expect(describeLaunchFailure(new ApiError(500, null))).toBe(
      '발주에 실패했습니다 — 입력을 확인하고 잠시 후 다시 시도하세요',
    )
    // 래퍼 밖에서 온 오류(네트워크 장애 등)도 같은 자리로 온다.
    expect(describeLaunchFailure(new Error('boom'))).toBe(
      '발주에 실패했습니다 — 입력을 확인하고 잠시 후 다시 시도하세요',
    )
  })
})

describe('jobLaunchRequestSchema', () => {
  it('사실만 반영 본문은 유형 하나만 받는다', () => {
    expect(
      jobLaunchRequestSchema.parse({ jobType: 'fact_apply' }),
    ).toStrictEqual({ jobType: 'fact_apply' })
  })

  it('사실만 반영에 회차 범위가 붙으면 거절한다', () => {
    expect(
      jobLaunchRequestSchema.safeParse({
        jobType: 'fact_apply',
        episodeRange: { start: 1, end: 3 },
      }).success,
    ).toBe(false)
  })

  it('일반 발주는 유형 없이 회차 범위와 명령 범위를 받는다', () => {
    expect(
      jobLaunchRequestSchema.parse({
        episodeRange: { start: 6, end: 15 },
        commandScope: ['cmd-1'],
      }),
    ).toStrictEqual({
      episodeRange: { start: 6, end: 15 },
      commandScope: ['cmd-1'],
    })
  })
})
