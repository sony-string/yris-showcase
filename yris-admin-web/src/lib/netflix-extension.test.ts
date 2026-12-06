import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  DEFAULT_NETFLIX_EXTENSION_ID,
  NETFLIX_EXTENSION_ID,
  NetflixExtensionError,
  collectNetflixTitle,
  isAbortError,
  lookupNetflixVideos,
  probeNetflixExtension,
  resolveNetflixVideo,
  resolveTvingVideo,
  setNetflixExtensionConnect,
} from '@/lib/netflix-extension'
import { createFakePort, fakeCollectedTitle } from '@/mocks/netflix-extension'
import {
  installTestNetflixExtension,
  resetTestNetflixExtension,
} from '@/test/fake-netflix-extension'

/**
 * 확장 포트 래퍼 (SPEC-FDH-230-web §3.1 `lib/netflix-extension.ts` · §4 케이스 51b~51f의 아래층).
 *
 * 화면 통합 테스트가 같은 가짜 확장으로 흐름을 보고, 여기서는 시간(1초 확인·10초 ping)과 포트 수명을
 * 가짜 타이머로 정확히 본다.
 */

const QUERY = { id: '11111111-2222-3333-4444-555555555555', version: 1 }

afterEach(() => {
  vi.useRealTimers()
  resetTestNetflixExtension()
  delete (globalThis as { chrome?: unknown }).chrome
})

async function failureOf(promise: Promise<unknown>) {
  try {
    await promise
  } catch (error) {
    return error
  }
  throw new Error('실패하지 않았다')
}

describe('설치 확인', () => {
  it('확장 ID 기본값은 매니페스트 key가 정한 값이다', () => {
    expect(DEFAULT_NETFLIX_EXTENSION_ID).toBe(
      'nhakhfcmenccbpdephoefnneomcalcam',
    )
    expect(NETFLIX_EXTENSION_ID).toBe(DEFAULT_NETFLIX_EXTENSION_ID)
  })

  it('케이스 51b — hello에 규약 1로 답하면 준비됐고 확장 버전을 준다', async () => {
    const fake = installTestNetflixExtension()

    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'ready',
      version: '0.1.0',
    })
    expect(fake.hellos()).toBe(1)
  })

  it('케이스 51b — 런타임이 없거나 연결이 바로 끊기면 확장 없음이다', async () => {
    const fake = installTestNetflixExtension('missing')
    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'missing',
    })

    fake.setInstallation('drop')
    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'missing',
    })
    expect(fake.hellos()).toBe(0)
  })

  it('케이스 51b — 연결이 바로 끊기면 1초를 기다리지 않고 끊김 알림으로 바로 확장 없음이다', async () => {
    vi.useFakeTimers()
    const fake = installTestNetflixExtension('drop')
    let result: unknown = null
    void probeNetflixExtension().then((value) => {
      result = value
    })

    await vi.advanceTimersByTimeAsync(0)

    expect(result).toStrictEqual({ status: 'missing' })
    expect(fake.hellos()).toBe(0)
  })

  it('케이스 51b — hello에 1초 안에 답이 없으면 확장 없음이다', async () => {
    vi.useFakeTimers()
    installTestNetflixExtension('silent')
    let result: unknown = null
    void probeNetflixExtension().then((value) => {
      result = value
    })

    await vi.advanceTimersByTimeAsync(999)
    expect(result).toBeNull()
    await vi.advanceTimersByTimeAsync(1)
    expect(result).toStrictEqual({ status: 'missing' })
  })

  it('케이스 51c — 답의 규약 번호가 다르거나 모양이 다르면 업데이트 필요다', async () => {
    // 규약 4(SPEC-FDH-409-admin W22·X20) — TVING 영화를 모르는 규약 3 확장도 「업데이트 필요」다.
    const fake = installTestNetflixExtension({ protocol: 3 })
    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'outdated',
    })
    // 규약 3(SPEC-FDH-409-admin W22) — TVING을 모르는 규약 2 확장은 「업데이트 필요」다.
    fake.setInstallation({ protocol: 2 })
    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'outdated',
    })
    // 규약 5(cowatch-extension#66) — 쿠팡플레이를 모르는 규약 4 확장(TVING 영화까지)도 「업데이트 필요」다.
    fake.setInstallation({ protocol: 4 })
    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'outdated',
    })
    // 규약 6(cowatch-extension#66 계약서 §14) — 쿠팡플레이 영화를 거절하는 규약 5 확장도 「업데이트 필요」다.
    fake.setInstallation({ protocol: 5 })
    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'outdated',
    })

    // 켜짐 여부가 없는 protocol 1 확장의 답
    fake.setInstallation('missing')
    setNetflixExtensionConnect(() => {
      const { port } = createFakePort((message, portSide) => {
        if ((message as { type?: string }).type === 'hello') {
          portSide.send({ type: 'hello', protocol: 1, version: '0.1.0' })
        }
      })
      return port
    })
    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'outdated',
    })
  })

  it('케이스 51g — 답의 enabled가 false면 꺼짐이다', async () => {
    installTestNetflixExtension('disabled')
    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'disabled',
    })
  })

  it('실물 chrome.runtime.connect로 묻고, 없으면 확장 없음이며, 끊김의 lastError는 읽어 버린다', async () => {
    resetTestNetflixExtension()
    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'missing',
    })

    let lastErrorReads = 0
    let dropOnConnect = false
    const connect = vi.fn(() => {
      const { port, side } = createFakePort((message, portSide) => {
        if ((message as { type?: string }).type === 'hello') {
          portSide.send({
            type: 'hello',
            protocol: 6,
            version: '0.1.0',
            enabled: true,
          })
        }
      })
      // 실물처럼 보내기는 성공하고 끊김 알림이 뒤따른다.
      if (dropOnConnect) queueMicrotask(() => side.drop())
      return port
    })
    ;(globalThis as { chrome?: unknown }).chrome = {
      runtime: {
        connect,
        get lastError() {
          lastErrorReads += 1
          return undefined
        },
      },
    }

    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'ready',
      version: '0.1.0',
    })
    expect(connect).toHaveBeenCalledWith('nhakhfcmenccbpdephoefnneomcalcam', {
      name: 'yris-admin-netflix',
    })
    dropOnConnect = true
    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'missing',
    })
    expect(lastErrorReads).toBe(1)
  })
})

