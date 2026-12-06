import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetSongLinkMocks } from '@/mocks/song-link-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 삽입곡 링크 탭 — 곡 폼(즉시 반영 층)과 링크 판정(적재 층) (SPEC-FDH-141-web 케이스 16~27·29·30).
 *
 * 재확인 기록(케이스 28)은 없다 — 요청 세부가 계약 개정(SD-10) 반영 대기다(§2 동결).
 */

const TAB_PATH = '/anime/23/song-links'

const songTable = () => screen.getByRole('table', { name: '삽입곡 목록' })
const rowOf = (name: RegExp) => within(songTable()).getByRole('row', { name })

async function open(name: RegExp, button: string) {
  await userEvent.click(
    within(rowOf(name)).getByRole('button', { name: button }),
  )
}

function songForm() {
  return screen.getByRole('region', { name: '곡 편집' })
}

async function panelOf(name: string) {
  return await screen.findByRole('region', { name })
}

describe('<AnimeSongLinksPage /> 곡 폼 — 즉시 반영 층', () => {
  beforeEach(() => {
    resetSongLinkMocks()
  })

  /** 초기값이 useState라 remount 없이는 안 갈린다 — key가 빠지면 이전 곡 값이 남은 채
   * 저장돼 (작품, 곡명) upsert가 엉뚱한 곡을 고친다(실사용 보고 회귀). */
  it('폼을 닫지 않고 다른 행의 수정을 이어 누르면 초기값이 그 행으로 갈아끼워진다', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await open(/Memories/, '수정')
    expect(screen.getByLabelText('곡명')).toHaveValue('Memories')

    await open(/We Are!/, '수정')
    expect(screen.getByLabelText('곡명')).toHaveValue('We Are!')
    expect(screen.getByLabelText('가수')).toHaveValue('Hiroshi Kitadani')

    // 직접 등록으로 갈아타도 이전 곡 값이 남지 않는다.
    await userEvent.click(screen.getByRole('button', { name: '곡 직접 등록' }))
    expect(screen.getByLabelText('곡명')).toHaveValue('')
  })

  it('수정(등록 실패 항목 포함)·직접 등록이 같은 폼이고 초기값만 다르다(케이스 16)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await open(/Sailing Day/, '수정')
    expect(screen.getByLabelText('곡명')).toHaveValue('Sailing Day')
    await userEvent.click(screen.getByRole('button', { name: '닫기' }))

    await open(/Memories/, '수정')
    expect(screen.getByLabelText('곡명')).toHaveValue('Memories')
    expect(screen.getByLabelText('가수')).toHaveValue('Maki Otsuki')
    await userEvent.click(screen.getByRole('button', { name: '닫기' }))

    await userEvent.click(screen.getByRole('button', { name: '곡 직접 등록' }))
    expect(screen.getByLabelText('곡명')).toHaveValue('')
  })

  it('회차 범위 칸에 받는 형태 힌트가 상시 보인다(케이스 17)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await userEvent.click(screen.getByRole('button', { name: '곡 직접 등록' }))
    expect(
      within(songForm()).getByText('받는 형태: 7 · 1-47 · 100- · 1-47, 1000'),
    ).toBeInTheDocument()
  })

  it('계약이 형태를 거부하면 계약 문면이 실리고 재시도 수단이 없다(케이스 18·30)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    // 실패 항목 초기값의 회차 범위가 "第1話～第47話" — 그대로 저장하면 계약이 거부한다.
    await open(/Sailing Day/, '수정')
    await userEvent.click(
      screen.getByRole('button', { name: '저장 — 즉시 반영' }),
    )

    const alert = await within(songForm()).findByRole('alert')
    expect(alert).toHaveTextContent('회차 범위 해석 불가')
    expect(alert).toHaveTextContent('N · N-M · N- · 쉼표 다구간')
    expect(
      within(songForm()).queryByRole('button', { name: '다시 시도' }),
    ).not.toBeInTheDocument()
  })

  it('등록 실패 항목 수정 저장이 성공하면 즉시 반영 표시와 재조회로 곡 행·자리 2개가 선다(케이스 19)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await open(/Sailing Day/, '수정')
    const range = screen.getByLabelText('회차 범위')
    await userEvent.clear(range)
    await userEvent.type(range, '1-47')
    await userEvent.click(
      screen.getByRole('button', { name: '저장 — 즉시 반영' }),
    )

    expect(
      await within(songForm()).findByText('즉시 반영됐습니다'),
    ).toBeInTheDocument()
    await waitFor(() => {
      expect(rowOf(/Sailing Day/)).toHaveTextContent('YouTube · 링크 없음')
    })
    expect(rowOf(/Sailing Day/)).not.toHaveTextContent('등록 실패')
  })

  it('맞는 값이 없으면 닫는 것으로 끝난다 — 항목은 잔존한다(케이스 20)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await open(/Utae! Jingle Bell/, '수정')
    await userEvent.click(screen.getByRole('button', { name: '닫기' }))

    expect(
      screen.queryByRole('region', { name: '곡 편집' }),
    ).not.toBeInTheDocument()
    expect(rowOf(/Utae! Jingle Bell/)).toHaveTextContent('등록 실패')
  })

  it('곡명이 비면 저장이 잠긴다', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await userEvent.click(screen.getByRole('button', { name: '곡 직접 등록' }))
    expect(
      screen.getByRole('button', { name: '저장 — 즉시 반영' }),
    ).toBeDisabled()
  })
})

