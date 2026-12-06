import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { focusManager } from '@tanstack/react-query'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  cowatchTitleMockResponse,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { fakeCollectedTitle } from '@/mocks/netflix-extension'
import {
  installTestNetflixExtension,
  resetTestNetflixExtension,
} from '@/test/fake-netflix-extension'
import type {
  FakeInstallation,
  TestNetflixExtension,
} from '@/test/fake-netflix-extension'
import {
  detachAllNetflix,
  problem,
  recordCowatchRequests,
  renderTitle,
  rowByNumber,
  stepLink,
} from './-cowatch-titles/test-support'

/**
 * ② 넷플릭스 링크 (SPEC-FDH-230-web §4 케이스 51~79 중 ②).
 *
 * 넷플릭스는 관리자 크롬의 어드민 확장이 읽는다 — 여기서는 테스트용 가짜 확장을 꽂고, 확장 작업 수
 * (가짜가 받은 요청)와 서버 요청 수를 케이스로 단언한다(NFR-1). 테스트 클라이언트가 `retry: false`다.
 */

const recorder = recordCowatchRequests()
let fake: TestNetflixExtension

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  fake = installTestNetflixExtension()
})

afterEach(() => {
  vi.useRealTimers()
  resetTestNetflixExtension()
})

const FRIEREN = '장송의 프리렌'
const TENSEI = '전생 귀족, 감정 스킬로 성공하다'
const QUERY = { id: '11111111-2222-3333-4444-555555555555', version: 1 }
const VERSION = '0.1.0'
const NOT_AVAILABLE =
  '관리자 브라우저에서 넷플릭스가 제공하지 않는 작품이다(제공 안 됨)'

function table() {
  return screen.getByRole('table', { name: '넷플릭스 회차 표' })
}

async function renderStep2(id = 12, heading = FRIEREN) {
  const rendered = await renderTitle(`/cowatch/titles/${id}?step=2`, heading)
  return { ...rendered, user: userEvent.setup() }
}

async function loadAddress(
  user: ReturnType<typeof userEvent.setup>,
  input: string,
) {
  await user.type(screen.getByLabelText('넷플릭스 주소나 ID'), input)
  await user.click(screen.getByRole('button', { name: '주소로 불러오기' }))
}

/** 확장 확인이 끝나 넷플릭스 버튼이 켜질 때까지. */
async function waitForReady() {
  await waitFor(() =>
    expect(
      screen.getByRole('button', { name: '주소로 불러오기' }),
    ).toBeEnabled(),
  )
}

function collectedIds() {
  return fake
    .jobsOf('collect')
    .map((job) =>
      job.request.type === 'collect' ? job.request.netflixTitleId : 0,
    )
}

function lookupIds() {
  return fake
    .jobsOf('lookup')
    .map((job) => (job.request.type === 'lookup' ? job.request.videoIds : []))
}

/** 짝이 없는 작품처럼 — 주소칸으로만 불러온다. */
function noPairs() {
  server.use(
    http.get('*/v1/cowatch-titles/:id/netflix-candidates', () =>
      HttpResponse.json({ netflixTitleIds: [], wikidataStatus: 'OK' }),
    ),
  )
}

