import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { QueryClient } from '@tanstack/react-query'
import { http, HttpResponse } from 'msw'
import { discordQueryOptions } from '@/api/discord'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 헤더 디스코드 아이콘(SPEC-FDH-404 §4 케이스 23~25) — 네비 칸이 아니라 오른쪽 그룹(검색 다음, 언어 선택 앞)의 아이콘이다.
 */

const INVITE_URL = 'https://discord.gg/abc'

function givenInvite(inviteUrl: string | null) {
  server.use(http.get('*/v1/discord', () => HttpResponse.json({ inviteUrl })))
}

/** 조회가 끝날 때까지 — 끝난 뒤에도 아이콘이 없는지 봐야 「아직」과 「없음」이 갈린다. */
async function settledDiscord(queryClient: QueryClient) {
  await waitFor(() =>
    expect(
      queryClient.getQueryState(discordQueryOptions().queryKey)?.status,
    ).not.toBe('pending'),
  )
}

function banner() {
  return within(screen.getByRole('banner'))
}

function discordClicks() {
  return (window.dataLayer ?? []).flatMap((entry) =>
    (entry as { event?: string }).event === 'discord_click'
      ? [(entry as { event_params: unknown }).event_params]
      : [],
  )
}

describe('헤더 디스코드 아이콘', () => {
  it('조회가 링크 문자열이면 헤더에 새 탭으로 여는 디스코드 링크가 하나 있고 네비 칸은 아니다', async () => {
    givenInvite(INVITE_URL)
    await renderApp({ initialPath: '/' })

    const links = await banner().findAllByRole('link', {
      name: ko['nav.discord'],
    })
    expect(links).toHaveLength(1)
    const [discord] = links
    expect(discord).toHaveAttribute('href', INVITE_URL)
    expect(discord).toHaveAttribute('target', '_blank')
    expect(discord).toHaveAttribute('rel', 'noopener noreferrer')
    expect(discord).toHaveAttribute('title', ko['nav.discord'])
    expect(
      within(banner().getByRole('navigation')).queryByRole('link', {
        name: ko['nav.discord'],
      }),
    ).not.toBeInTheDocument()
  })

  it.each([
    ['null', () => givenInvite(null)],
    [
      '500',
      () =>
        server.use(
          http.get(
            '*/v1/discord',
            () => new HttpResponse(null, { status: 500 }),
          ),
        ),
    ],
  ])('조회가 %s이면 디스코드 링크가 없다', async (_, given) => {
    given()
    const { queryClient } = await renderApp({ initialPath: '/' })
    await settledDiscord(queryClient)

    expect(
      banner().queryByRole('link', { name: ko['nav.discord'] }),
    ).not.toBeInTheDocument()
  })

  it('조회 중에는 디스코드 링크가 없다', async () => {
    server.use(http.get('*/v1/discord', () => new Promise<never>(() => {})))
    await renderApp({ initialPath: '/' })

    expect(
      banner().getByRole('link', { name: ko['nav.cowatch'] }),
    ).toBeInTheDocument()
    expect(
      banner().queryByRole('link', { name: ko['nav.discord'] }),
    ).not.toBeInTheDocument()
  })

  it('영어 화면에는 디스코드 링크가 없다', async () => {
    givenInvite(INVITE_URL)
    const { queryClient } = await renderApp({
      initialPath: '/',
      language: 'en',
    })
    await settledDiscord(queryClient)

    expect(
      banner().queryByRole('link', { name: 'Discord' }),
    ).not.toBeInTheDocument()
  })

  it('디스코드 아이콘을 누르면 dataLayer에 discord_click {click_from: header}가 남는다', async () => {
    const user = userEvent.setup()
    givenInvite(INVITE_URL)
    await renderApp({ initialPath: '/' })

    await user.click(
      await banner().findByRole('link', { name: ko['nav.discord'] }),
    )

    expect(discordClicks()).toEqual([{ click_from: 'header' }])
  })
})
