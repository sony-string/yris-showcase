import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { guideAnime } from '@/mocks/handlers'
import { givenAnonymous, givenSignedIn, renderGuide } from '@/test/chat-page'
import ko from '@/locales/ko.json'

/**
 * 가이드 히어로 좋아요 (SPEC-FDH-401 §9 · §11 케이스 30~32). 숫자는 없고 `aria-pressed`가 상태다.
 */

const ANIME_ID = guideAnime.animeId
const likeWrites: string[] = []

beforeEach(() => {
  likeWrites.length = 0
  server.events.on('request:start', ({ request }) => {
    if (request.url.includes('/like') && request.method !== 'GET') {
      likeWrites.push(`${request.method} ${new URL(request.url).pathname}`)
    }
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

async function likeButton() {
  const button = await screen.findByRole('button', { name: ko['guide.like'] })
  await waitFor(() => expect(button).toBeEnabled())
  return button
}

describe('가이드 좋아요', () => {
  it('케이스 30 — 비회원이 안 누른 상태에서 누르면 즉시 aria-pressed=true · PUT /v1/visitors/anime/{id}/like', async () => {
    givenAnonymous()
    await renderGuide()
    const button = await likeButton()
    expect(button).toHaveAttribute('aria-pressed', 'false')

    await userEvent.setup().click(button)

    expect(button).toHaveAttribute('aria-pressed', 'true')
    await waitFor(() =>
      expect(likeWrites).toStrictEqual([
        `PUT /v1/visitors/anime/${ANIME_ID}/like`,
      ]),
    )
  })

  it('케이스 31 — PUT 429면 aria-pressed=false로 돌아온다', async () => {
    server.use(
      http.put(
        '*/v1/visitors/anime/:animeId/like',
        () => new HttpResponse(null, { status: 429 }),
      ),
    )
    givenAnonymous()
    await renderGuide()
    const button = await likeButton()

    await userEvent.setup().click(button)

    await waitFor(() => expect(button).toHaveAttribute('aria-pressed', 'false'))
    expect(likeWrites).toHaveLength(1)
  })

  it('케이스 32 — 로그인 상태에서 누르면 PUT /v1/anime/{id}/like', async () => {
    givenSignedIn()
    await renderGuide()
    const button = await likeButton()

    await userEvent.setup().click(button)

    expect(button).toHaveAttribute('aria-pressed', 'true')
    await waitFor(() =>
      expect(likeWrites).toStrictEqual([`PUT /v1/anime/${ANIME_ID}/like`]),
    )
  })

  it('연달아 누르면 잠그지 않고, 오가던 요청이 끝난 뒤 마지막 상태만 한 번 더 보낸다', async () => {
    let release: () => void = () => {}
    server.use(
      http.put('*/v1/visitors/anime/:animeId/like', async () => {
        await new Promise<void>((resolve) => {
          release = resolve
        })
        return new HttpResponse(null, { status: 204 })
      }),
    )
    givenAnonymous()
    await renderGuide()
    const button = await likeButton()
    const user = userEvent.setup()

    await user.click(button)
    await user.click(button)
    await user.click(button)
    await user.click(button)
    expect(button).toHaveAttribute('aria-pressed', 'false')
    expect(likeWrites).toStrictEqual([
      `PUT /v1/visitors/anime/${ANIME_ID}/like`,
    ])

    release()

    await waitFor(() =>
      expect(likeWrites).toStrictEqual([
        `PUT /v1/visitors/anime/${ANIME_ID}/like`,
        `DELETE /v1/visitors/anime/${ANIME_ID}/like`,
      ]),
    )
    expect(button).toHaveAttribute('aria-pressed', 'false')
  })
})
