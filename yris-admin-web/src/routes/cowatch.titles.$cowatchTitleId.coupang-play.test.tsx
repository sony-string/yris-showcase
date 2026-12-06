import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {
  addTvingSceneMock,
  attachCoupangPlaySceneMock,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { setNetflixExtensionConnect } from '@/lib/netflix-extension'
import {
  COUPANG_PLAY_JJK,
  createFakeNetflixConnect,
} from '@/mocks/netflix-extension'
import {
  installTestNetflixExtension,
  resetTestNetflixExtension,
} from '@/test/fake-netflix-extension'
import type { TestNetflixExtension } from '@/test/fake-netflix-extension'
import {
  recordCowatchRequests,
  renderTitle,
  rowByNumber,
} from './-cowatch-titles/test-support'
import { COUPANG_PLAY_MESSAGES } from './-cowatch-titles/messages'

/**
 * ② OTT 링크 · 쿠팡플레이 탭 (cowatch-extension#66 계약서 §5.4).
 *
 * 시험 장면은 같이보기 작품 17 「주술회전」 — 1기 24화(4127~4150)·2기 23화(4152~4174), 넷플릭스는 1기만
 * 붙었다. 쿠팡플레이는 테스트용 가짜 확장이 목 쿠팡플레이 세계(주술회전 시즌 2 23화)로 답한다.
 */

const recorder = recordCowatchRequests()
let fake: TestNetflixExtension

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  addTvingSceneMock()
  fake = installTestNetflixExtension()
})

afterEach(() => {
  resetTestNetflixExtension()
})

const JUJUTSU = '주술회전'
const VERSION = '0.1.0'
const EP1 = '21d1ec6a-7c50-402e-acda-8bf722bf65af'
const SOURCE = '쿠팡플레이 작품 주소나 ID'

async function renderCoupangPlay(query = '?step=2&ott=coupang-play') {
  const rendered = await renderTitle(`/cowatch/titles/17${query}`, JUJUTSU)
  return { ...rendered, user: userEvent.setup() }
}

type User = ReturnType<typeof userEvent.setup>

async function waitForSourceReady() {
  await waitFor(() => expect(screen.getByLabelText(SOURCE)).toBeEnabled())
}

/** 주술회전 작품 주소를 넣고 시작 회차 2기 1화(4152)로 미리 본다. */
async function previewJujutsu(user: User) {
  await waitForSourceReady()
  await user.type(
    screen.getByLabelText(SOURCE),
    `https://www.coupangplay.com/titles?titleId=${COUPANG_PLAY_JJK}`,
  )
  await user.selectOptions(
    screen.getByRole('combobox', { name: '시작 회차' }),
    '4152',
  )
  await user.click(screen.getByRole('button', { name: '미리보기' }))
  return screen.findByRole('region', { name: '쿠팡플레이 미리보기' })
}

