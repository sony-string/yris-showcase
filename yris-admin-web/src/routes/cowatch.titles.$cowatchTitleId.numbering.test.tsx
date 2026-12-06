import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import {
  addEpisode,
  setTmdbEpisodeGroup,
  updateEpisodeNumber,
} from '@/api/cowatch-titles'
import { server } from '@/mocks/server'
import { resetCowatchTitleMocks } from '@/mocks/cowatch-title-handlers'
import {
  problem,
  recordCowatchRequests,
  renderTitle,
  rowByNumber,
} from './-cowatch-titles/test-support'

/**
 * ① 시즌·화 번호 — 시즌 나누기(그룹)·번호 고치기·되돌리기·회차 직접 추가·지우기와 겹침 목록
 * (SPEC-FDH-230-web §4 케이스 136~153, SD-35~SD-38).
 *
 * 바탕은 목 픽스처 약사의 혼잣말(작품 15)이다 — TMDB가 2기를 1시즌 25~48화로 이어 센 작품(회차
 * 1001~1048). 그룹은 「Seasons」(24·24)·「Cours」(12화씩 넷)·특별편이 섞인 못 쓰는 그룹이다.
 */

const recorder = recordCowatchRequests()

const APOTHECARY = 15
const NAME = '약사의 혼잣말'
const SEASONS = '65f2c1a0b3e4d5f6a7b8c901'
/** 약사의 혼잣말 n화의 같이보기 회차 ID. */
const episodeId = (cumulativeNumber: number) => 1000 + cumulativeNumber

type User = ReturnType<typeof userEvent.setup>

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
})

function table() {
  return screen.getByRole('table', { name: 'TMDB 회차 표' })
}

async function renderStep1(id = APOTHECARY, name = NAME) {
  const rendered = await renderTitle(`/cowatch/titles/${id}?step=1`, name)
  return { ...rendered, user: userEvent.setup() }
}

async function goToPage(user: User, page: number) {
  await user.click(screen.getByRole('button', { name: `${page}페이지` }))
}

/** 「시즌 나누기」 창을 열고 후보가 설 때까지 기다린다. */
async function openGroupDialog(user: User) {
  await user.click(screen.getByRole('button', { name: '시즌 나누기' }))
  const dialog = await screen.findByRole('dialog')
  await within(dialog).findByRole('radiogroup', { name: 'TMDB 에피소드 그룹' })
  return dialog
}

function groupOption(dialog: HTMLElement, name: string) {
  const radio = within(dialog).getByRole('radio', { name })
  const option = radio.closest('label')
  if (option === null) throw new Error(`그룹 줄이 없다: ${name}`)
  return { radio, option }
}

async function waitForDialogClosed() {
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
}

/** 행 번호 고치기 줄을 연다. */
async function openEditor(user: User, number: number) {
  await user.click(screen.getByRole('button', { name: `${number}화 번호` }))
  return screen.getByRole('form', { name: `${number}화 번호 고치기` })
}

async function typeNumber(
  user: User,
  number: number,
  season: string,
  episode: string,
) {
  const seasonInput = screen.getByLabelText(`${number}화 시즌`)
  const episodeInput = screen.getByLabelText(`${number}화 화`)
  await user.clear(seasonInput)
  await user.type(seasonInput, season)
  await user.clear(episodeInput)
  await user.type(episodeInput, episode)
  await user.click(
    screen.getByRole('button', { name: `${number}화 번호 저장` }),
  )
}

function titleReads() {
  return recorder.to(`/v1/cowatch-titles/${APOTHECARY}`).length
}