describe('확장 설치 확인', () => {
  it.each<[string, FakeInstallation]>([
    ['chrome.runtime 없음', 'missing'],
    ['연결이 바로 끊김', 'drop'],
    ['hello 1초 무응답', 'silent'],
  ])(
    '케이스 51b — %s이면 설치 안내와 다시 확인을 보이고 넷플릭스 버튼을 끄며, 설치 뒤 다시 확인하면 그때 한 번 모은다',
    async (_label, installation) => {
      fake.setInstallation(installation)
      detachAllNetflix(12)
      const { user } = await renderStep2()

      expect(
        await screen.findByText(
          '넷플릭스·TVING·쿠팡플레이를 읽으려면 어드민 확장이 필요해요',
          {},
          { timeout: 3_000 },
        ),
      ).toBeInTheDocument()
      expect(
        screen.getByText(/개발자 모드를 켜고, yris-admin-extension에서/),
      ).toBeInTheDocument()
      expect(screen.getByText('npm run build')).toBeInTheDocument()
      expect(
        await screen.findByRole('button', {
          name: '넷플릭스 81726714 불러오기',
        }),
      ).toBeDisabled()
      expect(
        screen.getByRole('button', { name: '주소로 불러오기' }),
      ).toBeDisabled()
      expect(recorder.to('/netflix-candidates')).toHaveLength(1)
      expect(fake.jobsOf('collect')).toHaveLength(0)

      fake.setInstallation('ready')
      await user.click(screen.getByRole('button', { name: '다시 확인' }))

      expect(
        await screen.findByRole('region', { name: '미리 모은 결과' }),
      ).toBeInTheDocument()
      expect(
        screen.queryByText(
          '넷플릭스·TVING·쿠팡플레이를 읽으려면 어드민 확장이 필요해요',
        ),
      ).not.toBeInTheDocument()
      expect(
        screen.getByRole('button', { name: '넷플릭스 81726714 불러오기' }),
      ).toBeEnabled()
      expect(collectedIds()).toStrictEqual([81726714])
    },
  )

  it('케이스 51c — 규약 번호가 다르면 다시 로드하라고 하고 넷플릭스 버튼을 끄며 모으지 않는다', async () => {
    // 규약 3(SPEC-FDH-409-admin W22) — 규약 2 확장은 넷플릭스 수집도 「업데이트 필요」다(§8).
    fake.setInstallation({ protocol: 2 })
    detachAllNetflix(12)
    await renderStep2()

    expect(
      await screen.findByText('어드민 확장을 새 버전으로 다시 로드해 주세요'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '주소로 불러오기' }),
    ).toBeDisabled()
    expect(
      await screen.findByRole('button', {
        name: '넷플릭스 81726714 불러오기',
      }),
    ).toBeDisabled()
    expect(fake.jobsOf('collect')).toHaveLength(0)
  })

  it('케이스 51g — 팝업에서 꺼져 있으면 꺼짐 안내와 다시 확인을 보이고 넷플릭스 버튼을 끄며, 켠 뒤 다시 확인하면 그때 한 번 모은다', async () => {
    fake.setInstallation('disabled')
    detachAllNetflix(12)
    const { user } = await renderStep2()

    expect(
      await screen.findByText('확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요'),
    ).toBeInTheDocument()
    expect(screen.queryByText(/개발자 모드를 켜고/)).not.toBeInTheDocument()
    expect(
      await screen.findByRole('button', {
        name: '넷플릭스 81726714 불러오기',
      }),
    ).toBeDisabled()
    expect(
      screen.getByRole('button', { name: '주소로 불러오기' }),
    ).toBeDisabled()
    expect(recorder.to('/netflix-candidates')).toHaveLength(1)
    expect(fake.jobsOf('collect')).toHaveLength(0)

    fake.setInstallation('ready')
    await user.click(screen.getByRole('button', { name: '다시 확인' }))

    expect(
      await screen.findByRole('region', { name: '미리 모은 결과' }),
    ).toBeInTheDocument()
    expect(
      screen.queryByText('확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요'),
    ).not.toBeInTheDocument()
    expect(collectedIds()).toStrictEqual([81726714])
  })

  it('케이스 51g — 붙은 작품이 있고 꺼져 있으면 제목 칸은 확장이 꺼져 있다고 하고 lookup은 없다', async () => {
    fake.setInstallation('disabled')
    await renderStep2()

    await screen.findByText('확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요')
    expect(
      within(rowByNumber(table(), 1)).getByText('확장이 꺼져 있어요'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('lookup')).toHaveLength(0)
    expect(
      screen.getByRole('button', { name: '넷플릭스 다시 수집' }),
    ).toBeDisabled()
  })

  it('케이스 65b — 붙은 작품이 있고 확장이 없으면 제목 칸은 확장이 필요하다고 하고 다시 수집·확인하고 넣기는 꺼지며 떼기 둘은 켜져 있다', async () => {
    fake.setInstallation('missing')
    const { user } = await renderStep2()

    await screen.findByText(
      '넷플릭스·TVING·쿠팡플레이를 읽으려면 어드민 확장이 필요해요',
    )
    expect(
      within(rowByNumber(table(), 1)).getByText('확장이 필요해요'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('lookup')).toHaveLength(0)
    expect(
      screen.getByRole('button', { name: '넷플릭스 다시 수집' }),
    ).toBeDisabled()
    expect(screen.getByRole('button', { name: '1화 링크 떼기' })).toBeEnabled()
    expect(
      screen.getByRole('button', { name: '넷플릭스 81726714 떼기' }),
    ).toBeEnabled()
    await user.click(screen.getByRole('button', { name: '2페이지' }))
    expect(
      screen.getByRole('button', { name: '26화 확인하고 넣기' }),
    ).toBeDisabled()
  })
})

describe('찾기와 미리 모으기', () => {
  it('케이스 51 — 붙은 작품이 없고 짝이 하나면 들어서자마자 확장이 한 번 모아 올리고 결과를 보인다', async () => {
    detachAllNetflix(12)
    await renderStep2()

    const card = await screen.findByRole('region', { name: '미리 모은 결과' })
    expect(fake.jobsOf('collect').map((job) => job.request)).toStrictEqual([
      { type: 'collect', netflixTitleId: 81726714, query: QUERY },
    ])
    expect(recorder.to('/netflix-previews', 'POST')).toHaveLength(1)
    expect(recorder.to('/netflix-previews', 'POST')[0].body).toStrictEqual({
      collected: fakeCollectedTitle(81726714),
      extensionVersion: VERSION,
    })
    expect(
      within(card).getByText('넷플릭스 38화 → 빈 회차 38개'),
    ).toBeInTheDocument()
    expect(within(card).getByText('시즌 1 28화')).toBeInTheDocument()
    expect(within(card).getByText('시즌 2 10화')).toBeInTheDocument()
    expect(
      within(card).getByText('TMDB 「장송의 프리렌」 = 제목 같음'),
    ).toBeInTheDocument()
  })

  it('케이스 51d — 모으는 동안 확장 진행을 회차 수로 보이고 10초마다 ping을 보내며 결과를 받으면 포트를 닫는다', async () => {
    detachAllNetflix(12)
    noPairs()
    await renderStep2()
    await waitForReady()
    fake.hold('collect')
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })

    await loadAddress(user, '81726714')
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))
    const [job] = fake.jobsOf('collect')
    expect(
      await screen.findByText('넷플릭스에서 모으는 중 · 회차 0개'),
    ).toBeInTheDocument()
    await act(() => vi.advanceTimersByTimeAsync(10_000))
    act(() =>
      job.send({ type: 'progress', stage: 'page', lookups: 0, found: 10 }),
    )
    expect(
      await screen.findByText('넷플릭스에서 모으는 중 · 회차 10개'),
    ).toBeInTheDocument()
    await act(() => vi.advanceTimersByTimeAsync(15_000))
    act(() =>
      job.send({ type: 'progress', stage: 'probe', lookups: 1, found: 38 }),
    )
    expect(
      await screen.findByText('넷플릭스에서 모으는 중 · 회차 38개'),
    ).toBeInTheDocument()
    expect(job.pings).toBe(2)

    act(() => job.replyDefault())

    expect(
      await screen.findByRole('region', { name: '미리 모은 결과' }),
    ).toBeInTheDocument()
    expect(job.isClosed).toBe(true)
  })

  it('케이스 52 — 끼우면 미리 모은 collected와 WIKIDATA를 올리고 확장은 다시 모으지 않으며 38행이 자동으로 차고 제목 조회는 없다', async () => {
    detachAllNetflix(12)
    const { user } = await renderStep2()
    await screen.findByRole('region', { name: '미리 모은 결과' })

    await user.click(screen.getByRole('button', { name: '빈 회차에 끼우기' }))

    expect(await screen.findByText(/^새로 끼움 38 · /)).toBeInTheDocument()
    expect(recorder.to('/netflix-titles', 'POST')[0].body).toStrictEqual({
      collected: fakeCollectedTitle(81726714),
      foundBy: 'WIKIDATA',
      extensionVersion: VERSION,
    })
    expect(fake.jobsOf('collect')).toHaveLength(1)
    expect(screen.getByText('자동 38')).toBeInTheDocument()
    expect(fake.jobsOf('lookup')).toHaveLength(0)
    // 끼운 응답의 제목이 새 제목 키에 먼저 앉아 표에 바로 보인다.
    expect(
      within(rowByNumber(table(), 1)).getByText('넷플릭스 시즌 1 1화'),
    ).toBeInTheDocument()
  })

  it('케이스 53 — 짝이 둘이면 자동으로 모으지 않고 짝마다 불러오기·새 탭 링크를 두며 불러와 끼우면 WIKIDATA다', async () => {
    detachAllNetflix(12)
    server.use(
      http.get('*/v1/cowatch-titles/:id/netflix-candidates', () =>
        HttpResponse.json({
          netflixTitleIds: [81726714, 81726799],
          wikidataStatus: 'OK',
        }),
      ),
    )
    const { user } = await renderStep2()
    const pairs = await screen.findByRole('list', { name: 'Wikidata 짝' })
    await waitForReady()

    expect(fake.jobsOf('collect')).toHaveLength(0)
    expect(
      within(pairs).getAllByRole('button', { name: /불러오기$/ }),
    ).toHaveLength(2)
    const link = within(pairs).getByRole('link', {
      name: '넷플릭스 81726714 새 탭으로 열기',
    })
    expect(link).toHaveAttribute(
      'href',
      'https://www.netflix.com/title/81726714',
    )
    expect(link).toHaveAttribute('rel', 'noopener noreferrer')

    await user.click(
      within(pairs).getByRole('button', { name: '넷플릭스 81726714 불러오기' }),
    )
    await screen.findByRole('region', { name: '미리 모은 결과' })
    await user.click(screen.getByRole('button', { name: '빈 회차에 끼우기' }))

    await waitFor(() =>
      expect(recorder.to('/netflix-titles', 'POST')).toHaveLength(1),
    )
    expect(recorder.to('/netflix-titles', 'POST')[0].body).toMatchObject({
      foundBy: 'WIKIDATA',
    })
  })

  it('케이스 54 — 짝이 없으면 사유와 주소칸을 보이고 주소로 불러와 끼우면 24 / 24 · MANUAL이다', async () => {
    detachAllNetflix(14)
    const { user } = await renderStep2(14, TENSEI)

    expect(
      await screen.findByText('Wikidata에 이 작품의 넷플릭스 ID가 없다'),
    ).toBeInTheDocument()
    await waitForReady()
    await loadAddress(user, '81769856')
    await screen.findByRole('region', { name: '미리 모은 결과' })
    await user.click(screen.getByRole('button', { name: '빈 회차에 끼우기' }))

    expect(await screen.findByText('자동 24')).toBeInTheDocument()
    expect(screen.getByText('빔 0')).toBeInTheDocument()
    expect(collectedIds()).toStrictEqual([81769856])
    expect(recorder.to('/netflix-titles', 'POST')[0].body).toMatchObject({
      foundBy: 'MANUAL',
    })
  })

  it('케이스 55 — Wikidata가 실패하면 응답하지 않는다는 사유와 주소칸을 보인다', async () => {
    detachAllNetflix(12)
    server.use(
      http.get('*/v1/cowatch-titles/:id/netflix-candidates', () =>
        HttpResponse.json({ netflixTitleIds: [], wikidataStatus: 'FAILED' }),
      ),
    )
    await renderStep2()

    expect(
      await screen.findByText('Wikidata가 응답하지 않는다'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('넷플릭스 주소나 ID')).toBeInTheDocument()
  })

  it('케이스 56 — 짝과 같은 번호라도 주소칸으로 불러와 끼우면 MANUAL이다', async () => {
    detachAllNetflix(12)
    const { user } = await renderStep2()
    await screen.findByRole('region', { name: '미리 모은 결과' })

    await loadAddress(user, 'https://www.netflix.com/title/81726714')
    await waitFor(() =>
      expect(recorder.to('/netflix-previews', 'POST')).toHaveLength(2),
    )
    await user.click(
      await screen.findByRole('button', { name: '빈 회차에 끼우기' }),
    )

    await waitFor(() =>
      expect(recorder.to('/netflix-titles', 'POST')).toHaveLength(1),
    )
    expect(collectedIds()).toStrictEqual([81726714, 81726714])
    expect(recorder.to('/netflix-titles', 'POST')[0].body).toMatchObject({
      foundBy: 'MANUAL',
    })
  })

  it('케이스 57 — 제목이 다르면 경고를 보이고 끼우기는 켜져 있다', async () => {
    detachAllNetflix(14)
    const { user } = await renderStep2(14, TENSEI)
    await screen.findByText('Wikidata에 이 작품의 넷플릭스 ID가 없다')
    await waitForReady()

    await loadAddress(user, '81275353')

    expect(
      await within(
        await screen.findByRole('region', { name: '미리 모은 결과' }),
      ).findByText('≠ 제목 다름 — 같은 작품인지 본다'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '빈 회차에 끼우기' }),
    ).toBeEnabled()
  })

  it('케이스 58 — 시즌별 화수 칩과 빈 회차 수를 보인다(리틀 위치 시즌 1 25화)', async () => {
    detachAllNetflix(9)
    await renderStep2(9, '리틀 위치 아카데미아')

    const card = await screen.findByRole('region', { name: '미리 모은 결과' })
    expect(within(card).getByText('시즌 1 25화')).toBeInTheDocument()
    expect(
      within(card).getByText('넷플릭스 25화 → 빈 회차 25개'),
    ).toBeInTheDocument()
  })

  it('케이스 61 — 남는 넷플릭스 회차가 있으면 경고한다', async () => {
    detachAllNetflix(12)
    server.use(
      http.post('*/v1/cowatch-titles/:id/netflix-previews', () =>
        HttpResponse.json({
          netflixTitleId: 81726714,
          netflixTitle: '장송의 프리렌',
          titleMismatch: false,
          episodes: [],
          emptyEpisodeCount: 38,
          leftoverCount: 2,
          inUseSkipped: 0,
        }),
      ),
    )
    await renderStep2()

    expect(
      await within(
        await screen.findByRole('region', { name: '미리 모은 결과' }),
      ).findByText('넷플릭스 회차 2개가 남는다. TMDB 작품이 맞는지 본다'),
    ).toBeInTheDocument()
  })

  it('케이스 61 — 끼운 뒤 빈 행이 남으면 빔 칩과 당김 안내다(기본 픽스처 25·26화)', async () => {
    await renderStep2()

    expect(screen.getByText('빔 2')).toBeInTheDocument()
    expect(
      screen.getByText(/빈 회차가 있으면 뒤 링크가 앞으로 당겨졌을 수 있다/),
    ).toBeInTheDocument()
  })

  it('케이스 62 — 다른 같이보기 작품이 쓰는 회차 수를 미리 모으기와 요약에 보인다', async () => {
    detachAllNetflix(12)
    server.use(
      http.post('*/v1/cowatch-titles/:id/netflix-previews', () =>
        HttpResponse.json({
          netflixTitleId: 81726714,
          netflixTitle: '장송의 프리렌',
          titleMismatch: false,
          episodes: [],
          emptyEpisodeCount: 38,
          leftoverCount: 0,
          inUseSkipped: 3,
        }),
      ),
      http.post('*/v1/cowatch-titles/:id/netflix-titles', () =>
        HttpResponse.json({
          result: cowatchTitleMockResponse(12),
          summary: {
            linked: 35,
            gone: [],
            returned: [],
            leftover: 0,
            inUseSkipped: 3,
          },
          netflixEpisodeTitles: [],
        }),
      ),
    )
    const { user } = await renderStep2()

    expect(
      await screen.findByText('다른 같이보기 작품이 쓰는 회차 3개는 건너뛴다'),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '빈 회차에 끼우기' }))
    expect(
      await screen.findByText(/다른 같이보기 작품이 쓰는 회차 3개 건너뜀$/),
    ).toBeInTheDocument()
  })

  it.each([
    ['81947352', '영화라 붙이지 않는다'],
    ['99999999', '넷플릭스에 없는 ID다'],
    ['81999001', NOT_AVAILABLE],
    ['81700001', '작품 주소가 아니다(회차·시즌 번호)'],
  ])(
    '케이스 63 — 확장이 「%s」를 거부하면 사유를 보이고 서버에 올리지 않는다',
    async (input, message) => {
      detachAllNetflix(14)
      const { user } = await renderStep2(14, TENSEI)
      await screen.findByText('Wikidata에 이 작품의 넷플릭스 ID가 없다')
      await waitForReady()

      await loadAddress(user, input)

      expect(await screen.findByText(message)).toBeInTheDocument()
      expect(collectedIds()).toStrictEqual([Number(input)])
      expect(recorder.to('/netflix-previews', 'POST')).toHaveLength(0)
      expect(
        screen.queryByRole('region', { name: '미리 모은 결과' }),
      ).not.toBeInTheDocument()
    },
  )

  it.each([
    ['netflix-unavailable', '넷플릭스에 연결하지 못했다(차단·네트워크)'],
    [
      'netflix-changed',
      '넷플릭스 페이지 구조가 바뀌었거나 조회 번호가 만료됐다',
    ],
    ['collect-timeout', '제한 시간 안에 끝내지 못해 저장하지 않았다'],
    ['invalid-request', '확장이 요청을 거절했다'],
  ])(
    '케이스 63 — 확장이 failed %s면 그 문구이고 서버에 올리지 않는다',
    async (code, message) => {
      detachAllNetflix(14)
      fake.on('collect', (job) => job.send({ type: 'failed', code }))
      const { user } = await renderStep2(14, TENSEI)
      await screen.findByText('Wikidata에 이 작품의 넷플릭스 ID가 없다')
      await waitForReady()

      await loadAddress(user, '81769856')

      expect(await screen.findByText(message)).toBeInTheDocument()
      expect(recorder.to('/netflix-previews', 'POST')).toHaveLength(0)
    },
  )

  it('케이스 63 — 주소칸 abc는 확장·서버를 부르지 않고 형식 문구다', async () => {
    detachAllNetflix(14)
    const { user } = await renderStep2(14, TENSEI)
    await screen.findByText('Wikidata에 이 작품의 넷플릭스 ID가 없다')
    await waitForReady()

    await loadAddress(user, 'abc')

    expect(
      await screen.findByText('넷플릭스 주소나 ID 형식이 아니다'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('collect')).toHaveLength(0)
    expect(recorder.to('/netflix-previews', 'POST')).toHaveLength(0)
  })

  it('케이스 63 — 미리 모으기가 400 invalid-request면 요청 형식 문구다', async () => {
    detachAllNetflix(14)
    server.use(
      http.post('*/v1/cowatch-titles/:id/netflix-previews', () =>
        problem(400, 'invalid-request'),
      ),
    )
    const { user } = await renderStep2(14, TENSEI)
    await screen.findByText('Wikidata에 이 작품의 넷플릭스 ID가 없다')
    await waitForReady()

    await loadAddress(user, '81769856')

    expect(
      await screen.findByText('요청 형식이 맞지 않는다'),
    ).toBeInTheDocument()
  })

  it('케이스 64 — 이미 붙은 작품이면 문구를 보이고 붙은 작품 줄은 그대로다', async () => {
    const { user } = await renderStep2()
    await waitForReady()

    await loadAddress(user, '81726714')

    expect(
      await screen.findByText('이미 붙은 넷플릭스 작품이다'),
    ).toBeInTheDocument()
    expect(
      within(
        screen.getByRole('list', { name: '붙은 넷플릭스 작품' }),
      ).getAllByRole('listitem'),
    ).toHaveLength(1)
  })

  it('케이스 51e — 미리 모으는 중 확장 포트가 끊기면 연결 끊김 문구이고 서버에 올리지 않는다', async () => {
    detachAllNetflix(12)
    fake.on('collect', (job) => {
      job.send({ type: 'progress', stage: 'page', lookups: 0, found: 10 })
      job.drop()
    })
    await renderStep2()

    expect(
      await screen.findByText('확장과 연결이 끊겼다. 다시 시도해 주세요'),
    ).toBeInTheDocument()
    expect(recorder.to('/netflix-previews', 'POST')).toHaveLength(0)
  })

  it('케이스 51h — 미리 모으는 중 팝업에서 끄면 꺼짐 문구·꺼짐 안내이고 서버에 올리지 않는다', async () => {
    detachAllNetflix(12)
    fake.on('collect', (job) => {
      job.send({ type: 'progress', stage: 'page', lookups: 0, found: 10 })
      job.send({
        type: 'failed',
        code: 'extension-disabled',
        netflixTitleId: 81726714,
      })
    })
    await renderStep2()

    expect(
      await screen.findAllByText(
        '확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요',
      ),
    ).toHaveLength(2)
    expect(
      screen.getByRole('button', { name: '주소로 불러오기' }),
    ).toBeDisabled()
    expect(recorder.to('/netflix-previews', 'POST')).toHaveLength(0)
  })

  it.each([
    ['videoId가 문자열', '81700001'],
    ['int32 밖 ID', 2_147_483_648],
  ])(
    '케이스 51f — 모은 결과의 %s면 서버에 올리지 않고 결과를 확인하지 못했다고 한다',
    async (_label, videoId) => {
      detachAllNetflix(12)
      fake.on('collect', (job) => {
        const title = fakeCollectedTitle(81726714)
        job.send({
          type: 'collected',
          title: {
            ...title,
            episodes: [{ ...title.episodes[0], videoId }],
          },
        })
      })
      await renderStep2()
      const titleReads = recorder.to('/v1/cowatch-titles/12').length

      expect(
        await screen.findByText('결과를 확인하지 못했다'),
      ).toBeInTheDocument()
      expect(recorder.to('/netflix-previews', 'POST')).toHaveLength(0)
      expect(recorder.to('/v1/cowatch-titles/12')).toHaveLength(titleReads)
      expect(
        screen.queryByRole('region', { name: '미리 모은 결과' }),
      ).not.toBeInTheDocument()
    },
  )
})