describe('② 쿠팡플레이 탭', () => {
  it('?step=2&ott=coupang-play는 쿠팡플레이 탭이고, 영화도 쿠팡플레이 탭이 있되 작품 주소 입력칸이 없다', async () => {
    const first = await renderCoupangPlay()
    const tablist = screen.getByRole('tablist', { name: 'OTT' })
    expect(
      within(tablist).getByRole('tab', { name: '쿠팡플레이 없음' }),
    ).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByLabelText(SOURCE)).toBeInTheDocument()
    first.unmount()

    await renderTitle(
      '/cowatch/titles/40?step=2&ott=coupang-play',
      '벼랑 위의 포뇨',
    )
    expect(
      screen.getByRole('tab', { name: '쿠팡플레이 없음' }),
    ).toHaveAttribute('aria-selected', 'true')
    expect(screen.queryByLabelText(SOURCE)).toBeNull()
    expect(
      screen.getByText(COUPANG_PLAY_MESSAGES.movieGuide),
    ).toBeInTheDocument()
  })

  it('작품 주소 → coupang-play-collect 1번 → 미리보기 1번, 2기 23화에 짝 23·남는 회차 0, 붙이기는 collected 그대로', async () => {
    const { user } = await renderCoupangPlay()
    const region = await previewJujutsu(user)

    expect(
      fake.jobsOf('coupang-play-collect').map((job) => job.request),
    ).toStrictEqual([
      { type: 'coupang-play-collect', coupangPlayTitleId: COUPANG_PLAY_JJK },
    ])
    expect(recorder.to('/coupang-play-previews', 'POST')).toHaveLength(1)
    const group = within(region).getByRole('group', {
      name: `${JUJUTSU} 미리보기`,
    })
    expect(within(group).getByText('짝 23')).toBeInTheDocument()
    expect(within(group).getByText('남는 회차 0')).toBeInTheDocument()

    await user.click(within(region).getByRole('button', { name: '붙이기' }))
    await waitFor(() =>
      expect(recorder.to('/coupang-play-titles', 'POST')).toHaveLength(1),
    )
    // 붙이기는 확장을 다시 부르지 않는다.
    expect(fake.jobsOf('coupang-play-collect')).toHaveLength(1)
    const [preview] = recorder.to('/coupang-play-previews', 'POST')
    const [attach] = recorder.to('/coupang-play-titles', 'POST')
    expect(attach.body).toStrictEqual(preview.body)
    expect(
      (attach.body as { titles: { startCowatchEpisodeId: number }[] }).titles[0]
        .startCowatchEpisodeId,
    ).toBe(4152)
    expect(
      await screen.findByRole('tab', { name: '쿠팡플레이 23/47' }),
    ).toBeInTheDocument()
  })

  it('못 읽는 입력·이미 붙은 작품은 확장을 부르지 않고 알린다', async () => {
    attachCoupangPlaySceneMock()
    const { user } = await renderCoupangPlay()
    await user.click(
      await screen.findByRole('button', { name: '작품 더 붙이기' }),
    )
    await waitForSourceReady()
    await user.type(screen.getByLabelText(SOURCE), 'P001336142')
    await user.click(screen.getByRole('button', { name: '미리보기' }))
    expect(
      await screen.findByText('쿠팡플레이 작품 주소나 작품 ID를 넣어 주세요'),
    ).toBeInTheDocument()

    await user.clear(screen.getByLabelText(SOURCE))
    await user.type(screen.getByLabelText(SOURCE), COUPANG_PLAY_JJK)
    await user.click(screen.getByRole('button', { name: '미리보기' }))
    expect(
      await screen.findByText('이미 붙은 쿠팡플레이 작품이에요.'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('coupang-play-collect')).toHaveLength(0)
    expect(recorder.to('/coupang-play-previews', 'POST')).toHaveLength(0)
  })

  it('없는 작품이면 확장 실패 문구를 보이고 미리보기를 부르지 않는다', async () => {
    const { user } = await renderCoupangPlay()
    await waitForSourceReady()
    await user.type(
      screen.getByLabelText(SOURCE),
      '00000000-0000-4000-8000-000000000999',
    )
    await user.click(screen.getByRole('button', { name: '미리보기' }))
    expect(
      await screen.findByText('쿠팡플레이에 없는 작품이나 회차예요.'),
    ).toBeInTheDocument()
    expect(recorder.to('/coupang-play-previews', 'POST')).toHaveLength(0)
  })
})