describe('시즌 나누기 (SD-35)', () => {
  it('케이스 136 — 창을 열면 #28을 한 번 받아 그룹 셋과 시즌별 화수·못 쓰는 사유를 보인다', async () => {
    const { user } = await renderStep1()

    const dialog = await openGroupDialog(user)

    expect(recorder.to('/tmdb-episode-groups')).toHaveLength(1)
    expect(
      within(dialog).getByText('지금: 그룹 없음 · TMDB 시즌·화 그대로'),
    ).toBeInTheDocument()
    const seasons = groupOption(dialog, 'Seasons')
    expect(seasons.radio).toBeEnabled()
    expect(within(seasons.option).getByText('제작')).toBeInTheDocument()
    expect(
      within(seasons.option).getByText('시즌 1 · 24화'),
    ).toBeInTheDocument()
    expect(
      within(seasons.option).getByText('시즌 2 · 24화'),
    ).toBeInTheDocument()
    const cours = groupOption(dialog, 'Cours')
    expect(within(cours.option).getAllByText(/^시즌 \d · 12화$/)).toHaveLength(
      4,
    )
    const mixed = groupOption(dialog, 'Specials + Episodes')
    expect(mixed.radio).toBeDisabled()
    expect(
      within(mixed.option).getByText(
        '고를 수 없다 · 특별편과 본편이 섞인 묶음이 있다',
      ),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByRole('button', { name: '이 그룹으로 나누기' }),
    ).toBeDisabled()
    expect(
      within(dialog).queryByRole('button', { name: '그룹 풀기' }),
    ).toBeNull()
  })

  it('케이스 137 — 「Seasons」를 고르면 #29로 바로 저장하고 TMDB 1x25가 S2E1이 되며 원래 번호를 흐리게 보인다', async () => {
    const { user } = await renderStep1()
    const reads = titleReads()
    const dialog = await openGroupDialog(user)

    await user.click(groupOption(dialog, 'Seasons').radio)
    await user.click(
      within(dialog).getByRole('button', { name: '이 그룹으로 나누기' }),
    )

    await waitForDialogClosed()
    expect(recorder.to('/tmdb-episode-group', 'PUT')).toHaveLength(1)
    expect(recorder.to('/tmdb-episode-group', 'PUT')[0].body).toStrictEqual({
      groupId: SEASONS,
    })
    expect(
      await screen.findByText(
        '「Seasons」 그룹으로 시즌을 나눴다 · 새 회차 없음 · TMDB에서 빠짐 없음 · 돌아옴 없음',
      ),
    ).toBeInTheDocument()
    expect(screen.getByText('그룹 Seasons')).toBeInTheDocument()
    expect(screen.getByText('48화 · 시즌 2개')).toBeInTheDocument()
    await goToPage(user, 2)
    const row = rowByNumber(table(), 25)
    expect(within(row).getByText('S2E1')).toBeInTheDocument()
    expect(within(row).getByText('TMDB S1E25')).toBeInTheDocument()
    // 그룹 번호는 자동 번호다 — 「직접 번호」가 아니다.
    expect(within(row).queryByText('직접 번호')).toBeNull()
    expect(titleReads()).toBe(reads)
  })

  it('케이스 138 — 고른 그룹이 있으면 「지금 그룹」이고, 「그룹 풀기」는 null을 보내 TMDB 번호로 되돌린다', async () => {
    await setTmdbEpisodeGroup(APOTHECARY, SEASONS)
    const { user } = await renderStep1()
    recorder.clear()

    const dialog = await openGroupDialog(user)
    expect(
      within(dialog).getByText('지금: 그룹 「Seasons」'),
    ).toBeInTheDocument()
    const seasons = groupOption(dialog, 'Seasons')
    expect(seasons.radio).toBeChecked()
    expect(within(seasons.option).getByText('지금 그룹')).toBeInTheDocument()
    expect(
      within(dialog).getByRole('button', { name: '이 그룹으로 나누기' }),
    ).toBeDisabled()

    await user.click(within(dialog).getByRole('button', { name: '그룹 풀기' }))

    await waitForDialogClosed()
    expect(recorder.to('/tmdb-episode-group', 'PUT')[0].body).toStrictEqual({
      groupId: null,
    })
    expect(
      await screen.findByText(
        /^그룹을 풀어 TMDB 시즌·화로 되돌렸다 · 새 회차 없음/,
      ),
    ).toBeInTheDocument()
    expect(screen.queryByText('그룹 Seasons')).toBeNull()
    await goToPage(user, 2)
    expect(
      within(rowByNumber(table(), 25)).getByText('S1E25'),
    ).toBeInTheDocument()
  })

  it('케이스 139 — 직접 고친 번호와 자동 번호가 겹치면 아무것도 저장하지 않고 겹친 회차 목록을 보인다', async () => {
    await updateEpisodeNumber(APOTHECARY, episodeId(30), {
      seasonNumber: 2,
      episodeNumber: 1,
    })
    const { user } = await renderStep1()
    const dialog = await openGroupDialog(user)

    await user.click(groupOption(dialog, 'Seasons').radio)
    await user.click(
      within(dialog).getByRole('button', { name: '이 그룹으로 나누기' }),
    )

    await waitForDialogClosed()
    const alert = await screen.findByRole('alert')
    expect(
      within(alert).getByText('번호가 겹쳐 저장하지 않았다'),
    ).toBeInTheDocument()
    const list = within(alert).getByRole('list', { name: '겹친 회차' })
    expect(
      within(list)
        .getAllByRole('listitem')
        .map((item) => item.textContent),
    ).toStrictEqual([
      'S2E1: 통산 48화 약사의 혼잣말 30화 (직접 번호 · TMDB S1E30) · 통산 25화 약사의 혼잣말 25화 (TMDB S1E25)',
    ])
    expect(
      within(alert).getByText(
        '겹친 회차의 번호를 고치거나 직접 추가한 회차를 지운 뒤 다시 누른다',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByText('그룹 Seasons')).toBeNull()
    // 막힌 그룹 고르기는 실패가 아니다(SD-38) — 마지막 수집 실패 배너가 없다.
    expect(screen.queryByText(/^마지막 수집 실패/)).toBeNull()
  })

  it.each([
    [
      422,
      'tmdb-episode-group-unusable',
      { reason: 'DUPLICATE_EPISODE' },
      '고른 에피소드 그룹을 쓸 수 없다 · 한 회차가 두 묶음에 있다',
    ],
    [
      404,
      'tmdb-episode-group-not-found',
      {},
      'TMDB에 이 에피소드 그룹이 없다. 「시즌 나누기」를 다시 연다',
    ],
    [
      502,
      'tmdb-unavailable',
      {},
      'TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다',
    ],
  ])(
    '케이스 140 — 그룹 정하기가 %s %s면 창을 닫고 그 문구를 막대 아래에 보이며 그룹은 그대로다',
    async (status, slug, extra, message) => {
      server.use(
        http.put('*/v1/cowatch-titles/:id/tmdb-episode-group', () =>
          problem(status, slug, extra),
        ),
      )
      const { user } = await renderStep1()
      const dialog = await openGroupDialog(user)

      await user.click(groupOption(dialog, 'Cours').radio)
      await user.click(
        within(dialog).getByRole('button', { name: '이 그룹으로 나누기' }),
      )

      await waitForDialogClosed()
      expect(
        await screen.findByText(message, { selector: '[role="alert"] > p' }),
      ).toBeInTheDocument()
      expect(screen.queryByText('그룹 Cours')).toBeNull()
    },
  )

  it('케이스 141 — 그룹이 없으면 없다고 하고 나누기를 끄며, #28이 실패하면 창 안에 문구를 보인다', async () => {
    server.use(
      http.get('*/v1/cowatch-titles/:id/tmdb-episode-groups', () =>
        HttpResponse.json({ selectedGroupId: null, groups: [] }),
      ),
    )
    const { user } = await renderStep1()
    await user.click(screen.getByRole('button', { name: '시즌 나누기' }))
    const dialog = await screen.findByRole('dialog')

    expect(
      await within(dialog).findByText('TMDB에 이 작품의 에피소드 그룹이 없다'),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByRole('button', { name: '이 그룹으로 나누기' }),
    ).toBeDisabled()

    await user.click(within(dialog).getByRole('button', { name: '취소' }))
    await waitForDialogClosed()
    server.use(
      http.get('*/v1/cowatch-titles/:id/tmdb-episode-groups', () =>
        problem(502, 'tmdb-unavailable'),
      ),
    )
    await user.click(screen.getByRole('button', { name: '시즌 나누기' }))
    const failed = await screen.findByRole('dialog')
    expect(
      await within(failed).findByText(
        'TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다',
      ),
    ).toBeInTheDocument()
    // 창을 열 때마다 새로 받는다(캐시 없음).
    expect(recorder.to('/tmdb-episode-groups')).toHaveLength(2)
  })
})

describe('번호 고치기·되돌리기 (SD-36)', () => {
  it('케이스 142 — 48화를 S2E1로 고치면 #30 본문을 보내고 「직접 번호」와 흐린 TMDB 번호를 보인다', async () => {
    const { user } = await renderStep1()
    await goToPage(user, 3)

    await openEditor(user, 48)
    expect(screen.getByLabelText('48화 시즌')).toHaveValue('1')
    expect(screen.getByLabelText('48화 화')).toHaveValue('48')
    // 지금 번호와 같으면 저장할 것이 없다.
    expect(
      screen.getByRole('button', { name: '48화 번호 저장' }),
    ).toBeDisabled()
    await typeNumber(user, 48, '2', '1')

    await waitFor(() => expect(recorder.to('/number', 'PUT')).toHaveLength(1))
    expect(recorder.to('/number', 'PUT')[0].body).toStrictEqual({
      seasonNumber: 2,
      episodeNumber: 1,
    })
    await waitFor(() =>
      expect(
        screen.queryByRole('form', { name: '48화 번호 고치기' }),
      ).toBeNull(),
    )
    const row = rowByNumber(table(), 48)
    expect(within(row).getByText('S2E1')).toBeInTheDocument()
    expect(within(row).getByText('TMDB S1E48')).toBeInTheDocument()
    expect(within(row).getByText('직접 번호')).toBeInTheDocument()
  })

  it('케이스 143 — 직접 고친 회차만 「자동 번호로 되돌리기」가 있고 누르면 null 둘을 보낸다', async () => {
    await updateEpisodeNumber(APOTHECARY, episodeId(48), {
      seasonNumber: 2,
      episodeNumber: 1,
    })
    const { user } = await renderStep1()
    recorder.clear()
    await goToPage(user, 3)

    await openEditor(user, 47)
    expect(
      screen.queryByRole('button', { name: /^자동 번호로 되돌리기/ }),
    ).toBeNull()
    await user.click(screen.getByRole('button', { name: '취소' }))

    await openEditor(user, 48)
    await user.click(
      screen.getByRole('button', { name: '자동 번호로 되돌리기 · S1E48' }),
    )

    await waitFor(() => expect(recorder.to('/number', 'PUT')).toHaveLength(1))
    expect(recorder.to('/number', 'PUT')[0].body).toStrictEqual({
      seasonNumber: null,
      episodeNumber: null,
    })
    const row = rowByNumber(table(), 48)
    expect(await within(row).findByText('S1E48')).toBeInTheDocument()
    expect(within(row).queryByText('직접 번호')).toBeNull()
    expect(within(row).queryByText('TMDB S1E48')).toBeNull()
  })

  it('케이스 144 — 형식이 틀리면 요청하지 않고, 다른 회차가 쓰는 번호면 그 줄 아래 겹친 회차를 보인다', async () => {
    const { user } = await renderStep1()

    await openEditor(user, 2)
    await typeNumber(user, 2, '0', '2')
    expect(
      screen.getByText('시즌·화는 1 이상 정수로 넣는다'),
    ).toBeInTheDocument()
    expect(recorder.to('/number', 'PUT')).toHaveLength(0)

    await typeNumber(user, 2, '1', '1')

    const editor = screen.getByRole('form', { name: '2화 번호 고치기' })
    expect(
      await within(editor).findByText('번호가 겹쳐 저장하지 않았다'),
    ).toBeInTheDocument()
    expect(within(editor).getByRole('listitem').textContent).toBe(
      'S1E1: 통산 1화 약사의 혼잣말 1화 (TMDB S1E1) · 통산 2화 약사의 혼잣말 2화 (TMDB S1E2)',
    )
    expect(
      within(rowByNumber(table(), 2)).getByText('S1E2'),
    ).toBeInTheDocument()
  })
})

describe('회차 직접 추가·지우기 (SD-37)', () => {
  async function openAddForm(user: User) {
    await user.click(screen.getByRole('button', { name: '회차 추가' }))
    return screen.getByRole('form', { name: '회차 직접 추가' })
  }

  it('케이스 146 — 시즌 끝 번호로 채운 폼에 러닝타임·제목을 넣어 추가하면 #31 본문을 보내고 새 회차 쪽으로 옮긴다', async () => {
    const { user } = await renderStep1()
    const form = await openAddForm(user)

    expect(within(form).getByLabelText('시즌')).toHaveValue('1')
    expect(within(form).getByLabelText('화')).toHaveValue('49')
    await user.type(within(form).getByLabelText('러닝타임(초)'), '1500')
    await user.type(within(form).getByLabelText('한국어 제목(선택)'), '특별편')
    await user.click(within(form).getByRole('button', { name: '추가' }))

    await waitFor(() =>
      expect(recorder.to('/episodes', 'POST')).toHaveLength(1),
    )
    expect(recorder.to('/episodes', 'POST')[0].body).toStrictEqual({
      seasonNumber: 1,
      episodeNumber: 49,
      runtimeSec: 1500,
      titleKo: '특별편',
      titleEn: null,
      airDate: null,
    })
    expect(
      await screen.findByText('S1E49 회차를 직접 추가했다'),
    ).toBeInTheDocument()
    expect(screen.queryByRole('form', { name: '회차 직접 추가' })).toBeNull()
    expect(screen.getByRole('button', { name: '3페이지' })).toHaveAttribute(
      'aria-current',
      'page',
    )
    const row = rowByNumber(table(), 49)
    expect(within(row).getByText('특별편')).toBeInTheDocument()
    expect(within(row).getByText('직접 추가')).toBeInTheDocument()
    expect(within(row).getByText('수동')).toBeInTheDocument()
    // 링크 「직접」·번호 「직접 번호」와 다른 배지다.
    expect(within(row).queryByText('직접 번호')).toBeNull()
    expect(within(row).queryByText('TMDB S1E49')).toBeNull()
    // 직접 추가한 회차는 비워 TMDB 값으로 되돌릴 수 없다(SD-37, 케이스 149).
    await user.clear(screen.getByLabelText('49화 저장값(초)'))
    expect(
      screen.getByRole('button', { name: '49화 러닝타임 저장' }),
    ).toBeDisabled()
  })

  it('케이스 157 — 직접 추가한 회차는 머리 알약 「수동」에 들지 않고 「직접 추가 n건」으로 센다', async () => {
    const { user } = await renderStep1()
    const manualPill = () =>
      screen.queryByText(/^수동 \d+건$/)?.textContent ?? null
    const manualBefore = manualPill()
    expect(screen.queryByText(/^직접 추가 \d+건$/)).toBeNull()

    const form = await openAddForm(user)
    await user.type(within(form).getByLabelText('러닝타임(초)'), '1500')
    await user.click(within(form).getByRole('button', { name: '추가' }))

    expect(await screen.findByText('직접 추가 1건')).toBeInTheDocument()
    expect(manualPill()).toBe(manualBefore)
  })

  it('케이스 147 — 형식이 틀리면 요청하지 않고, 이미 쓰는 번호면 폼 안에 겹친 회차를 보이며 폼을 둔다', async () => {
    const { user } = await renderStep1()
    const form = await openAddForm(user)

    await user.click(within(form).getByRole('button', { name: '추가' }))
    expect(
      within(form).getByText('1 이상 정수(초)로 넣는다'),
    ).toBeInTheDocument()
    await user.type(within(form).getByLabelText('러닝타임(초)'), '1500')
    await user.type(within(form).getByLabelText('방영일(선택)'), '2026-13-01')
    await user.click(within(form).getByRole('button', { name: '추가' }))
    expect(
      within(form).getByText('방영일은 YYYY-MM-DD로 넣는다'),
    ).toBeInTheDocument()
    expect(recorder.to('/episodes', 'POST')).toHaveLength(0)

    await user.clear(within(form).getByLabelText('방영일(선택)'))
    await user.clear(within(form).getByLabelText('화'))
    await user.type(within(form).getByLabelText('화'), '5')
    await user.click(within(form).getByRole('button', { name: '추가' }))

    expect(
      await within(form).findByText('번호가 겹쳐 저장하지 않았다'),
    ).toBeInTheDocument()
    expect(within(form).getByRole('listitem').textContent).toBe(
      'S1E5: 통산 5화 약사의 혼잣말 5화 (TMDB S1E5) · 추가하려는 회차',
    )
    expect(
      screen.getByRole('form', { name: '회차 직접 추가' }),
    ).toBeInTheDocument()
  })

  it('케이스 148 — 직접 추가한 회차만 「지우기」가 있고, 확인창에서 지우면 #32를 보내 행이 빠진다', async () => {
    const { cowatchEpisodeId } = await addEpisode(APOTHECARY, {
      seasonNumber: 1,
      episodeNumber: 49,
      runtimeSec: 1500,
      titleKo: '특별편',
      titleEn: null,
      airDate: null,
    })
    const deletePath = `/episodes/${cowatchEpisodeId}`
    const { user } = await renderStep1()
    expect(screen.queryByRole('button', { name: '1화 지우기' })).toBeNull()
    await goToPage(user, 3)

    await user.click(screen.getByRole('button', { name: '49화 지우기' }))
    const cancel = await screen.findByRole('dialog')
    expect(cancel).toHaveTextContent('직접 추가한 회차를 지울까요?')
    await user.click(within(cancel).getByRole('button', { name: '취소' }))
    await waitForDialogClosed()
    expect(recorder.to(deletePath, 'DELETE')).toHaveLength(0)

    await user.click(screen.getByRole('button', { name: '49화 지우기' }))
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: '지우기' }))

    expect(
      await screen.findByText('직접 추가한 S1E49 회차를 지웠다'),
    ).toBeInTheDocument()
    expect(recorder.to(deletePath, 'DELETE')).toHaveLength(1)
    expect(screen.getByText('48화 · 시즌 1')).toBeInTheDocument()
  })

  it('케이스 153 — TMDB 회차라 지울 수 없다(409)면 문구를 보이고 작품을 다시 읽는다', async () => {
    await addEpisode(APOTHECARY, {
      seasonNumber: 1,
      episodeNumber: 49,
      runtimeSec: 1500,
      titleKo: null,
      titleEn: null,
      airDate: null,
    })
    server.use(
      http.delete('*/v1/cowatch-titles/:id/episodes/:episodeId', () =>
        problem(409, 'cowatch-episode-not-deletable'),
      ),
    )
    const { user } = await renderStep1()
    await goToPage(user, 3)
    const reads = titleReads()

    await user.click(screen.getByRole('button', { name: '49화 지우기' }))
    await user.click(
      within(await screen.findByRole('dialog')).getByRole('button', {
        name: '지우기',
      }),
    )

    expect(
      await screen.findByText('TMDB 회차는 지울 수 없다. 화면을 새로 읽었다'),
    ).toBeInTheDocument()
    await waitFor(() => expect(titleReads()).toBe(reads + 1))
  })
})

