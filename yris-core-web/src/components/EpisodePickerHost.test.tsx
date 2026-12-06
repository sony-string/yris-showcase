import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 회차 선택 모달 실물 (FDH-100 · SPEC-FDH-26-episode-dialog §4 케이스 1~11 · ED-g Figma 정합).
 *
 * 페이지 통합으로 검증한다 — 카드 '가이드 보기'가 셸 호스트(EpisodePickerHost)의 실물 모달을
 * 열고(E-f), 확정은 CTA("이 회차 기준으로 가이드 보기")가 하며, navigate는 소비자 몫이다(ED-c).
 * 기본 목: 작품 축 2시즌 × 12화.
 */

/** 비로그인 확정 + 목록 착지 + 첫 카드의 '가이드 보기'로 실물 모달을 연다. */
async function openDialogFromList() {
  useAuthStore.getState().clear()
  const rendered = await renderApp({ initialPath: '/anime' })
  await screen.findAllByRole('article')
  const user = userEvent.setup()
  const trigger = screen.getAllByRole('button', { name: '가이드 보기' })[0]
  await waitFor(() => expect(trigger).toBeEnabled())
  await user.click(trigger)
  const dialog = await screen.findByRole('dialog')
  return { ...rendered, user, dialog }
}

describe('EpisodePickerHost', () => {
  it('가이드 보기가 모달을 즉시 열고 작품 컨텍스트와 시즌·회차 셀렉트를 보인다 (#1·#2·#3·ED-g·ED-h)', async () => {
    const { dialog } = await openDialogFromList()
    // 작품 컨텍스트 — 커버·제목·기준 위치 라벨·안내문(ED-h · Figma EpisodeModal)
    expect(
      await within(dialog).findByRole('heading', { name: '강철의 연금술사' }),
    ).toBeInTheDocument()
    expect(within(dialog).getByText('가이드 기준 위치')).toBeInTheDocument()
    // 이력 없음 → 초기 문맥 {1,1}
    expect(within(dialog).getByLabelText('시즌')).toHaveValue('1')
    expect(within(dialog).getByLabelText('회차')).toHaveValue('1')
    // 회차 옵션은 번호만 — 제목을 싣지 않는다(ED-g — C-1 스포일러-세이프)
    const episodeOptions = within(dialog)
      .getAllByRole('option')
      .map((option) => option.textContent)
    expect(episodeOptions).toContain('4화')
    expect(episodeOptions.every((text) => !text?.includes('마차'))).toBe(true)
  })

  it('커버 없는 작품으로 열면 모달 커버 칸에 「커버 준비 중」 자리표시가 서고 폼은 그대로 동작한다 (ED-h)', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            {
              animeId: 1,
              title: '강철의 연금술사',
              coverAssetUrl: null,
              genreCode: null,
              totalEpisodes: null,
              recentView: null,
            },
          ],
        }),
      ),
    )
    const { dialog } = await openDialogFromList()

    expect(
      await within(dialog).findByRole('heading', { name: '강철의 연금술사' }),
    ).toBeInTheDocument()
    expect(within(dialog).getByText('커버 준비 중')).toBeInTheDocument()
    expect(dialog.querySelector('img')).toBeNull()
    // 표지 칸은 그대로 남는다(240px — sm:w-60)
    expect(
      within(dialog).getByText('커버 준비 중').closest('.sm\\:w-60'),
    ).not.toBeNull()
    expect(await within(dialog).findByLabelText('회차')).toHaveValue('1')
  })

  it('시즌·회차를 고르고 CTA로 확정하면 정규형 가이드 URL로 이동한다 (#2)', async () => {
    const { dialog, user, router } = await openDialogFromList()
    await within(dialog).findByLabelText('시즌')
    await user.selectOptions(within(dialog).getByLabelText('시즌'), '2')
    await user.selectOptions(within(dialog).getByLabelText('회차'), '5')
    await user.click(
      within(dialog).getByRole('button', {
        name: '이 회차 기준으로 가이드 보기',
      }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/1/guide/2/5'),
    )
  })

  it('현재 회차가 초기 선택 문맥으로 표시된다 (#10 — 가이드 헤더의 회차 변경)', async () => {
    useAuthStore.getState().clear()
    const user = userEvent.setup()
    await renderApp({ initialPath: '/anime/501/guide/2/3' })
    await user.click(await screen.findByRole('button', { name: '회차 변경' }))
    const dialog = await screen.findByRole('dialog')
    // current {2,3} — 시즌 2·3화가 선택된 채 열린다.
    await waitFor(() =>
      expect(within(dialog).getByLabelText('시즌')).toHaveValue('2'),
    )
    expect(within(dialog).getByLabelText('회차')).toHaveValue('3')
  })

  it('닫기는 null 해소라 라우팅이 없다 (#11 — FR-6 무동작)', async () => {
    const { dialog, user, router } = await openDialogFromList()
    await within(dialog).findByLabelText('시즌')
    await user.click(within(dialog).getByRole('button', { name: '닫기' }))
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(router.state.location.pathname).toBe('/anime')
  })

  it('단일 시즌 작품은 시즌 셀렉트를 생략한다 (#4)', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/episodes', () =>
        HttpResponse.json({
          seasons: [
            {
              seasonNumber: 1,
              episodes: [
                { episodeNumber: 1, title: null },
                { episodeNumber: 2, title: null },
              ],
            },
          ],
        }),
      ),
    )
    const { dialog } = await openDialogFromList()
    expect(await within(dialog).findByLabelText('회차')).toBeInTheDocument()
    expect(within(dialog).queryByLabelText('시즌')).not.toBeInTheDocument()
  })

  it('조회 실패면 모달을 유지한 채 오류와 재시도를 보인다 (#6)', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/episodes',
        () => new HttpResponse(null, { status: 500 }),
        { once: true },
      ),
    )
    const { dialog, user } = await openDialogFromList()
    expect(
      await within(dialog).findByText('회차 목록을 불러오지 못했어요'),
    ).toBeInTheDocument()
    // 서버 복구(once 목 소진) 후 재시도 → 셀렉트 렌더, 모달 유지
    await user.click(within(dialog).getByRole('button', { name: '다시 시도' }))
    expect(await within(dialog).findByLabelText('시즌')).toBeInTheDocument()
  })

  it('회차가 하나도 없으면 회차 없음 안내를 보인다 (BE B5 대응)', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/episodes', () =>
        HttpResponse.json({ seasons: [] }),
      ),
    )
    const { dialog } = await openDialogFromList()
    expect(
      await within(dialog).findByText('선택할 수 있는 회차가 없어요'),
    ).toBeInTheDocument()
  })

  it('닫고 다시 열면 staleTime 안에서는 재조회하지 않는다 (#7)', async () => {
    const requested: string[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.url.includes('/episodes')) requested.push(request.url)
    })
    try {
      const { dialog, user } = await openDialogFromList()
      await within(dialog).findByLabelText('시즌')
      expect(requested).toHaveLength(1)
      await user.click(within(dialog).getByRole('button', { name: '닫기' }))
      await waitFor(() =>
        expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
      )
      await user.click(
        screen.getAllByRole('button', { name: '가이드 보기' })[0],
      )
      const reopened = await screen.findByRole('dialog')
      await within(reopened).findByLabelText('시즌')
      expect(requested).toHaveLength(1)
    } finally {
      server.events.removeAllListeners('request:start')
    }
  })

  it('메인 큐레이션 카드의 가이드 보기도 같은 모달을 연다 (ED-i)', async () => {
    useAuthStore.getState().clear()
    const { router } = await renderApp({ initialPath: '/' })
    const user = userEvent.setup()
    const triggers = await screen.findAllByRole('button', {
      name: /가이드 보기/,
    })
    await user.click(triggers[0])
    const dialog = await screen.findByRole('dialog')
    await within(dialog).findByLabelText('시즌')
    await user.selectOptions(within(dialog).getByLabelText('회차'), '3')
    await user.click(
      within(dialog).getByRole('button', {
        name: '이 회차 기준으로 가이드 보기',
      }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toMatch(
        /^\/anime\/\d+\/guide\/1\/3$/,
      ),
    )
  })
})