describe('회차 표·직접 넣기·떼기', () => {
  it('붙인 뒤 회차 표는 2기 1화에 /play/… 링크와 1,440초다', async () => {
    attachCoupangPlaySceneMock()
    await renderCoupangPlay()
    const table = await screen.findByRole('table', {
      name: '쿠팡플레이 회차 표',
    })
    expect(screen.getByText('자동 23')).toBeInTheDocument()
    expect(screen.getByText('빔 24')).toBeInTheDocument()
    expect(within(rowByNumber(table, 1)).getByText('없음')).toBeInTheDocument()
  })

  it('회차 재생 주소는 coupang-play-resolve 뒤 직접 넣기 본문 4칸(길이는 확장 답 그대로)이고, 작품 주소는 요청 없이 막는다', async () => {
    attachCoupangPlaySceneMock()
    patchCowatchTitleMock(17, (title) => {
      const first = title.episodes.find(
        (episode) => episode.cowatchEpisodeId === 4152,
      )
      if (first) first.coupangPlay = null
    })
    const { user } = await renderCoupangPlay()
    await waitFor(() =>
      expect(
        screen.getByRole('button', { name: '작품 더 붙이기' }),
      ).toBeEnabled(),
    )
    await user.click(screen.getByRole('button', { name: '2페이지' }))
    const table = screen.getByRole('table', { name: '쿠팡플레이 회차 표' })

    await user.type(
      within(rowByNumber(table, 25)).getByLabelText('25화 쿠팡플레이 회차 ID'),
      `https://www.coupangplay.com/titles?titleId=${COUPANG_PLAY_JJK}`,
    )
    await user.click(
      screen.getByRole('button', { name: '25화 쿠팡플레이 확인하고 넣기' }),
    )
    expect(
      await screen.findByText('쿠팡플레이 회차 ID나 재생 주소를 넣어 주세요'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('coupang-play-resolve')).toHaveLength(0)

    const input = within(rowByNumber(table, 25)).getByLabelText(
      '25화 쿠팡플레이 회차 ID',
    )
    await user.clear(input)
    await user.type(input, `https://www.coupangplay.com/play/${EP1}/episode`)
    await user.click(
      screen.getByRole('button', { name: '25화 쿠팡플레이 확인하고 넣기' }),
    )
    await waitFor(() =>
      expect(recorder.to('/coupang-play-link', 'PUT')).toHaveLength(1),
    )
    const [put] = recorder.to('/coupang-play-link', 'PUT')
    expect(put.url.pathname).toBe(
      '/v1/cowatch-titles/17/episodes/4152/coupang-play-link',
    )
    expect(put.body).toStrictEqual({
      videoId: EP1,
      ownerCoupangPlayTitleId: COUPANG_PLAY_JJK,
      runtimeSec: 1440,
      extensionVersion: VERSION,
    })
  })

  it('떼기는 확인 창 「링크 23개(자동 23·직접 0)를 지워요」 뒤 DELETE다', async () => {
    attachCoupangPlaySceneMock()
    const { user } = await renderCoupangPlay()
    await user.click(
      await screen.findByRole('button', {
        name: `쿠팡플레이 ${COUPANG_PLAY_JJK} 떼기`,
      }),
    )
    const dialog = await screen.findByRole('dialog')
    expect(
      within(dialog).getByText('· 링크 23개(자동 23·직접 0)를 지워요'),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '떼기' }))
    await waitFor(() =>
      expect(
        recorder.to(`/coupang-play-titles/${COUPANG_PLAY_JJK}`, 'DELETE'),
      ).toHaveLength(1),
    )
    expect(
      await screen.findByRole('tab', { name: '쿠팡플레이 없음' }),
    ).toBeInTheDocument()
  })

  it('다시 수집은 붙인 작품마다 coupang-play-collect 뒤 다시 수집 1번이다', async () => {
    attachCoupangPlaySceneMock()
    const { user } = await renderCoupangPlay()
    await waitFor(() =>
      expect(
        screen.getByRole('button', { name: '쿠팡플레이 다시 수집' }),
      ).toBeEnabled(),
    )
    await user.click(
      screen.getByRole('button', { name: '쿠팡플레이 다시 수집' }),
    )
    await waitFor(() =>
      expect(recorder.to('/coupang-play-refresh', 'POST')).toHaveLength(1),
    )
    expect(fake.jobsOf('coupang-play-collect')).toHaveLength(1)
    expect(
      await screen.findByText(/^쿠팡플레이 다시 수집 · 새로 끼움 0/),
    ).toBeInTheDocument()
  })
})