describe('둘째 작품과 제목', () => {
  function frierenFirstSeasonOnly() {
    // 1기(28화)만 붙은 프리렌 — 29~38화가 빈 칸이다.
    patchCowatchTitleMock(12, (title) => {
      for (const episode of title.episodes) {
        if (episode.cumulativeNumber <= 28) {
          episode.netflixVideoId = 81700000 + episode.cumulativeNumber
          episode.netflixTitleId = 81726714
          episode.linkSource = 'AUTO'
          episode.goneVideoId = null
        } else {
          episode.netflixVideoId = null
          episode.netflixTitleId = null
          episode.linkSource = null
          episode.goneVideoId = null
        }
      }
    })
  }

  it('케이스 59 — 붙은 작품이 있을 때 주소로 둘째 작품을 모아 끼우면 남은 빈 회차에 이어 끼우고 붙은 작품 줄이 둘이다', async () => {
    frierenFirstSeasonOnly()
    const { user } = await renderStep2()
    await waitForReady()

    await loadAddress(user, '81726799')
    await screen.findByRole('region', { name: '미리 모은 결과' })
    await user.click(screen.getByRole('button', { name: '빈 회차에 끼우기' }))

    await waitFor(() =>
      expect(
        within(
          screen.getByRole('list', { name: '붙은 넷플릭스 작품' }),
        ).getAllByRole('listitem'),
      ).toHaveLength(2),
    )
    expect(collectedIds()).toStrictEqual([81726799])
    expect(screen.getByText('자동 38')).toBeInTheDocument()
  })

  it('케이스 38c — 미리 모으는 중 다른 쓰기가 미리 모으기를 치우면 그 확장 작업도 끊어 늦은 답을 올리지 않고 다음 진행에 섞이지 않는다', async () => {
    const { user } = await renderStep2()
    await within(rowByNumber(table(), 1)).findByText('넷플릭스 시즌 1 1화')
    await waitForReady()
    fake.hold('collect')

    await loadAddress(user, '81726799')
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))
    const [abandoned] = fake.jobsOf('collect')
    // 미리 모으기는 쓰기 키 밖이라 그동안 행 「떼기」는 켜져 있다 — 쓰기가 시작되면 미리 모으기를 치운다.
    await user.click(screen.getByRole('button', { name: '1화 링크 떼기' }))
    expect(
      await screen.findByLabelText('1화 넷플릭스 주소'),
    ).toBeInTheDocument()

    expect(abandoned.isClosed).toBe(true)

    const address = screen.getByLabelText('넷플릭스 주소나 ID')
    await user.clear(address)
    await loadAddress(user, '81735473')
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(2))
    const [, current] = fake.jobsOf('collect')
    act(() => {
      abandoned.send({ type: 'progress', stage: 'page', lookups: 0, found: 10 })
      current.send({ type: 'progress', stage: 'page', lookups: 0, found: 24 })
      abandoned.replyDefault()
    })
    expect(
      await screen.findByText('넷플릭스에서 모으는 중 · 회차 24개'),
    ).toBeInTheDocument()

    act(() => current.replyDefault())

    expect(
      await screen.findByRole('region', { name: '미리 모은 결과' }),
    ).toBeInTheDocument()
    expect(
      recorder
        .to('/netflix-previews', 'POST')
        .map(
          (request) =>
            (request.body as { collected: { netflixTitleId: number } })
              .collected.netflixTitleId,
        ),
    ).toStrictEqual([81735473])
  })

  it('케이스 60 — 둘째 작품을 끼워도 첫 작품 제목은 그대로이고 둘째 작품 줄 제목이 채워지며 제목 조회는 다시 없다', async () => {
    frierenFirstSeasonOnly()
    const { user } = await renderStep2()
    await within(rowByNumber(table(), 1)).findByText('넷플릭스 시즌 1 1화')
    expect(fake.jobsOf('lookup')).toHaveLength(1)

    await loadAddress(user, '81726799')
    await screen.findByRole('region', { name: '미리 모은 결과' })
    await user.click(screen.getByRole('button', { name: '빈 회차에 끼우기' }))
    await screen.findByText(/^새로 끼움 10 · /)

    expect(
      within(rowByNumber(table(), 1)).getByText('넷플릭스 시즌 1 1화'),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '2페이지' }))
    // 둘째 작품(2기)의 1화가 통산 29화 자리에 들어왔다.
    expect(
      within(rowByNumber(table(), 29)).getByText('넷플릭스 시즌 1 1화'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('lookup')).toHaveLength(1)
  })

  it('케이스 65 — 붙은 작품이 있으면 ② 진입에 링크 ID로 확장 lookup 한 번·짝 조회 없이 행마다 두 제목을 보인다', async () => {
    patchCowatchTitleMock(12, (title) => {
      title.netflixTitles[0].leftoverVideoIds = [81799901]
    })
    await renderStep2()

    const row = rowByNumber(table(), 1)
    expect(
      await within(row).findByText('넷플릭스 시즌 1 1화'),
    ).toBeInTheDocument()
    expect(within(row).getByText('S1E1')).toBeInTheDocument()
    expect(within(row).getByText('장송의 프리렌 1화')).toBeInTheDocument()
    const linked = cowatchTitleMockResponse(12).episodes.flatMap((episode) =>
      episode.netflixVideoId === null ? [] : [episode.netflixVideoId],
    )
    expect(lookupIds()).toStrictEqual([[...linked, 81799901]])
    expect(fake.jobsOf('lookup')[0].request).toMatchObject({ query: QUERY })
    expect(recorder.to('/netflix-candidates')).toHaveLength(0)
  })

  it.each([
    [
      'failed netflix-unavailable',
      (job: { send: (message: unknown) => void }) =>
        job.send({ type: 'failed', code: 'netflix-unavailable' }),
    ],
    ['연결 끊김', (job: { drop: () => void }) => job.drop()],
  ])(
    '케이스 66 — lookup이 %s면 제목 칸만 실패로 두고 다시 시도를 주며 자동 재시도는 없다',
    async (_label, respond) => {
      fake.on('lookup', (job) => respond(job))
      await renderStep2()

      expect(
        (await screen.findAllByText('제목을 받지 못했다')).length,
      ).toBeGreaterThan(0)
      expect(
        screen.getByRole('button', { name: '넷플릭스 제목 다시 시도' }),
      ).toBeInTheDocument()
      expect(within(table()).getAllByRole('row')).toHaveLength(21)
      expect(fake.jobsOf('lookup')).toHaveLength(1)
    },
  )

  it('케이스 67 — ②에서 창 포커스나 ①↔② 이동으로 확장 확인·제목·미리 모으기가 더 나가지 않는다', async () => {
    const { user } = await renderStep2()
    await within(rowByNumber(table(), 1)).findByText('넷플릭스 시즌 1 1화')

    act(() => {
      focusManager.setFocused(false)
      focusManager.setFocused(true)
    })
    await user.click(stepLink(/① TMDB 회차/))
    await screen.findByRole('region', { name: '① TMDB 회차' })
    await user.click(stepLink(/② 넷플릭스 링크/))
    await within(rowByNumber(table(), 1)).findByText('넷플릭스 시즌 1 1화')

    expect(fake.hellos()).toBe(1)
    expect(fake.jobsOf('lookup')).toHaveLength(1)
    expect(fake.jobsOf('collect')).toHaveLength(0)
    expect(recorder.to('/netflix-previews', 'POST')).toHaveLength(0)
    act(() => focusManager.setFocused(undefined))
  })

  it('케이스 67b — 제목 lookup이 끝나기 전 ③으로 갔다 ②로 오면 그 lookup은 버리고(포트 닫힘) 한 번 더 물어 새 답으로 그린다', async () => {
    fake.hold('lookup')
    const { user } = await renderStep2()
    await waitFor(() => expect(fake.jobsOf('lookup')).toHaveLength(1))
    const [abandoned] = fake.jobsOf('lookup')

    await user.click(stepLink(/③ 우리 회차 연결/))
    await screen.findByRole('table', { name: '우리 회차 연결 표' })
    await waitFor(() => expect(abandoned.isClosed).toBe(true))

    fake.on('lookup', (job) => {
      if (job.request.type !== 'lookup') return
      job.send({
        type: 'videos',
        videos: job.request.videoIds.map((videoId) => ({
          videoId,
          type: 'Episode',
          title: `새 답 ${videoId}`,
          parentShowId: 81726714,
        })),
      })
    })
    await user.click(stepLink(/② 넷플릭스 링크/))

    const firstVideoId = cowatchTitleMockResponse(12).episodes[0].netflixVideoId
    expect(
      await within(rowByNumber(table(), 1)).findByText(`새 답 ${firstVideoId}`),
    ).toBeInTheDocument()
    expect(fake.jobsOf('lookup')).toHaveLength(2)
    const [first, second] = lookupIds()
    expect(second).toStrictEqual(first)
  })
})

