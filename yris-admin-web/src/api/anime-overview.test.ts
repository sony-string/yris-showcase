import { describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { cancelCommand, cancelJob, fetchJobList } from './anime-overview'

describe('fetchJobList', () => {
  it('실행 이력을 봉투에 담아 돌려준다', async () => {
    const jobs = await fetchJobList('23')

    expect(jobs.items.length).toBeGreaterThan(0)
    expect(jobs.items[0].jobId).toBe('job-23-42')
  })

  it('서버 오류면 throw 한다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/jobs',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await expect(fetchJobList('23')).rejects.toThrow()
  })

  it('봉투 없이 배열만 오는 응답이면 throw 한다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/jobs', () => HttpResponse.json([])),
    )

    await expect(fetchJobList('23')).rejects.toThrow()
  })
})

describe('cancelJob', () => {
  it('접수 스탬프를 파싱해 돌려준다', async () => {
    server.use(
      http.post('*/v1/jobs/:jobId/cancel', () =>
        HttpResponse.json({
          cancelRequestedAt: '2026-08-14T03:00:00Z',
          cancelRequestedBy: 'admin@yris.live',
        }),
      ),
    )

    const stamp = await cancelJob('job-23-42', '')

    expect(stamp).toStrictEqual({
      cancelRequestedAt: '2026-08-14T03:00:00Z',
      cancelRequestedBy: 'admin@yris.live',
    })
  })

  it('사유가 공백뿐이면 본문에 싣지 않는다', async () => {
    let body: unknown = null
    server.use(
      http.post('*/v1/jobs/:jobId/cancel', async ({ request }) => {
        body = await request.json()
        return HttpResponse.json({
          cancelRequestedAt: '2026-08-14T03:00:00Z',
          cancelRequestedBy: 'admin@yris.live',
        })
      }),
    )

    await cancelJob('job-23-42', '   ')

    expect(body).toStrictEqual({})
  })

  it('이미 종단된 잡이면 job-terminal 슬러그를 실은 오류를 던진다', async () => {
    server.use(
      http.post('*/v1/jobs/:jobId/cancel', () =>
        HttpResponse.json(
          { type: 'job-terminal', title: 'Job already terminal' },
          { status: 409 },
        ),
      ),
    )

    await expect(cancelJob('job-23-1', '')).rejects.toMatchObject({
      type: 'job-terminal',
    })
  })
})

describe('cancelCommand', () => {
  it('트림한 사유를 본문에 실어 보낸다', async () => {
    let body: unknown = null
    server.use(
      http.post('*/v1/commands/:commandId/cancel', async ({ request }) => {
        body = await request.json()
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await cancelCommand('cmd-901', '  잘못 적재함  ')

    expect(body).toStrictEqual({ reason: '잘못 적재함' })
  })

  it('이미 소화된 명령이면 command-consumed 슬러그를 실은 오류를 던진다', async () => {
    server.use(
      http.post('*/v1/commands/:commandId/cancel', () =>
        HttpResponse.json(
          { type: 'command-consumed', title: 'Command already consumed' },
          { status: 409 },
        ),
      ),
    )

    await expect(cancelCommand('cmd-901', '사유')).rejects.toMatchObject({
      type: 'command-consumed',
      status: 409,
    })
  })
})
