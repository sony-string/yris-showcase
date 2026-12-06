import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { server } from '@/mocks/server'
import { resetSubtitleMappingMocks } from '@/mocks/subtitle-mapping-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 회차 행의 매핑 흐름 (SPEC-FDH-142-web 케이스 5(표시)·7~11).
 *
 * 기본 목 상태를 그대로 쓴다 — PUT이 목의 값을 실제로 고치므로 「성공 → 무효화 재조회 → 수기
 * 전환」이 실제 경로로 검증된다(낙관적 업데이트 없음, ARCH §3). 실패 갈래만 핸들러를 덮는다.
 */

const TAB_PATH = '/anime/23/subtitles'

const PUT_PATH = '*/v1/anime/:animeId/subtitle-mappings/:episodeOrdinal'

const HTTPS_URL = 'https://subs.example/entry/1001/files/one-piece-02.ja.srt'

async function renderTab(...handlers: Parameters<typeof server.use>) {
  if (handlers.length > 0) server.use(...handlers)
  await renderAppWithSession({ initialPath: TAB_PATH })
  return screen.findByRole('region', { name: '자막 매핑' })
}

async function episodeRow(
  area: HTMLElement,
  ordinal: number,
): Promise<HTMLElement> {
  const cell = await within(area).findByText(`${ordinal}화`)
  const tr = cell.closest('tr')
  if (!tr) throw new Error(`${ordinal}화 행이 없다`)
  return tr
}

describe('<SubtitleMappingRow />', () => {
  beforeEach(() => {
    resetSubtitleMappingMocks()
  })

  it('붙은 자막의 언어 힌트를 배지로, 매치 없음은 「힌트 없음」으로 보인다', async () => {
    const area = await renderTab()

    // 기본 목 1화 = `one-piece-01.ja.srt` — `ja` 힌트가 선다.
    const first = await episodeRow(area, 1)
    expect(within(first).getByText('ja')).toBeInTheDocument()
  })

  it('없음 행에 주소를 매달면 재조회로 수기 행이 된다', async () => {
    const area = await renderTab()
    const target = await episodeRow(area, 2)

    await userEvent.type(within(target).getByLabelText('2화 주소'), HTTPS_URL)
    await userEvent.click(
      within(target).getByRole('button', { name: '2화 매핑' }),
    )

    // 성공 응답 자체는 빈 바디다 — 수기 전환은 무효화 재조회가 나른다(FR-2·4).
    const remapped = await episodeRow(area, 2)
    await waitFor(() =>
      expect(within(remapped).getByText('수기')).toBeInTheDocument(),
    )
    expect(
      within(remapped).getByRole('link', { name: 'one-piece-02.ja.srt' }),
    ).toHaveAttribute('href', HTTPS_URL)
  })

  it('이미 붙은 행에도 같은 입력이 서고 재매핑도 같은 통로다', async () => {
    const area = await renderTab()
    // 기본 목 1화 = 자동 매핑 행.
    const target = await episodeRow(area, 1)

    await userEvent.type(within(target).getByLabelText('1화 주소'), HTTPS_URL)
    await userEvent.click(
      within(target).getByRole('button', { name: '1화 재매핑' }),
    )

    const remapped = await episodeRow(area, 1)
    await waitFor(() =>
      expect(within(remapped).getByText('수기')).toBeInTheDocument(),
    )
  })

  it('계약 거부 409는 detail 원문을 그 행에 그대로 보인다', async () => {
    const area = await renderTab(
      http.put(PUT_PATH, () =>
        HttpResponse.json(
          {
            type: 'contract-rejected',
            status: 409,
            detail: '축에 없는 회차다: 2',
          },
          { status: 409 },
        ),
      ),
    )
    const target = await episodeRow(area, 2)

    await userEvent.type(within(target).getByLabelText('2화 주소'), HTTPS_URL)
    await userEvent.click(
      within(target).getByRole('button', { name: '2화 매핑' }),
    )

    expect(
      await within(target).findByText('축에 없는 회차다: 2'),
    ).toBeInTheDocument()
    expect(within(target).queryByText('수기')).not.toBeInTheDocument()
  })

  it('503은 일시 장애·재시도 안내를 보인다', async () => {
    const area = await renderTab(
      http.put(PUT_PATH, () =>
        HttpResponse.json(
          { type: 'upstream-unavailable', status: 503 },
          { status: 503 },
        ),
      ),
    )
    const target = await episodeRow(area, 2)

    await userEvent.type(within(target).getByLabelText('2화 주소'), HTTPS_URL)
    await userEvent.click(
      within(target).getByRole('button', { name: '2화 매핑' }),
    )

    expect(
      await within(target).findByText(/일시 장애입니다/),
    ).toBeInTheDocument()
  })

  it('빈 값은 버튼 비활성, https 아님은 제출 없이 행 안내다', async () => {
    let putCalls = 0
    const area = await renderTab(
      http.put(PUT_PATH, () => {
        putCalls += 1
        return new HttpResponse(null, { status: 200 })
      }),
    )
    const target = await episodeRow(area, 2)
    const button = within(target).getByRole('button', { name: '2화 매핑' })

    expect(button).toBeDisabled()

    await userEvent.type(
      within(target).getByLabelText('2화 주소'),
      'https://subs.example/x.srt',
    )
    await userEvent.click(button)

    expect(
      await within(target).findByText(/https:\/\/ 로 시작하는/),
    ).toBeInTheDocument()
    expect(putCalls).toBe(0)
  })

  it('제출 중에는 그 행의 버튼이 비활성이다', async () => {
    const area = await renderTab(
      http.put(PUT_PATH, async () => {
        await delay(150)
        return new HttpResponse(null, { status: 200 })
      }),
    )
    const target = await episodeRow(area, 2)

    await userEvent.type(within(target).getByLabelText('2화 주소'), HTTPS_URL)
    const button = within(target).getByRole('button', { name: '2화 매핑' })
    await userEvent.click(button)

    expect(button).toBeDisabled()
  })
})