describe('다시 수집', () => {
  it('케이스 68 — 사라진 25화가 모은 목록에 없으면 lookup으로 묻고 그 답을 manualChecks로 올리며 응답대로 그린다', async () => {
    patchCowatchTitleMock(12, (title) => {
      title.episodes[2].linkSource = 'MANUAL'
    })
    const withoutGone = fakeCollectedTitle(81726714)
    withoutGone.episodes = withoutGone.episodes.filter(
      (episode) => episode.videoId !== 81700025,
    )
    fake.on('collect', (job) =>
      job.send({ type: 'collected', title: withoutGone }),
    )
    fake.on('lookup', (job) => {
      if (
        job.request.type === 'lookup' &&
        job.request.videoIds[0] === 81700025
      ) {
        job.send({
          type: 'videos',
          videos: [
            { videoId: 81700025, type: null, title: null, parentShowId: null },
          ],
        })
        return
      }
      job.replyDefault()
    })
    server.use(
      http.post('*/v1/cowatch-titles/:id/netflix-refresh', () => {
        const result = cowatchTitleMockResponse(12)
        return HttpResponse.json({
          result,
          summary: {
            linked: 0,
            gone: [25],
            returned: [],
            leftover: 0,
            inUseSkipped: 0,
          },
          netflixEpisodeTitles: result.episodes
            .filter((episode) => episode.netflixVideoId !== null)
            .map((episode) => ({
              netflixVideoId: episode.netflixVideoId ?? 0,
              title: `다시 받은 ${episode.cumulativeNumber}화`,
            })),
        })
      }),
    )
    const { user } = await renderStep2()
    await within(rowByNumber(table(), 1)).findByText('넷플릭스 시즌 1 1화')

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))

    expect(
      await screen.findByText(/^새로 끼움 0 · 사라짐 25화 · /),
    ).toBeInTheDocument()
    expect(collectedIds()).toStrictEqual([81726714])
    expect(lookupIds().slice(1)).toStrictEqual([[81700025]])
    expect(recorder.to('/netflix-refresh', 'POST')[0].body).toStrictEqual({
      collected: [withoutGone],
      manualChecks: [{ videoId: 81700025, parentShowId: null, type: null }],
      extensionVersion: VERSION,
    })
    expect(
      within(rowByNumber(table(), 1)).getByText('다시 받은 1화'),
    ).toBeInTheDocument()
    expect(
      within(rowByNumber(table(), 3)).getByText('직접'),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '2페이지' }))
    expect(
      within(rowByNumber(table(), 25)).getByText('사라짐'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('lookup')).toHaveLength(2)
  })

  it('케이스 68c — 모은 목록 밖 직접 링크의 제목은 다시 수집의 lookup 답으로 채우고 lookup을 더 하지 않는다', async () => {
    patchCowatchTitleMock(12, (title) => {
      const episode = title.episodes[26]
      episode.netflixVideoId = 81799927
      episode.linkSource = 'MANUAL'
    })
    fake.on('lookup', (job) => {
      if (
        job.request.type === 'lookup' &&
        job.request.videoIds[0] === 81799927
      ) {
        job.send({
          type: 'videos',
          videos: [
            {
              videoId: 81799927,
              type: 'Episode',
              title: '직접 넣은 27화',
              parentShowId: 81726714,
            },
          ],
        })
        return
      }
      job.replyDefault()
    })
    const { user } = await renderStep2()
    await within(rowByNumber(table(), 1)).findByText('넷플릭스 시즌 1 1화')

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))
    await screen.findByText(/^새로 끼움 1 · /)

    expect(recorder.to('/netflix-refresh', 'POST')[0].body).toMatchObject({
      manualChecks: [
        { videoId: 81799927, parentShowId: 81726714, type: 'Episode' },
      ],
    })
    await user.click(screen.getByRole('button', { name: '2페이지' }))
    expect(
      within(rowByNumber(table(), 27)).getByText('직접 넣은 27화'),
    ).toBeInTheDocument()
    expect(lookupIds()).toHaveLength(2)
  })

  it.each([
    [
      'netflix-changed',
      '넷플릭스 페이지 구조가 바뀌었거나 조회 번호가 만료됐다',
    ],
    ['netflix-unavailable', '넷플릭스에 연결하지 못했다(차단·네트워크)'],
  ])(
    '케이스 69 — 확장이 %s로 못 모으면 실패를 보고하고 그 응답으로 수집 실패를 그리며 링크·공개는 그대로다',
    async (code, message) => {
      fake.on('collect', (job) =>
        job.send({ type: 'failed', code, netflixTitleId: 81726714 }),
      )
      const { user } = await renderStep2()
      await within(rowByNumber(table(), 1)).findByText('넷플릭스 시즌 1 1화')
      const titleReads = recorder.to('/v1/cowatch-titles/12').length

      await user.click(
        screen.getByRole('button', { name: '넷플릭스 다시 수집' }),
      )

      expect(
        await screen.findByText(message, { selector: 'p[role="alert"]' }),
      ).toBeInTheDocument()
      expect(
        recorder.to('/netflix-refresh-failures', 'POST')[0].body,
      ).toStrictEqual({
        code,
        reason: null,
        netflixTitleId: 81726714,
        extensionVersion: VERSION,
      })
      expect(
        await screen.findByText(
          new RegExp(
            `^마지막 수집 실패 · 넷플릭스 · ${message.replace(/[()]/g, '\\$&')}`,
          ),
        ),
      ).toBeInTheDocument()
      expect(screen.getByText('자동 36')).toBeInTheDocument()
      expect(recorder.to('/netflix-refresh', 'POST')).toHaveLength(0)
      expect(recorder.to('/v1/cowatch-titles/12')).toHaveLength(titleReads)
    },
  )

  it('케이스 69b — 붙은 작품 셋 중 둘째에서 collect-timeout이면 셋째는 모으지 않고 둘째를 보고한다', async () => {
    patchCowatchTitleMock(12, (title) => {
      title.netflixTitles.push(
        {
          netflixTitleId: 81726799,
          foundBy: 'MANUAL',
          titleMismatch: false,
          leftoverVideoIds: [],
        },
        {
          netflixTitleId: 81735473,
          foundBy: 'MANUAL',
          titleMismatch: false,
          leftoverVideoIds: [],
        },
      )
    })
    fake.on('collect', (job) => {
      if (
        job.request.type === 'collect' &&
        job.request.netflixTitleId === 81726799
      ) {
        job.send({
          type: 'failed',
          code: 'collect-timeout',
          netflixTitleId: 81726799,
        })
        return
      }
      job.replyDefault()
    })
    const { user } = await renderStep2()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))

    expect(
      await screen.findByText(
        /^마지막 수집 실패 · 넷플릭스 · 제한 시간 안에 끝내지 못해/,
      ),
    ).toBeInTheDocument()
    expect(collectedIds()).toStrictEqual([81726714, 81726799])
    expect(
      recorder.to('/netflix-refresh-failures', 'POST')[0].body,
    ).toStrictEqual({
      code: 'collect-timeout',
      reason: null,
      netflixTitleId: 81726799,
      extensionVersion: VERSION,
    })
    expect(recorder.to('/netflix-refresh', 'POST')).toHaveLength(0)
  })

  it('케이스 70 — 붙은 작품을 받을 수 없으면 사유를 보고하고 그 작품 번호와 떼기 안내를 붙인다', async () => {
    fake.on('collect', (job) =>
      job.send({
        type: 'failed',
        code: 'netflix-input-rejected',
        reason: 'NOT_AVAILABLE',
        netflixTitleId: 81275353,
      }),
    )
    const { user } = await renderStep2(13, '코타로는 1인 가구')
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))

    expect(
      await screen.findByText(
        `붙은 넷플릭스 작품 81275353: ${NOT_AVAILABLE}. 이 넷플릭스 작품 떼기로 뗄 수 있다`,
      ),
    ).toBeInTheDocument()
    expect(
      recorder.to('/netflix-refresh-failures', 'POST')[0].body,
    ).toMatchObject({ reason: 'NOT_AVAILABLE', netflixTitleId: 81275353 })
  })

  it('케이스 69c — 모으는 사이 다른 어드민이 그 작품을 떼어 실패 보고가 400이면 확장 실패 문구를 보이고 작품을 다시 읽는다', async () => {
    fake.on('collect', (job) => {
      detachAllNetflix(12)
      job.send({
        type: 'failed',
        code: 'netflix-unavailable',
        netflixTitleId: 81726714,
      })
    })
    const { user } = await renderStep2()
    await waitForReady()
    const titleReads = recorder.to('/v1/cowatch-titles/12').length

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))

    expect(
      await screen.findByText('넷플릭스에 연결하지 못했다(차단·네트워크)', {
        selector: 'p[role="alert"]',
      }),
    ).toBeInTheDocument()
    expect(
      screen.queryByText('요청 형식이 맞지 않는다'),
    ).not.toBeInTheDocument()
    expect(recorder.to('/netflix-refresh-failures', 'POST')).toHaveLength(1)
    expect(recorder.to('/netflix-refresh', 'POST')).toHaveLength(0)
    await waitFor(() =>
      expect(recorder.to('/v1/cowatch-titles/12').length).toBeGreaterThan(
        titleReads,
      ),
    )
    expect(
      await screen.findByText('넷플릭스 작품을 먼저 붙인다'),
    ).toBeInTheDocument()
    expect(recorder.to('/v1/cowatch-titles/12')).toHaveLength(titleReads + 1)
  })

  it('케이스 51h — 다시 수집 중 팝업에서 끄면 꺼짐 문구·꺼짐 안내이고 보고·올리기 둘 다 없다', async () => {
    fake.on('collect', (job) =>
      job.send({
        type: 'failed',
        code: 'extension-disabled',
        netflixTitleId: 81726714,
      }),
    )
    const { user } = await renderStep2()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))

    expect(
      await screen.findAllByText(
        '확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요',
      ),
    ).toHaveLength(2)
    expect(
      screen.getByRole('button', { name: '넷플릭스 다시 수집' }),
    ).toBeDisabled()
    expect(recorder.to('/netflix-refresh', 'POST')).toHaveLength(0)
    expect(recorder.to('/netflix-refresh-failures', 'POST')).toHaveLength(0)
  })

  it('케이스 51e — 다시 수집 중 확장 포트가 끊기면 연결 끊김 문구이고 보고·올리기 둘 다 없다', async () => {
    fake.on('collect', (job) => job.drop())
    const { user } = await renderStep2()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))

    expect(
      await screen.findByText('확장과 연결이 끊겼다. 다시 시도해 주세요'),
    ).toBeInTheDocument()
    expect(recorder.to('/netflix-refresh', 'POST')).toHaveLength(0)
    expect(recorder.to('/netflix-refresh-failures', 'POST')).toHaveLength(0)
  })
})