describe('작업', () => {
  it('케이스 51d — collect는 진행을 알리고 결과를 받으면 포트를 닫는다', async () => {
    const fake = installTestNetflixExtension()
    const found: number[] = []

    const title = await collectNetflixTitle(81726714, QUERY, {
      onProgress: (value) => found.push(value),
    })

    expect(title.episodes).toHaveLength(38)
    expect(found).toStrictEqual([20, 38])
    const [job] = fake.jobsOf('collect')
    expect(job.request).toStrictEqual({
      type: 'collect',
      netflixTitleId: 81726714,
      query: QUERY,
    })
    expect(job.isClosed).toBe(true)
  })

  it('케이스 51d — 작업 중 10초마다 ping을 보내고 끝나면 멈춘다', async () => {
    vi.useFakeTimers()
    const fake = installTestNetflixExtension()
    fake.hold('collect')
    const pending = collectNetflixTitle(81726714, QUERY)
    await vi.advanceTimersByTimeAsync(0)
    const [job] = fake.jobsOf('collect')

    await vi.advanceTimersByTimeAsync(25_000)
    expect(job.pings).toBe(2)
    job.replyDefault()
    await pending
    await vi.advanceTimersByTimeAsync(30_000)
    expect(job.pings).toBe(2)
  })

  it('케이스 63 — failed는 code·reason·작품 번호를 담은 확장 오류다', async () => {
    installTestNetflixExtension()

    const error = await failureOf(collectNetflixTitle(81999001, QUERY))

    expect(error).toBeInstanceOf(NetflixExtensionError)
    expect(error).toMatchObject({
      code: 'netflix-input-rejected',
      reason: 'NOT_AVAILABLE',
      netflixTitleId: 81999001,
    })
  })

  it('케이스 51e — 작업 중 확장이 포트를 끊으면 연결 끊김 오류다', async () => {
    const fake = installTestNetflixExtension()
    fake.on('collect', (job) => {
      job.send({ type: 'progress', stage: 'page', lookups: 0, found: 10 })
      job.drop()
    })

    await expect(
      failureOf(collectNetflixTitle(81726714, QUERY)),
    ).resolves.toMatchObject({ code: 'disconnected' })
  })

  it('케이스 51e — 확장이 없으면 작업은 연결 끊김 오류다', async () => {
    installTestNetflixExtension('missing')

    await expect(
      failureOf(resolveNetflixVideo(81700026)),
    ).resolves.toMatchObject({ code: 'disconnected' })
  })

  it.each([
    [
      '회차 videoId가 문자열',
      (() => {
        const title = fakeCollectedTitle(81726714) as unknown as {
          episodes: { videoId: unknown }[]
        }
        title.episodes[0].videoId = '81700001'
        return { type: 'collected', title }
      })(),
    ],
    [
      'int32 밖 ID',
      (() => {
        const title = fakeCollectedTitle(81726714)
        title.episodes[0].videoId = 2_147_483_648
        return { type: 'collected', title }
      })(),
    ],
    [
      '다른 작품을 모아 옴',
      { type: 'collected', title: fakeCollectedTitle(81726799) },
    ],
    ['요청과 다른 답', { type: 'resolved', netflixTitleId: 81726714 }],
  ])('케이스 51f — %s면 규약 어긋남 오류다', async (_label, message) => {
    const fake = installTestNetflixExtension()
    fake.on('collect', (job) => job.send(message))

    await expect(
      failureOf(collectNetflixTitle(81726714, QUERY)),
    ).resolves.toMatchObject({ code: 'contract-violation' })
  })

  it('케이스 38b — 화면이 작업을 버리면 포트를 닫고 AbortError로 끝난다', async () => {
    const fake = installTestNetflixExtension()
    fake.hold('collect')
    const controller = new AbortController()
    const pending = collectNetflixTitle(81726714, QUERY, {
      signal: controller.signal,
    })
    await vi.waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))

    controller.abort()

    expect(isAbortError(await failureOf(pending))).toBe(true)
    expect(fake.jobsOf('collect')[0].isClosed).toBe(true)
  })

  it('케이스 65 — lookup은 겹친 ID를 빼고 2,000개씩 나눠 묻는다', async () => {
    const fake = installTestNetflixExtension()
    const ids = Array.from({ length: 2_001 }, (_, index) => 81700001 + index)

    const videos = await lookupNetflixVideos([...ids, 81700001], QUERY)

    expect(videos).toHaveLength(2_001)
    expect(
      fake
        .jobsOf('lookup')
        .map((job) =>
          job.request.type === 'lookup' ? job.request.videoIds.length : 0,
        ),
    ).toStrictEqual([2_000, 1])
    expect(videos[0]).toStrictEqual({
      videoId: 81700001,
      type: 'Episode',
      title: '넷플릭스 시즌 1 1화',
      parentShowId: 81726714,
    })
    await expect(lookupNetflixVideos([], QUERY)).resolves.toStrictEqual([])
    expect(fake.jobsOf('lookup')).toHaveLength(2)
  })

  it('케이스 71 — resolve는 회차가 넘어간 작품 ID를 준다', async () => {
    installTestNetflixExtension()

    await expect(resolveNetflixVideo(81700026)).resolves.toBe(81726714)
    await expect(
      failureOf(resolveNetflixVideo(81726714)),
    ).resolves.toMatchObject({
      code: 'netflix-input-rejected',
      reason: 'NOT_EPISODE',
    })
  })

  it('X18·X20 — tving-resolve 답이 넣은 코드의 답이 아니면(영화 코드에 다른 영화·P 작품, 회차 코드에 영화) 쓰지 않는다', async () => {
    const fake = installTestNetflixExtension()
    const config = { apiKey: 'k1', fixedParams: {} }
    const answers: Record<string, unknown> = {
      M000369589: { tvingTitleId: 'M000369590', version: 'SUB' },
      M38433: { tvingTitleId: 'P001743574', version: null },
      E004200018: { tvingTitleId: 'M000369589', version: 'SUB' },
    }
    fake.on('tving-resolve', (job) => {
      const videoId =
        job.request.type === 'tving-resolve' ? job.request.videoId : ''
      job.send({
        type: 'tving-resolved',
        runtimeSec: 4334,
        openingSec: null,
        recapSec: null,
        ...(answers[videoId] as object),
      })
    })

    for (const videoId of Object.keys(answers)) {
      await expect(
        failureOf(resolveTvingVideo(videoId, config)),
      ).resolves.toMatchObject({ code: 'contract-violation' })
    }
    expect(fake.jobsOf('tving-resolve')).toHaveLength(3)
  })
})