describe('규약·dev 가짜 확장', () => {
  it('hello protocol 4 확장(TVING 영화까지, 쿠팡플레이 모름)이면 「업데이트 필요」이고 입력을 끄며 확장 작업이 없다', async () => {
    fake.setInstallation({ protocol: 4 })
    await renderCoupangPlay()
    expect(
      await screen.findByText('어드민 확장을 새 버전으로 다시 로드해 주세요'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText(SOURCE)).toBeDisabled()
    expect(fake.jobs).toHaveLength(0)
  })

  it('dev 가짜 확장(0.7.0)과 목만으로 주소 → 미리보기 → 붙이기가 끝까지 돈다', async () => {
    setNetflixExtensionConnect(createFakeNetflixConnect(0))
    const { user } = await renderCoupangPlay()
    const region = await previewJujutsu(user)
    await user.click(within(region).getByRole('button', { name: '붙이기' }))
    expect(
      await screen.findByRole('tab', { name: '쿠팡플레이 23/47' }),
    ).toBeInTheDocument()
    const [attach] = recorder.to('/coupang-play-titles', 'POST')
    expect((attach.body as { extensionVersion: string }).extensionVersion).toBe(
      '0.7.0',
    )
  })
})

describe('영화 작품 — 직접 넣기만 (계약서 §14)', () => {
  const PONYO = '벼랑 위의 포뇨'
  const MOVIE = 'f741cb7f-ad1a-4b25-94bb-f9d4eb7bd7a1'

  async function renderMovie() {
    const rendered = await renderTitle(
      '/cowatch/titles/40?step=2&ott=coupang-play',
      PONYO,
    )
    return { ...rendered, user: userEvent.setup() }
  }

  const movieTable = () =>
    screen.getByRole('table', { name: '쿠팡플레이 회차 표' })

  it('영화 쿠팡플레이 탭은 안내 줄과 회차 1행 표뿐이고(작품 주소·미리보기·다시 수집 없음), 붙은 작품이 없어도 입력칸이 켜진다', async () => {
    await renderMovie()

    expect(
      screen.getByText(COUPANG_PLAY_MESSAGES.movieGuide),
    ).toBeInTheDocument()
    expect(screen.queryByLabelText(SOURCE)).toBeNull()
    expect(screen.queryByRole('button', { name: '미리보기' })).toBeNull()
    expect(
      screen.queryByRole('button', { name: '쿠팡플레이 다시 수집' }),
    ).toBeNull()
    expect(screen.queryByText(COUPANG_PLAY_MESSAGES.noAttachedTitle)).toBeNull()
    const table = movieTable()
    // 머리 줄 + 영화 회차 하나.
    expect(within(table).getAllByRole('row')).toHaveLength(2)
    expect(within(table).getByText('영화')).toBeInTheDocument()
    const input = within(table).getByLabelText('1화 쿠팡플레이 영화 ID')
    await waitFor(() => expect(input).toBeEnabled())
    expect(input).toHaveAttribute(
      'placeholder',
      COUPANG_PLAY_MESSAGES.movieDirectPlaceholder,
    )
    expect(
      screen.getByText(COUPANG_PLAY_MESSAGES.movieTableFoot),
    ).toBeInTheDocument()
    expect(fake.jobsOf('coupang-play-collect')).toHaveLength(0)
    expect(fake.jobsOf('coupang-play-resolve')).toHaveLength(0)
  })

  it('영화 입력칸은 다른 사이트 주소를 요청 없이 막고, 영화 작품 주소는 coupang-play-resolve 뒤 같은 UUID owner·영화 길이로 넣으며, 떼기는 링크 하나로 붙은 영화도 함께 뗀다', async () => {
    const { user } = await renderMovie()
    const table = movieTable()
    const input = within(table).getByLabelText('1화 쿠팡플레이 영화 ID')
    const button = within(table).getByRole('button', {
      name: '1화 쿠팡플레이 확인하고 넣기',
    })

    await user.type(input, `https://www.tving.com/contents/${MOVIE}`)
    await waitFor(() => expect(button).toBeEnabled())
    await user.click(button)
    expect(
      await screen.findByText('쿠팡플레이 영화 ID나 영화 주소를 넣어 주세요'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('coupang-play-resolve')).toHaveLength(0)
    expect(recorder.to('/coupang-play-link', 'PUT')).toHaveLength(0)

    await user.clear(input)
    await user.type(
      input,
      `https://www.coupangplay.com/titles?titleId=${MOVIE}&type=MOVIE`,
    )
    await user.click(button)
    await waitFor(() =>
      expect(recorder.to('/coupang-play-link', 'PUT')).toHaveLength(1),
    )
    expect(
      fake.jobsOf('coupang-play-resolve').map((job) => job.request),
    ).toStrictEqual([{ type: 'coupang-play-resolve', videoId: MOVIE }])
    const [put] = recorder.to('/coupang-play-link', 'PUT')
    expect(put.url.pathname).toBe(
      '/v1/cowatch-titles/40/episodes/601/coupang-play-link',
    )
    expect(put.body).toStrictEqual({
      videoId: MOVIE,
      ownerCoupangPlayTitleId: MOVIE,
      runtimeSec: 9300,
      extensionVersion: VERSION,
    })
    expect(
      await screen.findByRole('tab', { name: '쿠팡플레이 1/1' }),
    ).toBeInTheDocument()
    expect(
      within(table).getByRole('link', { name: 'play/f741cb7f…' }),
    ).toBeInTheDocument()
    expect(within(table).getByText('9,300초')).toBeInTheDocument()
    expect(
      screen.getByText('쿠팡플레이 f741cb7f · 1화 끼움'),
    ).toBeInTheDocument()
    expect(
      within(table).getByText(COUPANG_PLAY_MESSAGES.movieClearNote),
    ).toBeInTheDocument()

    await user.click(
      within(table).getByRole('button', { name: '1화 쿠팡플레이 링크 떼기' }),
    )
    await waitFor(() =>
      expect(recorder.to('/coupang-play-link', 'DELETE')).toHaveLength(1),
    )
    expect(recorder.to(`/coupang-play-titles/${MOVIE}`, 'DELETE')).toHaveLength(
      0,
    )
    expect(
      await screen.findByRole('tab', { name: '쿠팡플레이 없음' }),
    ).toBeInTheDocument()
    expect(screen.queryByText(/쿠팡플레이 f741cb7f ·/)).toBeNull()
    expect(within(table).getByLabelText('1화 쿠팡플레이 영화 ID')).toBeEnabled()
  })
})
