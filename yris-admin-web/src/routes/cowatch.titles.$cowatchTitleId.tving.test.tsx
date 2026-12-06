import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import {
  fetchCowatchHistoryPage,
  fetchCowatchTitlePage,
} from '@/api/cowatch-titles'
import { server } from '@/mocks/server'
import {
  addTvingSceneMock,
  attachTvingMovieMock,
  attachTvingSceneMock,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { setNetflixExtensionConnect } from '@/lib/netflix-extension'
import { createFakeNetflixConnect } from '@/mocks/netflix-extension'
import {
  installTestNetflixExtension,
  resetTestNetflixExtension,
} from '@/test/fake-netflix-extension'
import type { TestNetflixExtension } from '@/test/fake-netflix-extension'
import {
  problem,
  recordCowatchRequests,
  renderTitle,
  rowByNumber,
  stepLink,
} from './-cowatch-titles/test-support'
import { TVING_MESSAGES } from './-cowatch-titles/messages'

/**
 * ② OTT 링크 · TVING 탭 (SPEC-FDH-409-admin §4 케이스 W1~W3·W5~W11·W22·W26·W28·W29·W31).
 *
 * 시험 장면은 같이보기 작품 17 「주술회전」 — 1기 24화(4127~4150)·2기 23화(4152~4174), 넷플릭스는 1기만
 * 붙었다. TVING은 테스트용 가짜 확장이 목 TVING 세계(묶음 `T100003269`)로 답한다. 확장 작업 수와 서버
 * 요청 수를 케이스로 단언한다.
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
const KAIGYOKU = '주술회전 2기 : 회옥 · 옥절'
const SHIBUYA = '주술회전 2기 : 시부야 사변'

async function renderTving(query = '?step=2&ott=tving') {
  const rendered = await renderTitle(`/cowatch/titles/17${query}`, JUJUTSU)
  return { ...rendered, user: userEvent.setup() }
}

/** 확장 확인이 끝나 검색칸이 켜질 때까지. */
async function waitForSearchReady() {
  await waitFor(() =>
    expect(screen.getByLabelText('TVING 작품 제목')).toBeEnabled(),
  )
}

type User = ReturnType<typeof userEvent.setup>

async function searchAndPick(user: User, pick = 'P001733984') {
  await waitForSearchReady()
  await user.type(screen.getByLabelText('TVING 작품 제목'), JUJUTSU)
  await user.click(screen.getByRole('button', { name: '검색' }))
  await user.click(
    await screen.findByRole('button', { name: `${pick} 고르기` }),
  )
  return screen.findByRole('table', { name: 'TVING 묶음 작품' })
}

function jobIds(type: 'tving-collect' | 'tving-bundle' | 'tving-resolve') {
  return fake.jobsOf(type).map((job) => {
    const request = job.request
    if (request.type === 'tving-resolve') return request.videoId
    if (request.type === 'tving-collect' || request.type === 'tving-bundle') {
      return request.tvingTitleId
    }
    return ''
  })
}

/** 회옥·옥절(시작 2기 1화) → 시부야 사변(앞 작품 다음)을 자막판으로 미리 본다(W6). */
async function previewSecondSeason(user: User) {
  await searchAndPick(user)
  await user.click(screen.getByRole('checkbox', { name: `${KAIGYOKU} 고르기` }))
  await user.click(screen.getByRole('checkbox', { name: `${SHIBUYA} 고르기` }))
  await user.selectOptions(
    screen.getByRole('combobox', { name: `${KAIGYOKU} 시작 회차` }),
    '4152',
  )
  await user.click(screen.getByRole('radio', { name: '자막판' }))
  await user.click(screen.getByRole('button', { name: '미리보기' }))
  return screen.findByRole('region', { name: 'TVING 미리보기' })
}

describe('② 탭과 주소', () => {
  it('W1·W28 — ?step=2&ott=tving은 TVING 탭, 모르는 ott는 넷플릭스 탭, 영화도 TVING 탭이 있되 검색칸이 없고 단계 이름은 「OTT 링크」다', async () => {
    const first = await renderTving()
    const tablist = screen.getByRole('tablist', { name: 'OTT' })
    expect(
      within(tablist).getByRole('tab', { name: 'TVING 없음' }),
    ).toHaveAttribute('aria-selected', 'true')
    expect(
      within(tablist).getByRole('tab', { name: '넷플릭스 24/47' }),
    ).toHaveAttribute('aria-selected', 'false')
    expect(screen.getByLabelText('TVING 작품 제목')).toBeInTheDocument()
    expect(stepLink(/② OTT 링크/)).toHaveAccessibleName(/^② OTT 링크/)
    first.unmount()

    const second = await renderTving('?step=2&ott=wavve')
    expect(screen.getByRole('tab', { name: '넷플릭스 24/47' })).toHaveAttribute(
      'aria-selected',
      'true',
    )
    expect(
      screen.getByRole('table', { name: '넷플릭스 회차 표' }),
    ).toBeInTheDocument()
    second.unmount()

    // 영화도 TVING 탭이 있다 — 직접 넣기만 연다(SD-40, W28).
    await renderTitle('/cowatch/titles/40?step=2&ott=tving', '벼랑 위의 포뇨')
    expect(screen.getByRole('tab', { name: 'TVING 없음' })).toHaveAttribute(
      'aria-selected',
      'true',
    )
    expect(screen.getByRole('tab', { name: /^넷플릭스/ })).toHaveAttribute(
      'aria-selected',
      'false',
    )
    expect(screen.queryByLabelText('TVING 작품 제목')).toBeNull()
  })

  it('W1 — 탭을 누르면 주소가 ?step=2&ott=tving으로 바뀐다(쓰기 없음)', async () => {
    const { user, router } = await renderTving('?step=2')
    await user.click(screen.getByRole('tab', { name: 'TVING 없음' }))
    await waitFor(() =>
      expect(router.state.location.search).toMatchObject({
        step: 2,
        ott: 'tving',
      }),
    )
    expect(recorder.requests.filter((r) => r.method !== 'GET')).toHaveLength(0)
  })
})

describe('검색·묶음·고르기', () => {
  it('W2 — 검색 → 1기를 고르면 묶음 4줄이고 이미 붙은 1기는 「붙음」으로 꺼진다', async () => {
    attachTvingSceneMock([['P001336142', 4127]])
    const { user } = await renderTving()
    await user.click(
      await screen.findByRole('button', { name: '작품 더 찾기' }),
    )
    const bundle = await searchAndPick(user, 'P001336142')

    expect(jobIds('tving-bundle')).toStrictEqual(['P001336142'])
    const rows = within(bundle).getAllByRole('row').slice(1)
    expect(rows).toHaveLength(4)
    expect(within(rows[0]).getByText('붙음')).toBeInTheDocument()
    expect(within(rows[0]).queryByRole('checkbox')).toBeNull()
    expect(
      within(rows[1]).getByRole('checkbox', { name: `${KAIGYOKU} 고르기` }),
    ).toBeEnabled()
    // 묶음 답에 회차 수 칸이 없어(작업 0 실측(11-04)) 모든 줄이 「—」다.
    for (const row of rows) {
      expect(within(row).getAllByRole('cell')[4]).toHaveTextContent('—')
    }
  })

  it('결과 0개 — 「TVING에서 찾지 못했어요」', async () => {
    const { user } = await renderTving()
    await waitForSearchReady()
    await user.type(screen.getByLabelText('TVING 작품 제목'), '원피스')
    await user.click(screen.getByRole('button', { name: '검색' }))
    expect(
      await screen.findByText('TVING에서 찾지 못했어요'),
    ).toBeInTheDocument()
  })

  it('W3 — 체크한 순서가 번호이고 해제하면 번호를 당기며, 미리보기 본문 titles가 그 순서다', async () => {
    const { user } = await renderTving()
    await searchAndPick(user)
    await user.click(
      screen.getByRole('checkbox', { name: `${SHIBUYA} 고르기` }),
    )
    await user.click(
      screen.getByRole('checkbox', { name: `${KAIGYOKU} 고르기` }),
    )
    expect(screen.getByLabelText(`${SHIBUYA} 순서`)).toHaveTextContent('1')
    await user.click(
      screen.getByRole('checkbox', { name: `${SHIBUYA} 고르기` }),
    )
    expect(screen.getByLabelText(`${KAIGYOKU} 순서`)).toHaveTextContent('1')
    await user.click(
      screen.getByRole('checkbox', { name: `${SHIBUYA} 고르기` }),
    )
    expect(screen.getByLabelText(`${KAIGYOKU} 순서`)).toHaveTextContent('1')
    expect(screen.getByLabelText(`${SHIBUYA} 순서`)).toHaveTextContent('2')

    await user.click(screen.getByRole('radio', { name: '자막판' }))
    await user.click(screen.getByRole('button', { name: '미리보기' }))
    await screen.findByRole('region', { name: 'TVING 미리보기' })
    const [previewRequest] = recorder.to('/tving-previews', 'POST')
    const body = previewRequest.body as {
      titles: { collected: { tvingTitleId: string } }[]
    }
    expect(body.titles.map((row) => row.collected.tvingTitleId)).toStrictEqual([
      'P001733984',
      'P001743574',
    ])
  })

  it('W5 — TVING 작품이 없으면 판을 골라야 미리보기가 켜지고, 자막판이 붙어 있으면 잠기고 안내한다', async () => {
    const first = await renderTving()
    await searchAndPick(first.user)
    await first.user.click(
      screen.getByRole('checkbox', { name: `${KAIGYOKU} 고르기` }),
    )
    expect(screen.getByRole('button', { name: '미리보기' })).toBeDisabled()
    expect(
      screen.getByText('판을 골라야 미리보기가 켜진다'),
    ).toBeInTheDocument()
    await first.user.click(screen.getByRole('radio', { name: '더빙판' }))
    expect(screen.getByRole('button', { name: '미리보기' })).toBeEnabled()
    first.unmount()

    attachTvingSceneMock([['P001336142', 4127]])
    const second = await renderTving()
    await second.user.click(
      await screen.findByRole('button', { name: '작품 더 찾기' }),
    )
    await searchAndPick(second.user)
    expect(screen.getByRole('radio', { name: '자막판' })).toBeChecked()
    expect(screen.getByRole('radio', { name: '자막판' })).toBeDisabled()
    expect(screen.getByRole('radio', { name: '더빙판' })).toBeDisabled()
    expect(
      screen.getByText('이 작품은 자막판으로 붙어 있어요'),
    ).toBeInTheDocument()
  })
})

describe('미리보기·붙이기', () => {
  it('W6 — 회옥·옥절(2기 1화부터)·시부야 사변이면 tving-collect 2번 → T2 1번, 2기 1~5화·6~23화에 짝이고 남는 회차 0이다', async () => {
    const { user } = await renderTving()
    const region = await previewSecondSeason(user)

    expect(jobIds('tving-collect')).toStrictEqual(['P001733984', 'P001743574'])
    expect(recorder.to('/tving-previews', 'POST')).toHaveLength(1)
    const kaigyoku = within(region).getByRole('group', {
      name: `${KAIGYOKU} 미리보기`,
    })
    expect(
      within(kaigyoku).getByText(`2기 1~5화 ↔ ${KAIGYOKU} 1~5화`),
    ).toBeInTheDocument()
    expect(within(kaigyoku).getByText('짝 5')).toBeInTheDocument()
    const shibuya = within(region).getByRole('group', {
      name: `${SHIBUYA} 미리보기`,
    })
    expect(
      within(shibuya).getByText(`2기 6~23화 ↔ ${SHIBUYA} 1~18화`),
    ).toBeInTheDocument()
    // 머리 합과 작품마다 — 남는 회차가 없다.
    expect(within(region).getAllByText('남는 회차 0')).toHaveLength(3)
    // 미리보기는 쓰기가 없다.
    expect(recorder.to('/tving-titles', 'POST')).toHaveLength(0)
  })

  it('W7 — 미리보기가 409 tving-version-conflict(SUB)면 판 문구를 보인다', async () => {
    server.use(
      http.post('*/v1/cowatch-titles/:id/tving-previews', () =>
        problem(409, 'tving-version-conflict', { version: 'SUB' }),
      ),
    )
    const { user } = await renderTving()
    await searchAndPick(user)
    await user.click(
      screen.getByRole('checkbox', { name: `${KAIGYOKU} 고르기` }),
    )
    await user.click(screen.getByRole('radio', { name: '더빙판' }))
    await user.click(screen.getByRole('button', { name: '미리보기' }))

    expect(
      await screen.findByText(
        '이 작품엔 이미 자막판이 붙어 있어요. 한 작품엔 한 판만 붙일 수 있어요.',
      ),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '다시 시도' })).toBeEnabled()
  })

  it('W8 — 붙이기는 미리보기의 collected 그대로 T3을 부르고 확장을 다시 부르지 않으며, 미리보기를 비우고 작품을 바꾼다', async () => {
    const { user } = await renderTving()
    await previewSecondSeason(user)
    await user.click(screen.getByRole('button', { name: '붙이기' }))

    await waitFor(() =>
      expect(
        screen.queryByRole('region', { name: 'TVING 미리보기' }),
      ).toBeNull(),
    )
    const [preview] = recorder.to('/tving-previews', 'POST')
    const [attach] = recorder.to('/tving-titles', 'POST')
    expect(attach.body).toStrictEqual(preview.body)
    expect((attach.body as { extensionVersion: string }).extensionVersion).toBe(
      VERSION,
    )
    expect(fake.jobsOf('tving-collect')).toHaveLength(2)
    // 쓰기 응답으로 작품을 그린다 — 다시 조회하지 않는다.
    expect(screen.getByRole('tab', { name: 'TVING 23/47' })).toBeInTheDocument()
    const attached = screen.getByRole('table', { name: '붙은 TVING 작품' })
    expect(within(attached).getAllByRole('row')).toHaveLength(3)
    expect(
      within(attached).getByRole('link', { name: '/contents/P001733984' }),
    ).toHaveAttribute('href', 'https://www.tving.com/contents/P001733984')
    // NFR-3 — 붙은 작품 줄에 TVING 제목이 없다.
    expect(within(attached).queryByText(KAIGYOKU)).toBeNull()
  })
})