describe('<AnimeSongLinksPage /> 링크 판정 — 적재 층', () => {
  beforeEach(() => {
    resetSongLinkMocks()
  })

  async function expandMemories() {
    await userEvent.click(
      within(rowOf(/Memories/)).getByRole('button', { name: '펼치기' }),
    )
    return await panelOf('Memories YouTube 자리')
  }

  it('승인이 성공하면 소화 대기 표시·적재 판정·다음 잡 안내가 선다(케이스 21)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    const panel = await expandMemories()
    await userEvent.click(
      within(panel).getAllByRole('button', { name: '승인' })[0],
    )

    expect(
      await within(panel).findByText(/가이드 반영은 다음 증분 잡 소화 후/),
    ).toBeInTheDocument()
    // 재조회가 자리를 소화 대기로 세운다 — 적재한 판정(승인)이 함께 보인다.
    expect(await within(panel).findByText('승인 적재됨')).toBeInTheDocument()
    expect(
      within(panel).getByText(/이 자리에 판정이 적재돼 있습니다/),
    ).toBeInTheDocument()
  })

  it('반려는 사유 입력 없이 전송되고 성공 시 대기가 선다(케이스 22)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    const panel = await expandMemories()
    await userEvent.click(
      within(panel).getAllByRole('button', { name: '반려' })[0],
    )

    expect(await within(panel).findByText('반려 적재됨')).toBeInTheDocument()
  })

  it('수기 URL은 서버와 같은 규칙으로 저장 전에 막힌다 — 요청이 없다(케이스 23)', async () => {
    let manualRequests = 0
    server.use(
      http.put('*/v1/anime/:animeId/songs/:songKey/links/:platform', () => {
        manualRequests += 1
        return new HttpResponse(null, { status: 200 })
      }),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await userEvent.click(
      within(rowOf(/Memories/)).getByRole('button', { name: '펼치기' }),
    )
    const spotify = await panelOf('Memories Spotify 자리')
    const input = within(spotify).getByLabelText('주소 직접 입력')

    // 허용 밖 호스트.
    await userEvent.type(input, 'https://example.com/track/1')
    await userEvent.click(
      within(spotify).getByRole('button', { name: '수기 등록' }),
    )
    expect(
      within(spotify).getByText(/youtube\.com·youtu\.be·open\.spotify\.com/),
    ).toBeInTheDocument()

    // spotify 자리에 YouTube 주소 — 플랫폼 어긋남도 같은 거절이다.
    await userEvent.clear(input)
    await userEvent.type(input, 'https://youtu.be/abc')
    await userEvent.click(
      within(spotify).getByRole('button', { name: '수기 등록' }),
    )
    expect(
      within(spotify).getByText(/자리의 플랫폼과 맞게/),
    ).toBeInTheDocument()

    expect(manualRequests).toBe(0)
  })

  it('소화 대기 자리는 승인·반려·수기가 잠기고 회수만 열린다(케이스 24)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await userEvent.click(
      within(rowOf(/Believe/)).getByRole('button', { name: '펼치기' }),
    )
    const youtube = await panelOf('Believe YouTube 자리')

    expect(within(youtube).getByRole('button', { name: '승인' })).toBeDisabled()
    expect(within(youtube).getByRole('button', { name: '반려' })).toBeDisabled()
    expect(
      within(youtube).queryByLabelText('주소 직접 입력'),
    ).not.toBeInTheDocument()
    expect(
      within(youtube).getByRole('button', { name: '판정 회수' }),
    ).toBeEnabled()

    // 수기 신규 대기 자리는 적재해 둔 주소가 함께 보인다.
    const spotify = await panelOf('Believe Spotify 자리')
    expect(
      within(spotify).getByText(
        /수기 등록 대기 — https:\/\/open\.spotify\.com/,
      ),
    ).toBeInTheDocument()
  })

  it('잠금 전 스냅샷에서 적재해 409가 오면 안내하고 목록을 다시 읽는다(케이스 25)', async () => {
    let listRequests = 0
    server.use(
      http.post('*/v1/anime/:animeId/songs/links/:linkId/approve', () =>
        HttpResponse.json(
          {
            type: 'judgment-pending',
            title: 'judgment-pending',
            status: 409,
            detail: 'slot already has an open judgment command',
          },
          { status: 409 },
        ),
      ),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })
    // 응답은 기본 목이 계속 내고, 여기서는 재조회가 실제로 나가는지만 센다(핸들러 통과).
    server.use(
      http.get('*/v1/anime/:animeId/songs', () => {
        listRequests += 1
        return undefined
      }),
    )

    const panel = await expandMemories()
    await userEvent.click(
      within(panel).getAllByRole('button', { name: '승인' })[0],
    )

    expect(
      await screen.findByText('이 자리에 이미 판정이 걸려 있습니다'),
    ).toBeInTheDocument()
    await waitFor(() => expect(listRequests).toBeGreaterThan(0))
  })

  it('회수가 성공하면 자리가 판정 전 상태로 돌아간다(케이스 26)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await userEvent.click(
      within(rowOf(/Believe/)).getByRole('button', { name: '펼치기' }),
    )
    const youtube = await panelOf('Believe YouTube 자리')
    await userEvent.click(
      within(youtube).getByRole('button', { name: '판정 회수' }),
    )

    expect(
      await within(youtube).findByText(/판정을 회수했습니다/),
    ).toBeInTheDocument()
    await waitFor(() => {
      expect(
        within(youtube).getByRole('button', { name: '승인' }),
      ).toBeEnabled()
    })
    expect(
      within(youtube).queryByRole('button', { name: '판정 회수' }),
    ).not.toBeInTheDocument()
  })

  it('이미 소화된 회수는 재승인 안내와 함께 목록을 다시 읽는다(케이스 27)', async () => {
    server.use(
      http.delete(
        '*/v1/anime/:animeId/songs/:songKey/links/:platform/commands',
        () =>
          HttpResponse.json(
            {
              type: 'command-consumed',
              title: 'command-consumed',
              status: 409,
              detail: 'the command was consumed by a job',
            },
            { status: 409 },
          ),
      ),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await userEvent.click(
      within(rowOf(/Believe/)).getByRole('button', { name: '펼치기' }),
    )
    const youtube = await panelOf('Believe YouTube 자리')
    await userEvent.click(
      within(youtube).getByRole('button', { name: '판정 회수' }),
    )

    expect(
      await within(youtube).findByText(
        '이미 소화된 판정입니다 — 바꾸려면 다른 후보를 승인하세요',
      ),
    ).toBeInTheDocument()
  })

  it('due 링크에서 재확인을 기록하면 확인 1회 뒤 기한 지남 표시가 사라진다(케이스 28)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    const panel = await expandMemories()
    expect(within(panel).getAllByText('확인 기한 지남').length).toBeGreaterThan(
      0,
    )
    await userEvent.click(
      within(panel).getByRole('button', { name: '재확인 기록' }),
    )
    // 즉시 쓰기라 확인을 한 번 거친다 — 기록 즉시 기한이 재설정되고 되돌릴 수 없다(FR-12).
    await userEvent.click(await screen.findByRole('button', { name: '기록' }))

    expect(
      await within(panel).findByText(
        '재확인을 기록했습니다 — 재검증 기한이 재설정됩니다',
      ),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(
        within(panel).queryByText('확인 기한 지남'),
      ).not.toBeInTheDocument(),
    )
  })

  it('기한 지남 자리에 사망 직접 기록 조작이 없다 — 주소 입력 경로만이다(케이스 29)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    const panel = await expandMemories()
    // 배지가 자리 요약과 후보 행 양쪽에 선다 — 존재만 본다.
    expect(within(panel).getAllByText('확인 기한 지남').length).toBeGreaterThan(
      0,
    )
    // 재확인 기록(FR-12)은 있지만 사망을 사람이 직접 기록하는 조작은 없다 — removed 전이는
    // 파이프라인 재검증 소유다(US-4.2). 대체는 주소 직접 입력 경로 그대로다.
    expect(
      within(panel).queryByRole('button', { name: /사망|삭제 기록|제거 기록/ }),
    ).not.toBeInTheDocument()
    expect(within(panel).getByLabelText('주소 직접 입력')).toBeInTheDocument()
  })

  it('일시 장애(503)는 재시도 수단을 낸다 — 거부와 갈린다(케이스 30)', async () => {
    server.use(
      http.delete(
        '*/v1/anime/:animeId/songs/:songKey/links/:platform/commands',
        () =>
          HttpResponse.json(
            {
              type: 'upstream-unavailable',
              title: 'upstream-unavailable',
              status: 503,
              detail: 'connection refused',
            },
            { status: 503 },
          ),
      ),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await userEvent.click(
      within(rowOf(/Believe/)).getByRole('button', { name: '펼치기' }),
    )
    const youtube = await panelOf('Believe YouTube 자리')
    await userEvent.click(
      within(youtube).getByRole('button', { name: '판정 회수' }),
    )

    const alert = await within(youtube).findByRole('alert')
    expect(alert).toHaveTextContent('잠시 후 다시 시도해 주세요')
    expect(
      within(alert).getByRole('button', { name: '다시 시도' }),
    ).toBeInTheDocument()
  })
})
