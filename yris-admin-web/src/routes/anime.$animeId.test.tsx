import { describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import { fetchAnimeSearch } from '@/api/anime'
import { WORKSPACE_TABS } from '@/lib/workspace-tabs'

/**
 * 작품 워크스페이스 탭 네비게이션 (SPEC-FDH-134-workspace-nav §4 케이스 1~19).
 *
 * 활성 표시는 TanStack `Link`가 붙이는 `aria-current="page"`로 관측한다 — 조형이 아니라
 * 접근성 트리를 보므로 색·치수가 바뀌어도 이 파일은 그대로 성립한다(§4 15).
 *
 * 새로고침은 해당 URL에서 라우터를 새로 만들어 렌더하는 것으로 대신한다 — 활성 표시의 원천이
 * 현재 URL 하나뿐이라 그 경로가 실제 새로고침과 같은 입력을 만든다(§4 3·4).
 *
 * `autoCodeSplitting`이 켜져 있어 라우트 컴포넌트는 청크로 따로 온다. 이동 뒤 화면 내용을
 * 보는 단언은 전부 `findBy*`다(§4 5·6).
 *
 * 예시 식별자는 BE 픽스처와 맞춘다 — **21은 제목 보유, 34는 `title_ko` 미확보**다(§4 7-1).
 */

/** 시안 제목을 실은 정상 응답. 5필드를 모두 채운다 — 목이 곧 계약 예시다. */
const HEADER_21 = {
  animeId: 21,
  titleKo: '별빛 수집가',
  titleNative: '星の蒐集家',
  titleRomaji: 'Hoshi no Shuushuuka',
  titleEnglish: 'The Stargazers',
}

/** 한국어 제목만 비어 있는 작품. 나머지 3축은 실려 온다 — 폴백 금지의 시험대다(케이스 17). */
const HEADER_34_WITHOUT_KO = {
  animeId: 34,
  titleKo: null,
  titleNative: '灯台のむこう',
  titleRomaji: 'Toudai no Mukou',
  titleEnglish: 'Beyond the Lighthouse',
}

const TAB_LABELS = WORKSPACE_TABS.map((tab) => tab.label)

/** 상수의 라우터 경로 리터럴을 실제 주소로 바꾼다 — 기대 경로의 원천도 상수 하나다. */
function tabPath(to: string, animeId: number) {
  return to.replace('$animeId', String(animeId))
}

function tabBar() {
  return screen.getByRole('navigation', { name: '작품 워크스페이스 탭' })
}

function tabLink(label: string) {
  return within(tabBar()).getByRole('link', { name: label })
}

/**
 * 오버라이드가 삼키면 안 되는 형제 경로를 흘려보낸다.
 *
 * `server.use()`가 얹는 핸들러는 목록 **앞**에 붙어, `handlers.ts`가 «자리가 계약»으로 지켜 둔
 * `search`·`registered` 두 리터럴보다 먼저 선다(§3 49·49-1). 숫자가 아닌 세그먼트에서
 * `undefined`를 돌려주면 MSW가 다음 일치 핸들러로 넘겨 그 계약이 유지된다.
 */
function fallThroughUnlessAnimeId(segment: unknown): boolean {
  return /^\d+$/.test(String(segment))
}

/** 헤더 조회 응답을 통째로 갈아 끼운다(§3 51). */
function serveHeader(body: Record<string, unknown>, status = 200) {
  server.use(
    http.get('*/v1/anime/:animeId', ({ params }) =>
      fallThroughUnlessAnimeId(params.animeId)
        ? HttpResponse.json(body, { status })
        : undefined,
    ),
  )
}

/** 헤더 조회가 실제로 나간 작품 식별자를 순서대로 모은다. */
function recordHeaderRequests() {
  const requested: string[] = []
  server.use(
    http.get('*/v1/anime/:animeId', ({ params }) => {
      if (!fallThroughUnlessAnimeId(params.animeId)) return undefined
      requested.push(String(params.animeId))
      return HttpResponse.json({
        ...HEADER_21,
        animeId: Number(params.animeId),
      })
    }),
  )
  return requested
}

describe('작품 워크스페이스 탭 네비게이션', () => {
  it('탭 14개를 PRD 순서·이름 그대로 보이고 라벨 밖의 글자를 붙이지 않는다', async () => {
    await renderAppWithSession({ initialPath: '/anime/21/overviews' })

    const labels = within(tabBar())
      .getAllByRole('link')
      .map((link) => link.textContent)

    // 배지·건수·아이콘이 붙었다면 라벨과 문자열이 어긋난다(FR-9 · US-1 AC6).
    expect(labels).toStrictEqual(TAB_LABELS)
  })

  it('탭 14개를 차례로 눌러 전부 자기 주소에 도달한다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: '/anime/21/overviews',
    })

    for (const tab of WORKSPACE_TABS) {
      await userEvent.click(tabLink(tab.label))

      await waitFor(() => {
        expect(router.state.location.pathname).toBe(tabPath(tab.to, 21))
      })
      if (tab.to === '/anime/$animeId/overviews') {
        // 개요 탭은 실화면이다 — 라벨 h1 대신, 히어로가 로딩·오류·확정 어느 상태에서든
        // 세우는 「작품 요약」 영역으로 도달을 본다.
        expect(
          await screen.findByRole('region', { name: '작품 요약' }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/blocks/views') {
        // 블록 뷰도 실화면이 앉았다(FDH-168) — 축 바가 어느 선택 상태에서든 서므로
        // 「검수 축」으로 도달을 본다.
        expect(
          await screen.findByRole('region', { name: '검수 축' }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/facts') {
        // 사실 목록은 FDH-138 실화면이다(SD-16 개정) — 조회 상태와 무관하게 서는 「사실만 반영」
        // 발주 막대로 도달을 본다.
        expect(
          await screen.findByRole('region', { name: '사실만 반영' }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/blocks/settings') {
        // 블록 노출 설정도 실화면이 앉았다(FDH-145) — 조회 상태와 무관하게 서는
        // 「노출 구성 개요」로 도달을 본다.
        expect(
          await screen.findByRole('region', { name: '노출 구성 개요' }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/episodes') {
        // 작품 회차 메타도 실화면이 앉았다(FDH-139) — 영역 셋 중 제일 먼저 서는
        // 「작품 제목」으로 도달을 본다.
        expect(
          await screen.findByRole('region', { name: '작품 제목' }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/glossaries') {
        // 글로서리도 실화면이 앉았다(FDH-140) — 조회 상태와 무관하게 서는
        // 「표기 등재」 영역으로 도달을 본다.
        expect(
          await screen.findByRole('region', { name: '표기 등재' }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/reveals') {
        // 공개 회차도 실화면이다 — 조회 상태와 무관하게 서는 탭 라벨 이름의 영역으로 도달을 본다.
        expect(
          await screen.findByRole('region', { name: tab.label }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/characters') {
        // 등장인물도 실화면이다(FDH-369) — 조회 상태와 무관하게 서는 탭 라벨 이름의 영역으로 도달을 본다.
        expect(
          await screen.findByRole('region', { name: tab.label }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/song-links') {
        // 삽입곡 링크도 실화면이 앉았다(FDH-141) — 조회 상태와 무관하게 서는
        // 탭 라벨 이름의 영역으로 도달을 본다(라벨은 같은 상수에서 온다 — SD-7).
        expect(
          await screen.findByRole('region', { name: tab.label }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/activities') {
        // 활동 기록도 실화면이 앉았다(FDH-210) — 조회 상태와 무관하게 서는
        // 탭 라벨 이름의 영역으로 도달을 본다(라벨은 같은 상수에서 온다).
        expect(
          await screen.findByRole('region', { name: tab.label }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/subtitles') {
        // 자막 매핑도 실화면이 앉았다(FDH-142) — 로딩·오류·정상이 같은 머리를 쓰는
        // 「자막 매핑」 영역으로 도달을 본다.
        expect(
          await screen.findByRole('region', { name: '자막 매핑' }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/publish') {
        // 작품 게시도 실화면이 앉았다(FDH-146) — 패널 둘 중 먼저 서는 「게시 대상」으로 본다.
        expect(
          await screen.findByRole('region', { name: '게시 대상' }),
        ).toBeInTheDocument()
        continue
      }
      if (tab.to === '/anime/$animeId/enrichments') {
        // 보강 후보도 실화면이 앉았다(FDH-143) — 조회 상태와 무관하게 서는
        // 탭 라벨 이름의 영역으로 도달을 본다(라벨은 같은 상수에서 온다).
        expect(
          await screen.findByRole('region', { name: tab.label }),
        ).toBeInTheDocument()
        continue
      }
      expect(
        await screen.findByRole('heading', { level: 1, name: tab.label }),
      ).toBeInTheDocument()
    }
  })

  it('현재 보고 있는 탭 하나만 활성으로 표시한다', async () => {
    await renderAppWithSession({ initialPath: '/anime/21/blocks/views' })

    expect(tabLink('블록 뷰')).toHaveAttribute('aria-current', 'page')
    for (const label of TAB_LABELS.filter((other) => other !== '블록 뷰')) {
      expect(tabLink(label)).not.toHaveAttribute('aria-current')
    }
  })

  it('사실 목록 경로에서는 사실 목록 탭 하나만 활성이다', async () => {
    await renderAppWithSession({
      initialPath: '/anime/21/facts',
    })

    expect(tabLink('사실 목록')).toHaveAttribute('aria-current', 'page')
    for (const label of TAB_LABELS.filter((other) => other !== '사실 목록')) {
      expect(tabLink(label)).not.toHaveAttribute('aria-current')
    }
  })

  it('2단 경로로 진입해도 그 탭 하나만 활성이다', async () => {
    await renderAppWithSession({ initialPath: '/anime/21/blocks/settings' })

    expect(tabLink('블록 노출 설정')).toHaveAttribute('aria-current', 'page')
    // 같은 `blocks/` 아래 형제라 접두사 판정이 새면 여기가 먼저 깨진다(SD-8).
    expect(tabLink('블록 뷰')).not.toHaveAttribute('aria-current')
  })

  it('탭을 옮겨도 탭바가 그대로 남고 제목을 다시 조회하지 않는다', async () => {
    const requested = recordHeaderRequests()
    await renderAppWithSession({ initialPath: '/anime/21/overviews' })
    expect(await screen.findByText('별빛 수집가')).toBeInTheDocument()
    // «있다»가 아니라 «같은 노드다»를 본다 — 탭마다 자기 탭바를 그리는 구조(LD-1 기각 ②)로
    // 되돌아가도 존재 단언은 그대로 통과하기 때문이다(SPEC §2 «탭 이동과 주소» 2항).
    const mounted = tabBar()

    await userEvent.click(tabLink('글로서리'))
    expect(
      await screen.findByRole('region', { name: '표기 등재' }),
    ).toBeInTheDocument()
    expect(tabBar()).toBe(mounted)

    await userEvent.click(tabLink('자막 매핑'))
    expect(
      await screen.findByRole('region', { name: '자막 매핑' }),
    ).toBeInTheDocument()
    expect(tabBar()).toBe(mounted)

    // 레이아웃 매치가 유지돼 같은 키의 캐시를 읽는다 — 전환마다 나갔다면 3이다(NFR-2).
    expect(requested).toStrictEqual(['21'])
    expect(screen.getByText('별빛 수집가')).toBeInTheDocument()
  })

  it('탭 주소에서 라우터를 새로 만들어 렌더해도 그 탭이 열리고 활성이다', async () => {
    await renderAppWithSession({ initialPath: '/anime/21/subtitles' })

    expect(
      await screen.findByRole('region', { name: '자막 매핑' }),
    ).toBeInTheDocument()
    expect(tabLink('자막 매핑')).toHaveAttribute('aria-current', 'page')
  })

  it('뒤로가기 하면 직전 탭으로 돌아가고 활성 표시도 따라 옮겨진다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: '/anime/21/overviews',
    })

    await userEvent.click(tabLink('글로서리'))
    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime/21/glossaries')
    })

    await act(async () => {
      router.history.back()
    })

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime/21/overviews')
    })
    expect(tabLink('작품 개요')).toHaveAttribute('aria-current', 'page')
    expect(tabLink('글로서리')).not.toHaveAttribute('aria-current')
  })

  it('다른 작품의 탭 주소로 진입하면 그 작품의 화면이 열린다', async () => {
    const requested = recordHeaderRequests()
    const { router } = await renderAppWithSession({
      initialPath: '/anime/34/blocks/settings',
    })

    expect(
      await screen.findByRole('region', { name: '노출 구성 개요' }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/anime/34/blocks/settings')
    // 21이 아니라 34를 물었다는 것이 «같은 작품 유지»의 관측 지점이다(US-2 AC3).
    expect(requested).toStrictEqual(['34'])
  })

  it('탭 없이 작품 주소로 진입하면 첫 탭으로 보낸다', async () => {
    const { router } = await renderAppWithSession({ initialPath: '/anime/21' })

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime/21/overviews')
    })
    // 개요 탭은 자리표시자가 아니라 실화면이다 — 도착 확인은 히어로가 어느 상태에서든
    // 세우는 「작품 요약」 영역으로 한다.
    expect(
      await screen.findByRole('region', { name: '작품 요약' }),
    ).toBeInTheDocument()
    expect(tabLink('작품 개요')).toHaveAttribute('aria-current', 'page')
  })

  it('작품 메뉴 라벨과 한국어 제목을 보인다', async () => {
    await renderAppWithSession({ initialPath: '/anime/21/overviews' })

    expect(screen.getByText('작품 메뉴')).toBeInTheDocument()
    expect(await screen.findByText('별빛 수집가')).toBeInTheDocument()
  })

  it('제목 조회가 늦으면 탭바와 탭 14개를 먼저 세우고 제목 자리만 비운다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId', async () => {
        await delay('infinite')
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/21/overviews' })

    expect(within(tabBar()).getAllByRole('link')).toHaveLength(14)
    expect(screen.getByText('작품 메뉴')).toBeInTheDocument()
    expect(
      screen.getByRole('status', { name: '작품 제목 불러오는 중' }),
    ).toBeInTheDocument()
    expect(screen.queryByText('별빛 수집가')).not.toBeInTheDocument()
  })

  it('한국어 제목이 없으면 제목 자리에 작품 식별자를 보인다', async () => {
    serveHeader(HEADER_34_WITHOUT_KO)

    await renderAppWithSession({ initialPath: '/anime/34/overviews' })

    expect(await screen.findByText('작품 #34')).toBeInTheDocument()
  })

  it('한국어 제목이 공백뿐이어도 없는 값과 같이 본다', async () => {
    serveHeader({ ...HEADER_34_WITHOUT_KO, titleKo: '   ' })

    await renderAppWithSession({ initialPath: '/anime/34/overviews' })

    expect(await screen.findByText('작품 #34')).toBeInTheDocument()
  })

  it('한국어 제목이 없어도 로마자·영문·원제를 대신 쓰지 않는다', async () => {
    serveHeader(HEADER_34_WITHOUT_KO)

    await renderAppWithSession({ initialPath: '/anime/34/overviews' })

    expect(await screen.findByText('작품 #34')).toBeInTheDocument()
    for (const other of [
      HEADER_34_WITHOUT_KO.titleRomaji,
      HEADER_34_WITHOUT_KO.titleEnglish,
      HEADER_34_WITHOUT_KO.titleNative,
    ]) {
      expect(screen.queryByText(other)).not.toBeInTheDocument()
    }
  })

  it('계약에 없던 필드가 더 실려 와도 제목을 그대로 보인다', async () => {
    serveHeader({ ...HEADER_21, titleKoProvenance: 'manual' })

    await renderAppWithSession({ initialPath: '/anime/21/overviews' })

    expect(await screen.findByText('별빛 수집가')).toBeInTheDocument()
  })

  it.each([
    { status: 404, type: 'anime-not-found' },
    { status: 500, type: 'internal-error' },
  ])(
    'HTTP $status 로 제목 조회가 실패해도 탭바가 남고 탭 이동이 된다',
    async ({ status, type }) => {
      serveHeader({ type, title: type, status }, status)
      const { router } = await renderAppWithSession({
        initialPath: '/anime/21/overviews',
      })

      expect(
        await screen.findByText('제목을 불러오지 못했습니다'),
      ).toBeInTheDocument()
      expect(within(tabBar()).getAllByRole('link')).toHaveLength(14)

      await userEvent.click(tabLink('작품 게시'))

      await waitFor(() => {
        expect(router.state.location.pathname).toBe('/anime/21/publish')
      })
      // 작품 게시는 실화면이 앉았다(FDH-146) — 라벨 h1 대신 「게시 대상」 패널로 도달을 본다.
      expect(
        await screen.findByRole('region', { name: '게시 대상' }),
      ).toBeInTheDocument()
    },
  )

  it('식별자가 양의 정수가 아니면 조회를 보내지 않고 공통 404를 보인다', async () => {
    const requested = recordHeaderRequests()

    await renderAppWithSession({ initialPath: '/anime/abc/overviews' })

    expect(requested).toStrictEqual([])
    expect(
      screen.getByRole('heading', {
        level: 1,
        name: '페이지를 찾을 수 없습니다',
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '작품 대시보드로 이동' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('navigation', { name: '어드민 전역 메뉴' }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('navigation', { name: '작품 워크스페이스 탭' }),
    ).not.toBeInTheDocument()
  })

  it('탭 없이 잘못된 식별자로 들어오면 첫 탭으로 보내기 전에 404가 난다', async () => {
    const requested = recordHeaderRequests()

    const { router } = await renderAppWithSession({ initialPath: '/anime/abc' })

    // 리다이렉트가 먼저 뛰면 주소가 `/anime/abc/overviews`로 늘어난 뒤에야 404가 난다 —
    // `replace`라 사용자가 친 주소는 히스토리에도 남지 않는다.
    expect(router.state.location.pathname).toBe('/anime/abc')
    expect(requested).toStrictEqual([])
    expect(
      screen.getByRole('heading', {
        level: 1,
        name: '페이지를 찾을 수 없습니다',
      }),
    ).toBeInTheDocument()
  })

  it('헤더 목을 덮어써도 검색·등록 목록 조회는 자기 핸들러가 답한다', async () => {
    recordHeaderRequests()

    // `server.use()`가 얹은 경로 변수 핸들러는 목록 앞에 붙어 `search`·`registered` 두 리터럴을
    // 가릴 수 있다 — `handlers.ts`가 배열 순서로 지킨 «자리가 계약»을 되돌리는 자리다(§3 49-1).
    const result = await fetchAnimeSearch('spy')

    expect(result.items).toContainEqual({
      animeId: 23,
      displayTitle: '스파이 패밀리',
      isOpened: true,
      coverUrl: null,
    })
  })

  it('정적 경로 /anime/manage 는 작품 상세로 새지 않는다', async () => {
    await renderAppWithSession({ initialPath: '/anime/manage' })

    expect(
      await screen.findByRole('heading', { level: 1, name: '작품 관리' }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('navigation', { name: '작품 워크스페이스 탭' }),
    ).not.toBeInTheDocument()
  })

  it('자리표시자에 적히는 이름은 탭바 라벨과 같은 상수에서 온다', async () => {
    await renderAppWithSession({ initialPath: '/anime/21/overviews' })

    for (const tab of WORKSPACE_TABS) {
      // 개요·블록 뷰·사실 목록·블록 노출 설정·작품 회차 메타·글로서리·공개 회차·등장인물·삽입곡
      // 링크·자막 매핑·작품 게시·활동 기록·보강 후보는 실화면이 앉아 자리표시자가 없다 — 이 검사는
      // 남은 자리표시자들 몫이다.
      if (
        tab.to === '/anime/$animeId/overviews' ||
        tab.to === '/anime/$animeId/blocks/views' ||
        tab.to === '/anime/$animeId/facts' ||
        tab.to === '/anime/$animeId/blocks/settings' ||
        tab.to === '/anime/$animeId/episodes' ||
        tab.to === '/anime/$animeId/glossaries' ||
        tab.to === '/anime/$animeId/reveals' ||
        tab.to === '/anime/$animeId/characters' ||
        tab.to === '/anime/$animeId/song-links' ||
        tab.to === '/anime/$animeId/subtitles' ||
        tab.to === '/anime/$animeId/publish' ||
        tab.to === '/anime/$animeId/activities' ||
        tab.to === '/anime/$animeId/enrichments'
      ) {
        continue
      }

      const link = tabLink(tab.label)
      // 클릭 뒤 재렌더를 타므로 라벨 문자열을 지금 떠 둔다.
      const labelOnTab = link.textContent
      await userEvent.click(link)

      const heading = await screen.findByRole('heading', {
        level: 1,
        name: tab.label,
      })
      // 화면 두 곳이 같은 문자열을 쓴다 — 원천이 갈리면 여기가 먼저 깨진다(LD-2).
      expect(heading).toHaveTextContent(labelOnTab ?? '')
    }
  })
})