describe('행별 넣기와 떼기', () => {
  async function goToPage2(user: ReturnType<typeof userEvent.setup>) {
    await user.click(screen.getByRole('button', { name: '2페이지' }))
  }

  async function setRow(
    user: ReturnType<typeof userEvent.setup>,
    number: number,
    input: string,
  ) {
    await user.type(screen.getByLabelText(`${number}화 넷플릭스 주소`), input)
    await user.click(
      screen.getByRole('button', { name: `${number}화 확인하고 넣기` }),
    )
  }

  it('케이스 71 — 빈 26화에 watch 주소를 넣으면 확장이 소속을 확인해 owner와 함께 올리고 그 ID만 lookup해 제목을 보인다', async () => {
    const { user } = await renderStep2()
    await within(rowByNumber(table(), 1)).findByText('넷플릭스 시즌 1 1화')
    await goToPage2(user)

    await setRow(user, 26, 'https://www.netflix.com/watch/81700026')

    const row = () => rowByNumber(table(), 26)
    expect(await within(row()).findByText('직접')).toBeInTheDocument()
    expect(fake.jobsOf('resolve').map((job) => job.request)).toStrictEqual([
      { type: 'resolve', videoId: 81700026 },
    ])
    expect(recorder.to('/netflix-link', 'PUT')[0].body).toStrictEqual({
      netflixVideoId: 81700026,
      ownerNetflixTitleId: 81726714,
      extensionVersion: VERSION,
    })
    expect(
      await within(row()).findByText('넷플릭스 시즌 1 26화'),
    ).toBeInTheDocument()
    expect(lookupIds().slice(1)).toStrictEqual([[81700026]])
  })

  it('케이스 71b — 사라진 25화에 그 자동 ID를 넣으면 소속을 묻지 않고 owner 없이 올린다', async () => {
    const { user } = await renderStep2()
    await waitForReady()
    await goToPage2(user)

    await setRow(user, 25, '81700025')

    expect(
      await within(rowByNumber(table(), 25)).findByText('직접'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('resolve')).toHaveLength(0)
    expect(recorder.to('/netflix-link', 'PUT')[0].body).toStrictEqual({
      netflixVideoId: 81700025,
      ownerNetflixTitleId: null,
      extensionVersion: VERSION,
    })
  })

  it.each([
    [
      '81700001',
      '이 작품이나 다른 같이보기 작품의 회차에 이미 붙은 넷플릭스 회차이거나, 이 칸에 이미 링크가 있다. 화면을 새로 읽었다',
    ],
    ['81736001', '붙은 넷플릭스 작품의 회차가 아니다'],
  ])(
    '케이스 72 — 26화에 「%s」를 넣으면 서버 거부 사유를 그 행에 보이고 다른 행은 그대로다',
    async (input, message) => {
      const { user } = await renderStep2()
      await waitForReady()
      await goToPage2(user)

      await setRow(user, 26, input)

      expect(await screen.findByText(message)).toBeInTheDocument()
      expect(recorder.to('/netflix-link', 'PUT')).toHaveLength(1)
      expect(screen.getByText('자동 36')).toBeInTheDocument()
    },
  )

  it.each([
    [
      problem(422, 'netflix-input-rejected', { reason: 'NO_ATTACHED_TITLE' }),
      '붙은 넷플릭스 작품이 없다. 작품을 먼저 붙인다',
    ],
    [problem(400, 'invalid-request'), '요청 형식이 맞지 않는다'],
  ])(
    '케이스 72 — 서버 거부 %#은 그 행에 각 문구다',
    async (response, message) => {
      server.use(
        http.put(
          '*/v1/cowatch-titles/:id/episodes/:episodeId/netflix-link',
          () => response.clone(),
        ),
      )
      const { user } = await renderStep2()
      await waitForReady()
      await goToPage2(user)

      await setRow(user, 26, '81700026')

      expect(await screen.findByText(message)).toBeInTheDocument()
    },
  )

  it('케이스 72 — 다른 어드민이 먼저 채운 칸이면(409) 작품을 다시 읽어 그 칸이 최신 값이다', async () => {
    server.use(
      http.put(
        '*/v1/cowatch-titles/:id/episodes/:episodeId/netflix-link',
        () => {
          patchCowatchTitleMock(12, (title) => {
            const episode = title.episodes[25]
            episode.netflixVideoId = 81700026
            episode.netflixTitleId = 81726714
            episode.linkSource = 'MANUAL'
          })
          return problem(409, 'netflix-episode-in-use')
        },
      ),
    )
    const { user } = await renderStep2()
    await waitForReady()
    await goToPage2(user)

    await setRow(user, 26, '81700026')

    expect(
      await screen.findByRole('button', { name: '26화 링크 떼기' }),
    ).toBeInTheDocument()
    expect(screen.getByText(/이 칸에 이미 링크가 있다/)).toBeInTheDocument()
  })

  it.each([
    ['81726714', '회차 ID가 아니다(작품·영화 번호)'],
    ['12345678', '넷플릭스에 없는 ID다'],
  ])(
    '케이스 72b — 확장이 「%s」의 소속을 거부하면 그 행에 사유를 보이고 서버에 올리지 않는다',
    async (input, message) => {
      const { user } = await renderStep2()
      await waitForReady()
      await goToPage2(user)

      await setRow(user, 26, input)

      expect(await screen.findByText(message)).toBeInTheDocument()
      expect(fake.jobsOf('resolve')).toHaveLength(1)
      expect(recorder.to('/netflix-link', 'PUT')).toHaveLength(0)
    },
  )

  it('케이스 72b — 소속 확인이 netflix-unavailable이면 연결 문구이고 서버에 올리지 않는다', async () => {
    fake.on('resolve', (job) =>
      job.send({ type: 'failed', code: 'netflix-unavailable' }),
    )
    const { user } = await renderStep2()
    await waitForReady()
    await goToPage2(user)

    await setRow(user, 26, '81700026')

    expect(
      await screen.findByText('넷플릭스에 연결하지 못했다(차단·네트워크)'),
    ).toBeInTheDocument()
    expect(recorder.to('/netflix-link', 'PUT')).toHaveLength(0)
  })

  it('케이스 72b — 행 입력 abc는 확장·서버를 부르지 않고 형식 문구다', async () => {
    const { user } = await renderStep2()
    await waitForReady()
    await goToPage2(user)
    const titleReads = recorder.to('/v1/cowatch-titles/12').length

    await setRow(user, 26, 'abc')

    expect(
      await screen.findByText('넷플릭스 주소나 ID 형식이 아니다'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('resolve')).toHaveLength(0)
    expect(recorder.to('/netflix-link', 'PUT')).toHaveLength(0)
    expect(recorder.to('/v1/cowatch-titles/12')).toHaveLength(titleReads)
  })

  it('케이스 73 — 붙은 작품이 없으면 행 입력칸과 다시 수집이 꺼지고 먼저 붙이라고 하며 lookup은 없다', async () => {
    detachAllNetflix(15)
    await renderStep2(15, '약사의 혼잣말')

    expect(screen.getByText('넷플릭스 작품을 먼저 붙인다')).toBeInTheDocument()
    expect(screen.getByLabelText('1화 넷플릭스 주소')).toBeDisabled()
    expect(
      screen.getByRole('button', { name: '1화 확인하고 넣기' }),
    ).toBeDisabled()
    expect(
      screen.getByRole('button', { name: '넷플릭스 다시 수집' }),
    ).toBeDisabled()
    expect(fake.jobsOf('lookup')).toHaveLength(0)
  })

  it('케이스 74 — 자동 1화 「떼기」는 확인 없이 지우고 빈 행과 입력칸이 되며 제목을 다시 묻지 않는다', async () => {
    const { user } = await renderStep2()
    await within(rowByNumber(table(), 1)).findByText('넷플릭스 시즌 1 1화')

    await user.click(screen.getByRole('button', { name: '1화 링크 떼기' }))

    expect(
      await screen.findByLabelText('1화 넷플릭스 주소'),
    ).toBeInTheDocument()
    expect(recorder.to('/episodes/501/netflix-link', 'DELETE')).toHaveLength(1)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(
      within(rowByNumber(table(), 2)).getByText('넷플릭스 시즌 1 2화'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('lookup')).toHaveLength(1)
  })

  it('케이스 75 — 넷플릭스 작품 떼기는 링크 수를 담은 확인창을 띄우고 떼면 그 링크만 비운다', async () => {
    const { user } = await renderStep2(13, '코타로는 1인 가구')

    await user.click(
      screen.getByRole('button', { name: '넷플릭스 81275353 떼기' }),
    )

    const dialog = await screen.findByRole('dialog')
    expect(
      within(dialog).getByText(/링크 10개를 비운다 — 자동 10 · 직접 0,/),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '떼기' }))

    expect(await screen.findByText('빔 10')).toBeInTheDocument()
    expect(recorder.to('/netflix-titles/81275353', 'DELETE')).toHaveLength(1)
    // 러닝타임은 그대로다.
    await user.click(stepLink(/① TMDB 회차/))
    expect(
      await within(
        screen.getByRole('table', { name: 'TMDB 회차 표' }),
      ).findAllByText('TMDB +2분'),
    ).toHaveLength(10)
  })

  it('케이스 76 — 확인창에서 취소하면 요청하지 않는다', async () => {
    const { user } = await renderStep2(13, '코타로는 1인 가구')

    await user.click(
      screen.getByRole('button', { name: '넷플릭스 81275353 떼기' }),
    )
    await user.click(
      within(await screen.findByRole('dialog')).getByRole('button', {
        name: '취소',
      }),
    )

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(recorder.to('/netflix-titles/81275353', 'DELETE')).toHaveLength(0)
  })

  it('케이스 78 — 이미 떼어졌으면(404) 문구를 보이고 작품을 다시 읽는다', async () => {
    server.use(
      http.delete(
        '*/v1/cowatch-titles/:id/netflix-titles/:netflixTitleId',
        () => problem(404, 'netflix-title-not-attached'),
      ),
    )
    const { user } = await renderStep2(13, '코타로는 1인 가구')
    const before = recorder.to('/v1/cowatch-titles/13').length

    await user.click(
      screen.getByRole('button', { name: '넷플릭스 81275353 떼기' }),
    )
    await user.click(
      within(await screen.findByRole('dialog')).getByRole('button', {
        name: '떼기',
      }),
    )

    expect(
      await screen.findByText(
        '이미 떼어진 넷플릭스 작품이다. 화면을 새로 읽었다',
      ),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(recorder.to('/v1/cowatch-titles/13')).toHaveLength(before + 1),
    )
  })
})

describe('쪽 나누기', () => {
  it('케이스 79 — 48화 작품은 3쪽이고 거르기 없이 칩을 보이며 수집 뒤 행이 줄면 마지막 쪽으로 간다', async () => {
    server.use(
      http.post('*/v1/cowatch-titles/:id/netflix-refresh', () => {
        const result = cowatchTitleMockResponse(15)
        result.episodes = result.episodes.slice(0, 30)
        return HttpResponse.json({
          result,
          summary: {
            linked: 0,
            gone: [],
            returned: [],
            leftover: 0,
            inUseSkipped: 0,
          },
          netflixEpisodeTitles: [],
        })
      }),
    )
    patchCowatchTitleMock(15, (title) => {
      title.netflixTitles = [
        {
          netflixTitleId: 81735473,
          foundBy: 'WIKIDATA',
          titleMismatch: false,
          leftoverVideoIds: [],
        },
      ]
    })
    const { user } = await renderStep2(15, '약사의 혼잣말')
    await waitForReady()

    const pager = screen.getByRole('navigation', { name: '넷플릭스 회차 표' })
    expect(
      within(pager).getAllByRole('button', { name: /페이지$/ }),
    ).toHaveLength(5)
    expect(screen.getByText('빔 48')).toBeInTheDocument()
    await user.click(within(pager).getByRole('button', { name: '3페이지' }))
    expect(rowByNumber(table(), 48)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))

    await waitFor(() => expect(rowByNumber(table(), 30)).toBeInTheDocument())
    expect(
      within(pager).getByRole('button', { name: '2페이지' }),
    ).toHaveAttribute('aria-current', 'page')
  })
})