describe('회차 표·직접 넣기·떼기', () => {
  it('W9 — TVING 칸은 자동·직접·사라짐 칩, 1화 「1,446초」, /player/E003278306 링크다', async () => {
    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      const shibuyaLast = title.episodes.find(
        (episode) => episode.cowatchEpisodeId === 4174,
      )
      if (shibuyaLast?.tving) shibuyaLast.tving.linkSource = 'MANUAL'
      const second = title.episodes.find(
        (episode) => episode.cowatchEpisodeId === 4128,
      )
      if (second?.tving) {
        second.tving.goneVideoId = second.tving.videoId
        second.tving.videoId = null
      }
    })
    await renderTving()

    const table = screen.getByRole('table', { name: 'TVING 회차 표' })
    expect(screen.getByText('자동 45')).toBeInTheDocument()
    expect(screen.getByText('직접 1')).toBeInTheDocument()
    expect(screen.getByText('사라짐 1')).toBeInTheDocument()
    const first = within(rowByNumber(table, 1))
    expect(first.getByText('1,446초')).toBeInTheDocument()
    expect(
      first.getByRole('link', { name: 'player/E003278306' }),
    ).toHaveAttribute('href', 'https://www.tving.com/player/E003278306')
    const gone = within(rowByNumber(table, 2))
    expect(gone.getByText('사라짐')).toBeInTheDocument()
    expect(gone.getByText(/^E003285159 · /)).toBeInTheDocument()
  })

  it('W10 — 회차 코드·m.tving.com 주소는 tving-resolve 뒤 T6 본문 6칸이고, 작품 코드는 요청 없이 막는다', async () => {
    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      for (const episode of title.episodes) {
        if (episode.cowatchEpisodeId === 4174) episode.tving = null
      }
    })
    const { user } = await renderTving()
    await waitFor(() =>
      expect(
        screen.getByRole('button', { name: '작품 더 찾기' }),
      ).toBeEnabled(),
    )
    await user.click(screen.getByRole('button', { name: '3페이지' }))
    const table = screen.getByRole('table', { name: 'TVING 회차 표' })

    // 작품 코드 — 확장·서버를 부르지 않는다.
    await user.type(
      within(rowByNumber(table, 47)).getByLabelText('47화 TVING 회차 코드'),
      'P001743574',
    )
    await user.click(
      screen.getByRole('button', { name: '47화 TVING 확인하고 넣기' }),
    )
    expect(
      await screen.findByText('회차 코드를 넣어 주세요'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('tving-resolve')).toHaveLength(0)
    expect(recorder.to('/tving-link', 'PUT')).toHaveLength(0)

    const input = within(rowByNumber(table, 47)).getByLabelText(
      '47화 TVING 회차 코드',
    )
    await user.clear(input)
    await user.type(input, 'https://m.tving.com/player/E004200018')
    await user.click(
      screen.getByRole('button', { name: '47화 TVING 확인하고 넣기' }),
    )
    await waitFor(() =>
      expect(recorder.to('/tving-link', 'PUT')).toHaveLength(1),
    )
    expect(jobIds('tving-resolve')).toStrictEqual(['E004200018'])
    const [put] = recorder.to('/tving-link', 'PUT')
    expect(put.url.pathname).toBe(
      '/v1/cowatch-titles/17/episodes/4174/tving-link',
    )
    expect(put.body).toStrictEqual({
      videoId: 'E004200018',
      ownerTvingTitleId: 'P001743574',
      runtimeSec: 1440,
      openingSec: null,
      recapSec: null,
      extensionVersion: VERSION,
    })
    expect(
      await within(table).findByRole('link', { name: 'player/E004200018' }),
    ).toBeInTheDocument()
  })

  it('W11 — 시부야 사변 떼기는 확인 창 「링크 18개(자동 17·직접 1)를 지워요」 뒤 T8이다', async () => {
    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      const last = title.episodes.find(
        (episode) => episode.cowatchEpisodeId === 4174,
      )
      if (last?.tving) last.tving.linkSource = 'MANUAL'
    })
    const { user } = await renderTving()
    await user.click(
      await screen.findByRole('button', { name: 'TVING P001743574 떼기' }),
    )
    const dialog = await screen.findByRole('dialog')
    expect(
      within(dialog).getByText('· 링크 18개(자동 17·직접 1)를 지워요'),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '떼기' }))

    await waitFor(() =>
      expect(recorder.to('/tving-titles/P001743574', 'DELETE')).toHaveLength(1),
    )
    expect(
      await screen.findByRole('tab', { name: 'TVING 29/47' }),
    ).toBeInTheDocument()
  })
})

