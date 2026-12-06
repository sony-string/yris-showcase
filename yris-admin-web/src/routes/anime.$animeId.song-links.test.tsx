import { beforeEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetSongLinkMocks } from '@/mocks/song-link-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 삽입곡 링크 탭 — 목록 표시·자리 배지·잔량 계수·좁히기 (SPEC-FDH-141-web 케이스 1~15·31).
 *
 * 조작(곡 저장·판정·회수)은 형제 파일이 진다. 이 파일이 보는 것은 **받은 배열 위의 계산**뿐이다
 * — 그 계산이 서버를 다시 부르지 않는다는 사실까지 포함해서다.
 *
 * 기본 목(`song-link-handlers`)이 곧 계약 예시라 대부분의 케이스가 그 위에서 선다.
 */

const TAB_PATH = '/anime/23/song-links'

const songTable = () => screen.getByRole('table', { name: '삽입곡 목록' })
const rowOf = (name: RegExp) => within(songTable()).getByRole('row', { name })

async function expand(name: RegExp) {
  await userEvent.click(
    within(rowOf(name)).getByRole('button', { name: '펼치기' }),
  )
}

describe('<AnimeSongLinksPage /> 목록 표시', () => {
  beforeEach(() => {
    resetSongLinkMocks()
  })

  it('서버 순서 그대로 — 등록 실패 항목 머리, 곡은 통산 오름차순이다', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })

    const rows = within(
      await screen.findByRole('table', { name: '삽입곡 목록' }),
    )
      .getAllByRole('row')
      .slice(1) // 머리글 행 제외
    const titles = rows.map(
      (row) => within(row).getAllByRole('cell')[0].textContent,
    )
    expect(titles.slice(0, 5)).toEqual([
      "Angel's Ladder",
      'Sailing Day',
      'Utae! Jingle Bell',
      'Memories',
      'We Are!',
    ])
  })

  it('곡 행은 가수·종류·회차 범위 두 축·등록 방식을 보인다', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    // 원 표기와 저장값이 나란히 — 파싱 결과를 눈으로 대조하는 두 축이다(케이스 2).
    const weAre = rowOf(/We Are!/)
    expect(weAre).toHaveTextContent('Hiroshi Kitadani')
    expect(weAre).toHaveTextContent('오프닝')
    expect(weAre).toHaveTextContent('1-47, 1000')
    expect(weAre).toHaveTextContent('1화~1000화')

    // 사람 입력 곡은 등록 방식이 표기로 선다.
    expect(rowOf(/Bink's Sake/)).toHaveTextContent('사람 입력')
  })

  it('등록 실패 항목은 사유 셋이 갈려 보이고 자리 배지가 없다(케이스 3)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    expect(rowOf(/Angel's Ladder/)).toHaveTextContent('종류를 못 읽음')
    expect(rowOf(/Sailing Day/)).toHaveTextContent('회차 표기 파싱 실패')
    expect(rowOf(/Utae! Jingle Bell/)).toHaveTextContent('없는 번호')
    expect(
      within(rowOf(/Sailing Day/)).queryByText(/YouTube ·/),
    ).not.toBeInTheDocument()
    expect(
      within(rowOf(/Sailing Day/)).getByRole('button', { name: '수정' }),
    ).toBeInTheDocument()
  })

  it('모르는 종류값은 원값 그대로 보이고 행이 죽지 않는다(케이스 4)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    expect(rowOf(/Moonlight Serenade/)).toHaveTextContent('character-song')
  })

  it('자리 배지 — 사용 중·소화 대기·원본 삭제됨·링크 없음·기한 지남이 판정대로 선다(케이스 5)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    expect(rowOf(/We Are!/)).toHaveTextContent('YouTube · 사용 중')
    expect(rowOf(/We Are!/)).toHaveTextContent('Spotify · 링크 없음 · 후보 2')
    expect(rowOf(/Believe/)).toHaveTextContent('YouTube · 소화 대기')
    expect(rowOf(/Moonlight Serenade/)).toHaveTextContent(
      'YouTube · 원본 삭제됨',
    )
    expect(rowOf(/Memories/)).toHaveTextContent('확인 기한 지남')
  })

  it('확인 실패는 기한 지남과 다른 배지다 — 죽음으로 읽히지 않는다(케이스 6)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await expand(/Moonlight Serenade/)
    const spotify = await screen.findByRole('region', {
      name: 'Moonlight Serenade Spotify 자리',
    })
    expect(
      within(spotify).getByText('확인 실패 — 원본 삭제 아님'),
    ).toBeInTheDocument()
  })

  it('펼치면 후보만 점수순으로 — 반려됨·수기 대기 행은 그리지 않는다(케이스 7)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await expand(/We Are!/)
    const youtube = await screen.findByRole('region', {
      name: 'We Are! YouTube 자리',
    })
    // 후보 1건(6.2)만 목록에 선다 — 반려(3.1)·수기 대기 행이 그려지면 이 검사가 깨진다.
    expect(within(youtube).getByText('점수 6.2')).toBeInTheDocument()
    expect(within(youtube).queryByText('점수 3.1')).not.toBeInTheDocument()
  })

  it('원본이 삭제된 자리는 승인 조작 없이 주소 입력만 연다(케이스 8)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await expand(/Moonlight Serenade/)
    const youtube = await screen.findByRole('region', {
      name: 'Moonlight Serenade YouTube 자리',
    })
    expect(
      within(youtube).queryByRole('button', { name: '승인' }),
    ).not.toBeInTheDocument()
    expect(within(youtube).getByText('주소 직접 입력')).toBeInTheDocument()
  })

  it('사람 입력 곡에 링크가 하나도 없으면 재수집 대기다 — 승인·수기 유도가 없다(케이스 9)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await expand(/Bink's Sake/)
    const youtube = await screen.findByRole('region', {
      name: "Bink's Sake YouTube 자리",
    })
    expect(
      within(youtube).getByText(/재수집 대기 — 다음 수집 잡이/),
    ).toBeInTheDocument()
    expect(
      within(youtube).queryByText('주소 직접 입력'),
    ).not.toBeInTheDocument()
    expect(
      within(youtube).queryByRole('button', { name: '승인' }),
    ).not.toBeInTheDocument()
  })

  it('플랫폼 강등이면 Spotify 자리에 수기 모드 안내가 선다(케이스 10)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await expand(/Memories/)
    const spotify = await screen.findByRole('region', {
      name: 'Memories Spotify 자리',
    })
    expect(
      within(spotify).getByText(/Spotify 접근이 차단돼/),
    ).toBeInTheDocument()
    const youtube = screen.getByRole('region', {
      name: 'Memories YouTube 자리',
    })
    expect(
      within(youtube).queryByText(/Spotify 접근이 차단돼/),
    ).not.toBeInTheDocument()
  })

  it('잔량 3갈래와 기한 지남을 구분해 센다(케이스 11)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    const summary = screen.getByText(/처리 대상 —/)
    expect(summary).toHaveTextContent('곡 등록 실패 3')
    expect(summary).toHaveTextContent('링크 없는 자리 7')
    expect(summary).toHaveTextContent('원본 삭제됨 1')
    expect(summary).toHaveTextContent('확인 기한 지남 1')
  })

  it('처리 대상이 0건이면 남은 대상 없음을 보인다(케이스 12)', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/songs', () =>
        HttpResponse.json({
          items: [
            {
              animeId: 23,
              title: 'Covered',
              kind: 'OP',
              artist: '',
              startOrdinal: 1,
              endOrdinal: 12,
              episodeRange: '1-12',
              provenance: 'collected',
              issue: null,
              actorName: null,
              songKey: '23:music-releases:covered',
              slots: {
                youtube: {
                  links: [
                    {
                      linkId: '00000000-0000-4000-8000-000000000901',
                      platform: 'youtube',
                      url: 'https://youtu.be/a',
                      matchScore: 7.5,
                      status: 'approved',
                      lastVerifiedAt: '2026-08-30T17:35:45Z',
                      verifyDueAt: '2026-09-20T17:35:45Z',
                      verifyState: 'ok',
                      platformDegraded: false,
                    },
                  ],
                  pending: null,
                },
                spotify: {
                  links: [],
                  pending: { commandType: 'song_link_confirm', url: null },
                },
              },
            },
          ],
        }),
      ),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    expect(screen.getByText('남은 처리 대상이 없습니다')).toBeInTheDocument()
  })

  it('처리 필요만을 켜면 3갈래 행만 남는다(케이스 13)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    await userEvent.click(screen.getByRole('button', { name: '처리 필요만' }))

    // Believe는 두 자리 모두 소화 대기라 3갈래가 아니다 — 처리 필요만에서 빠진다.
    expect(
      within(songTable()).queryByRole('row', { name: /Believe/ }),
    ).not.toBeInTheDocument()
    expect(rowOf(/Memories/)).toBeInTheDocument()
    expect(rowOf(/Sailing Day/)).toBeInTheDocument()
  })

  it('필터와 검색이 함께 걸리고 추가 요청이 없다(케이스 14)', async () => {
    let listRequests = 0
    server.use(
      http.get('*/v1/anime/:animeId/songs', () => {
        listRequests += 1
        return HttpResponse.json({
          items: [
            {
              animeId: 23,
              title: "Bink's Sake",
              kind: 'insert',
              artist: 'Straw Hat Pirates',
              startOrdinal: 380,
              endOrdinal: 380,
              episodeRange: '380',
              provenance: 'manual',
              issue: null,
              actorName: '김민우',
              songKey: '23:music-releases:binks-sake',
              slots: {
                youtube: { links: [], pending: null },
                spotify: { links: [], pending: null },
              },
            },
            {
              animeId: 23,
              title: 'Memories',
              kind: 'ED',
              artist: 'Maki Otsuki',
              startOrdinal: 1,
              endOrdinal: 30,
              episodeRange: '1-30',
              provenance: 'collected',
              issue: null,
              actorName: null,
              songKey: '23:music-releases:memories',
              slots: {
                youtube: { links: [], pending: null },
                spotify: { links: [], pending: null },
              },
            },
          ],
        })
      }),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('table', { name: '삽입곡 목록' })
    const requestsAfterLoad = listRequests

    await userEvent.click(
      screen.getByRole('button', { name: '사람이 넣은 곡' }),
    )
    await userEvent.type(
      screen.getByRole('searchbox', { name: '곡명 · 가수 검색' }),
      'straw',
    )

    expect(rowOf(/Bink's Sake/)).toBeInTheDocument()
    expect(
      within(songTable()).queryByRole('row', { name: /Memories/ }),
    ).not.toBeInTheDocument()
    // 좁히기는 이미 받은 배열 위의 계산이다 — 네트워크가 돌지 않는다(ARCH §6 LD-2).
    expect(listRequests).toBe(requestsAfterLoad)
  })

  it('좁히기 상태는 주소가 복원하고, 어긋난 값은 기본값으로 접힌다(케이스 15)', async () => {
    await renderAppWithSession({
      initialPath: `${TAB_PATH}?filter=issue&q=sailing`,
    })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    expect(screen.getByRole('button', { name: /등록 실패/ })).toHaveAttribute(
      'aria-pressed',
      'true',
    )
    expect(rowOf(/Sailing Day/)).toBeInTheDocument()
    expect(
      within(songTable()).queryByRole('row', { name: /Memories/ }),
    ).not.toBeInTheDocument()
  })

  it('어긋난 필터 값은 기본값으로 접히고 화면이 산다(케이스 15)', async () => {
    // 손으로 고친 값은 기본값으로 접힌다 — 화면이 죽는 대신 「전체」로 돌아간다.
    await renderAppWithSession({ initialPath: `${TAB_PATH}?filter=xxx` })
    await screen.findByRole('table', { name: '삽입곡 목록' })

    expect(rowOf(/Memories/)).toBeVisible()
    expect(screen.getByRole('button', { name: '전체' })).toHaveAttribute(
      'aria-pressed',
      'true',
    )
  })

  it('곡 0건과 필터 결과 0건의 문면이 다르다(케이스 31)', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/songs', () =>
        HttpResponse.json({ items: [] }),
      ),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    expect(
      await screen.findByText(
        '수집된 곡이 없습니다 — 직접 등록으로 시작하세요',
      ),
    ).toBeInTheDocument()
  })

  it('필터 결과가 0건이면 조건 문면이 선다(케이스 31)', async () => {
    await renderAppWithSession({
      initialPath: `${TAB_PATH}?q=없는곡`,
    })
    expect(
      await screen.findByText('조건에 맞는 곡이 없습니다'),
    ).toBeInTheDocument()
  })
})