describe('다시 받기와 번호 (SD-38·LD-16)', () => {
  it('케이스 150 — 다시 받기가 409 겹침이면 막대 아래 겹친 회차 목록을 보이고 실패 배너는 없다', async () => {
    server.use(
      http.post('*/v1/cowatch-titles/:id/tmdb-refresh', () =>
        problem(409, 'cowatch-episode-number-conflict', {
          conflicts: [
            {
              seasonNumber: 1,
              episodeNumber: 48,
              episodes: [
                {
                  cowatchEpisodeId: episodeId(48),
                  tmdbSeasonNumber: 1,
                  tmdbEpisodeNumber: 48,
                },
                {
                  cowatchEpisodeId: null,
                  tmdbSeasonNumber: 1,
                  tmdbEpisodeNumber: 49,
                },
              ],
            },
          ],
        }),
      ),
    )
    const { user } = await renderStep1()

    await user.click(screen.getByRole('button', { name: 'TMDB 다시 받기' }))

    const list = await screen.findByRole('list', { name: '겹친 회차' })
    expect(within(list).getByRole('listitem').textContent).toBe(
      'S1E48: 통산 48화 약사의 혼잣말 48화 (TMDB S1E48) · 새 TMDB 회차 (TMDB S1E49)',
    )
    expect(screen.getByText('번호가 겹쳐 저장하지 않았다')).toBeInTheDocument()
    expect(screen.queryByText(/^마지막 수집 실패/)).toBeNull()
  })

  it('케이스 151 — 그룹을 고른 뒤 다시 받기는 TMDB 원래 번호로 대조해 새 회차·빠짐이 없다', async () => {
    await setTmdbEpisodeGroup(APOTHECARY, SEASONS)
    const { user } = await renderStep1()

    await user.click(screen.getByRole('button', { name: 'TMDB 다시 받기' }))

    expect(
      await screen.findByText(
        '새 회차 없음 · TMDB에서 빠짐 없음 · 돌아옴 없음',
      ),
    ).toBeInTheDocument()
    expect(screen.getByText('48화 · 시즌 2개')).toBeInTheDocument()
    expect(screen.queryByText('TMDB에서 빠짐', { selector: 'span' })).toBeNull()
  })
})

describe('영화 (SD-32)', () => {
  it('케이스 152 — 영화 작품의 ①에는 시즌 나누기·회차 추가·행 번호·지우기가 없고 #28을 부르지 않는다', async () => {
    await renderStep1(40, '벼랑 위의 포뇨')

    expect(screen.queryByRole('button', { name: '시즌 나누기' })).toBeNull()
    expect(screen.queryByRole('button', { name: '회차 추가' })).toBeNull()
    expect(screen.queryByRole('button', { name: '1화 번호' })).toBeNull()
    expect(screen.queryByRole('button', { name: '1화 지우기' })).toBeNull()
    expect(recorder.to('/tmdb-episode-groups')).toHaveLength(0)
  })
})