describe('영화 작품 — 직접 넣기만 (SD-40·SD-41)', () => {
  const PONYO = '벼랑 위의 포뇨'

  async function renderMovie() {
    const rendered = await renderTitle(
      '/cowatch/titles/40?step=2&ott=tving',
      PONYO,
    )
    return { ...rendered, user: userEvent.setup() }
  }

  const movieTable = () => screen.getByRole('table', { name: 'TVING 회차 표' })

  it('W28 — 영화 TVING 탭은 안내 줄과 회차 1행 표뿐이고(검색·묶음·작품 더 찾기·다시 수집 없음), 붙은 작품이 없어도 입력칸이 켜진다', async () => {
    await renderMovie()

    expect(screen.getByText(TVING_MESSAGES.movieGuide)).toBeInTheDocument()
    expect(screen.queryByLabelText('TVING 작품 제목')).toBeNull()
    expect(screen.queryByRole('table', { name: 'TVING 묶음 작품' })).toBeNull()
    expect(screen.queryByRole('button', { name: '작품 더 찾기' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'TVING 다시 수집' })).toBeNull()
    expect(screen.queryByText(TVING_MESSAGES.noAttachedTitle)).toBeNull()
    const table = movieTable()
    // 머리 줄 + 영화 회차 하나.
    expect(within(table).getAllByRole('row')).toHaveLength(2)
    expect(within(table).getByText('영화')).toBeInTheDocument()
    const input = within(table).getByLabelText('1화 TVING 영화 코드')
    expect(input).toBeEnabled()
    expect(input).toHaveAttribute(
      'placeholder',
      TVING_MESSAGES.movieDirectPlaceholder,
    )
    expect(screen.getByText(TVING_MESSAGES.movieTableFoot)).toBeInTheDocument()
    expect(fake.jobs).toHaveLength(0)
  })

  it('W29 — 영화 입력칸은 회차 주소를 요청 없이 막고, 옛 영화의 짧은 코드 콘텐츠 주소는 tving-resolve 뒤 T6 본문에 같은 영화 코드 owner·판 SUB를 싣는다', async () => {
    const { user } = await renderMovie()
    const table = movieTable()
    const input = within(table).getByLabelText('1화 TVING 영화 코드')
    const button = within(table).getByRole('button', {
      name: '1화 TVING 확인하고 넣기',
    })

    await user.type(input, 'https://www.tving.com/player/E004200018')
    await waitFor(() => expect(button).toBeEnabled())
    await user.click(button)
    expect(
      await screen.findByText('영화 코드를 넣어 주세요'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('tving-resolve')).toHaveLength(0)
    expect(recorder.to('/tving-link', 'PUT')).toHaveLength(0)

    await user.clear(input)
    await user.type(input, 'tving.com/contents/M38433')
    await user.click(button)
    await waitFor(() =>
      expect(recorder.to('/tving-link', 'PUT')).toHaveLength(1),
    )
    expect(jobIds('tving-resolve')).toStrictEqual(['M38433'])
    const [put] = recorder.to('/tving-link', 'PUT')
    expect(put.url.pathname).toBe(
      '/v1/cowatch-titles/40/episodes/601/tving-link',
    )
    expect(put.body).toStrictEqual({
      videoId: 'M38433',
      ownerTvingTitleId: 'M38433',
      runtimeSec: 6600,
      openingSec: null,
      recapSec: null,
      version: 'SUB',
      extensionVersion: VERSION,
    })
    expect(
      await within(table).findByRole('link', { name: 'player/M38433' }),
    ).toHaveAttribute('href', 'https://www.tving.com/player/M38433')
    expect(
      await screen.findByRole('tab', { name: 'TVING 1/1' }),
    ).toBeInTheDocument()
    expect(
      screen.getByText('TVING M38433 · 자막판 · 1화 끼움'),
    ).toBeInTheDocument()
    expect(within(table).getByText('6,600초')).toBeInTheDocument()
  })

  it('W29 — TV 작품 입력칸은 지금처럼 회차 코드만 — 영화 코드는 요청 없이 「회차 코드를 넣어 주세요」다', async () => {
    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      for (const episode of title.episodes) {
        if (episode.cowatchEpisodeId === 4174) episode.tving = null
      }
    })
    const { user } = await renderTving()
    await waitFor(() =>
      expect(
        screen.getByRole('button', { name: '작품 더 찾기' }),
      ).toBeEnabled(),
    )
    await user.click(screen.getByRole('button', { name: '3페이지' }))
    const table = screen.getByRole('table', { name: 'TVING 회차 표' })

    await user.type(
      within(rowByNumber(table, 47)).getByLabelText('47화 TVING 회차 코드'),
      'https://www.tving.com/player/M000369589',
    )
    await user.click(
      screen.getByRole('button', { name: '47화 TVING 확인하고 넣기' }),
    )
    expect(
      await screen.findByText('회차 코드를 넣어 주세요'),
    ).toBeInTheDocument()
    expect(fake.jobsOf('tving-resolve')).toHaveLength(0)
    expect(recorder.to('/tving-link', 'PUT')).toHaveLength(0)
  })

  it('W31 — 영화 링크 줄에 떼면 붙은 TVING 영화도 함께 떼진다는 안내가 있고, 떼기는 T7 하나로 링크와 붙은 영화가 함께 빈다', async () => {
    attachTvingMovieMock(40, 'M000300002', 'DUB')
    const { user } = await renderMovie()
    const table = movieTable()

    expect(
      screen.getByText('TVING M000300002 · 더빙판 · 1화 끼움'),
    ).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: 'TVING 1/1' })).toBeInTheDocument()
    expect(
      within(table).getByText(TVING_MESSAGES.movieClearNote),
    ).toBeInTheDocument()

    await user.click(
      within(table).getByRole('button', { name: '1화 TVING 링크 떼기' }),
    )

    await waitFor(() =>
      expect(recorder.to('/tving-link', 'DELETE')).toHaveLength(1),
    )
    expect(recorder.to('/tving-titles/M000300002', 'DELETE')).toHaveLength(0)
    expect(
      await screen.findByRole('tab', { name: 'TVING 없음' }),
    ).toBeInTheDocument()
    expect(screen.queryByText(/TVING M000300002 ·/)).toBeNull()
    expect(within(table).getByLabelText('1화 TVING 영화 코드')).toBeEnabled()
  })
})

describe('목·가짜 확장만으로', () => {
  it('W24 — dev 가짜 확장(0.7.0)과 목만으로 검색 → 묶음 → 미리보기 → 붙이기가 끝까지 돈다', async () => {
    setNetflixExtensionConnect(createFakeNetflixConnect(0))
    const { user } = await renderTving()
    await previewSecondSeason(user)
    await user.click(screen.getByRole('button', { name: '붙이기' }))

    expect(
      await screen.findByRole('tab', { name: 'TVING 23/47' }),
    ).toBeInTheDocument()
    const [attach] = recorder.to('/tving-titles', 'POST')
    expect((attach.body as { extensionVersion: string }).extensionVersion).toBe(
      '0.7.0',
    )
  })
})

describe('규약·NFR-3', () => {
  it('W22 — hello protocol 2 확장이면 「업데이트 필요」이고 TVING 검색을 끄며 확장 작업이 없다', async () => {
    fake.setInstallation({ protocol: 2 })
    await renderTving()
    expect(
      await screen.findByText('어드민 확장을 새 버전으로 다시 로드해 주세요'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('TVING 작품 제목')).toBeDisabled()
    expect(fake.jobs).toHaveLength(0)
  })

  it('W26 — 붙인 뒤 회차 표·④·이력에 TVING 제목이 없고 코드만 있다', async () => {
    const { user } = await renderTving()
    await previewSecondSeason(user)
    await user.click(screen.getByRole('button', { name: '붙이기' }))
    await screen.findByRole('tab', { name: 'TVING 23/47' })

    const table = screen.getByRole('table', { name: 'TVING 회차 표' })
    expect(within(table).queryByText(/회옥|시부야/)).toBeNull()
    await user.click(stepLink(/④/))
    await screen.findByRole('region', { name: /^④/ })
    expect(screen.queryByText(/회옥|시부야/)).toBeNull()
    // 목록·이력 응답에도 TVING 제목이 없다(작품 조회는 위 화면이 그렸다).
    const [list, history] = await Promise.all([
      fetchCowatchTitlePage({ page: 1 }),
      fetchCowatchHistoryPage({ titleId: 17, page: 1 }),
    ])
    expect(
      history.items.some((row) => row.action === 'cowatch_title.tving_attach'),
    ).toBe(true)
    expect(JSON.stringify([list, history])).not.toMatch(/회옥|시부야/)
  })
})
