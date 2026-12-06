import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetBlockLayoutMocks } from '@/mocks/block-layout-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 블록 노출 설정 화면 (SPEC-FDH-145-admin-web 케이스 1~31).
 *
 * 편집본이 화면에만 있는 설계라 검증도 화면째 띄워서 한다 — 「서버로 나갔는가」와 「편집분이
 * 살아 있는가」가 이 슬라이스의 핵심이고, 둘 다 컴포넌트 하나만 보면 알 수 없다.
 *
 * 서버 상태는 MSW 목이 든다(`mocks/block-layout-handlers`). 목이 계약 예시라 실패 응답도 목을
 * 갈아 만든다.
 */

const ANIME_ID = 23
const PATH = `/anime/${ANIME_ID}/blocks/settings`

/** 목 기본값이 든 작품 구성 — 회차별 요약·인물 관계도·최근 타임라인 3종이 나가고 있다. */
const PUBLISHED = ['회차별 요약', '인물 관계도', '최근 타임라인']

function selectedArea() {
  return screen.getByRole('list', { name: '선택된 블록' })
}

function unselectedArea() {
  return screen.getByRole('region', { name: '선택되지 않은 블록' })
}

/** 선택 묶음의 줄 순서 — 순서 검증은 체크박스가 아니라 목록 순서로 본다. */
function selectedOrder() {
  return within(selectedArea())
    .getAllByRole('listitem')
    .map((row) => row.textContent ?? '')
}

async function renderScreen(path = PATH) {
  const result = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('region', { name: '선택되지 않은 블록' })
  return result
}

/** 요청이 나갔는지 세는 감시자 — 「편집 중에는 아무것도 안 나간다」가 이 슬라이스의 계약이다. */
function countRequests(predicate: (request: Request) => boolean) {
  const counter = { value: 0 }
  const listener = ({ request }: { request: Request }) => {
    if (predicate(request)) counter.value += 1
  }
  server.events.on('request:start', listener)
  return {
    counter,
    stop: () => server.events.removeListener('request:start', listener),
  }
}

beforeEach(() => {
  resetBlockLayoutMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('블록 목록', () => {
  /** 케이스 1 — 구성이 없는 작품. */
  it('구성이 없으면 선택 묶음이 비고 미선택 묶음에 10종이 전부 선다', async () => {
    server.use(
      http.get(`*/v1/anime/${ANIME_ID}/block-layout`, () =>
        HttpResponse.json({
          publishedAt: null,
          blocks: blockRows([]),
        }),
      ),
    )

    await renderScreen()

    expect(within(unselectedArea()).getAllByRole('checkbox')).toHaveLength(10)
    expect(within(selectedArea()).queryAllByRole('checkbox')).toHaveLength(0)
    expect(screen.getByText('반영됨')).toBeInTheDocument()
  })

  /** 케이스 2 — 미생성 블록은 고를 수 없고 그 사유가 자리에 적힌다. */
  it('미생성 블록은 체크가 막히고 「생성 안 됨」이 붙는다', async () => {
    await renderScreen()

    const deduction = within(unselectedArea()).getByRole('checkbox', {
      name: '증거/추론 보드',
    })
    expect(deduction).toBeDisabled()
    expect(
      within(unselectedArea()).getAllByText(/생성 안 됨/).length,
    ).toBeGreaterThan(0)
  })

  /** 케이스 4 — 「고르지 않았다」와 「고를 수 없다」는 다르다. */
  it('생성됐지만 고르지 않은 블록은 체크할 수 있고 「생성됨」이 붙는다', async () => {
    await renderScreen()

    const clueBoard = within(unselectedArea()).getByRole('checkbox', {
      name: '단서 정리',
    })
    expect(clueBoard).toBeEnabled()
    expect(
      within(unselectedArea()).getAllByText('생성됨').length,
    ).toBeGreaterThan(0)
  })

  /** 케이스 3 — 이 화면은 검수 축을 들이지 않는다. */
  it('검수 상태와 위험 신호가 이 화면에 없다', async () => {
    await renderScreen()

    // 셸의 사이드바에 「검수 큐」가, 탭바에 「검수 큐 목록」이 있으므로 이 화면 영역만 본다.
    const main = screen.getByRole('main')
    const tabBar = screen.getByRole('navigation', {
      name: '작품 워크스페이스 탭',
    })
    const inScreen = (pattern: RegExp) =>
      within(main)
        .queryAllByText(pattern)
        .filter((element) => !tabBar.contains(element))
    expect(inScreen(/검수/)).toStrictEqual([])
    expect(inScreen(/위험/)).toStrictEqual([])
    expect(inScreen(/승인/)).toStrictEqual([])
  })
})

describe('선택과 순서', () => {
  /** 케이스 5 — 체크하면 선택 묶음 맨 뒤로 간다. */
  it('체크한 블록이 선택 묶음 맨 뒤에 붙는다', async () => {
    const user = userEvent.setup()
    await renderScreen()

    await user.click(
      within(unselectedArea()).getByRole('checkbox', { name: '단서 정리' }),
    )

    expect(selectedOrder().at(-1)).toContain('단서 정리')
    expect(selectedOrder()).toHaveLength(4)
  })

  /** 케이스 6 — 체크를 풀면 남은 블록의 자리 번호가 다시 매겨진다. */
  it('체크를 풀면 미선택 묶음으로 돌아가고 번호가 다시 매겨진다', async () => {
    const user = userEvent.setup()
    await renderScreen()

    await user.click(
      within(selectedArea()).getByRole('checkbox', { name: '인물 관계도' }),
    )

    const rows = selectedOrder()
    expect(rows).toHaveLength(2)
    expect(rows[0]).toContain('1')
    expect(rows[1]).toContain('2')
    expect(rows[1]).toContain('최근 타임라인')
    expect(
      within(unselectedArea()).getByRole('checkbox', { name: '인물 관계도' }),
    ).toBeEnabled()
  })

  /** 케이스 8 · 10 — 화살표 한 칸. 마우스 없이 키보드만으로도 같은 결과에 닿는다. */
  it('위 화살표가 앞 블록과 자리를 바꾼다', async () => {
    const user = userEvent.setup()
    await renderScreen()

    await user.click(screen.getByRole('button', { name: '인물 관계도 위로' }))

    expect(selectedOrder()[0]).toContain('인물 관계도')
    expect(selectedOrder()[1]).toContain('회차별 요약')
  })

  it('키보드만으로 순서를 바꾼다', async () => {
    const user = userEvent.setup()
    await renderScreen()

    const upArrow = screen.getByRole('button', { name: '최근 타임라인 위로' })
    upArrow.focus()
    await user.keyboard('{Enter}')

    expect(selectedOrder()[1]).toContain('최근 타임라인')
  })

  /** 케이스 9 — 경계에서는 아무 일도 하지 않는다. */
  it('맨 위 블록의 위 화살표는 눌리지 않는다', async () => {
    await renderScreen()

    expect(
      screen.getByRole('button', { name: '회차별 요약 위로' }),
    ).toBeDisabled()
    expect(
      screen.getByRole('button', { name: '최근 타임라인 아래로' }),
    ).toBeDisabled()
  })

  /** 케이스 7 — 드래그로 맨 위까지 옮긴다. 화살표와 같은 결과에 닿는다. */
  it('드래그로 맨 위로 옮긴다', async () => {
    const user = userEvent.setup()
    await renderScreen()

    const rows = within(selectedArea()).getAllByRole('listitem')
    await user.pointer([
      { keys: '[MouseLeft>]', target: rows[2] },
      { target: rows[0] },
      { keys: '[/MouseLeft]' },
    ])
    // 브라우저 드래그 이벤트는 포인터 조작으로 생기지 않는다 — 그 계약만 직접 발생시킨다.
    const { fireEvent } = await import('@testing-library/react')
    fireEvent.dragStart(rows[2])
    fireEvent.dragOver(rows[0])
    fireEvent.drop(rows[0])

    await waitFor(() => expect(selectedOrder()[0]).toContain('최근 타임라인'))
  })
})

describe('반영', () => {
  /** 케이스 11 — 편집 중에는 서버로 아무것도 나가지 않는다. */
  it('체크·순서를 바꾸는 동안 요청이 나가지 않는다', async () => {
    const user = userEvent.setup()
    await renderScreen()
    const { counter, stop } = countRequests(
      (request) => request.method !== 'GET',
    )

    await user.click(
      within(unselectedArea()).getByRole('checkbox', { name: '단서 정리' }),
    )
    await user.click(screen.getByRole('button', { name: '단서 정리 위로' }))

    expect(counter.value).toBe(0)
    expect(
      screen.getByText('저장하지 않은 편집이 있습니다.'),
    ).toBeInTheDocument()
    stop()
  })

  /** 케이스 12 — 손대지 않은 층은 반영 버튼이 비활성이다. */
  it('아무것도 바꾸지 않으면 반영 버튼이 비활성이다', async () => {
    await renderScreen()

    expect(screen.getByRole('button', { name: '변경사항 반영' })).toBeDisabled()
    expect(screen.getByText('반영됨')).toBeInTheDocument()
  })

  /** 케이스 14·15 — 확인을 먼저 받고, 취소하면 요청이 나가지 않는다. */
  it('반영은 적용 블록 수를 먼저 알리고 확인을 받는다', async () => {
    const user = userEvent.setup()
    await renderScreen()
    const { counter, stop } = countRequests((request) =>
      request.url.includes('/publish'),
    )

    await user.click(
      within(unselectedArea()).getByRole('checkbox', { name: '단서 정리' }),
    )
    await user.click(screen.getByRole('button', { name: '변경사항 반영' }))

    expect(
      await screen.findByText('블록 4개가 사용자 화면에 적용됩니다.'),
    ).toBeInTheDocument()
    expect(counter.value).toBe(0)

    await user.click(screen.getByRole('button', { name: '취소' }))

    expect(counter.value).toBe(0)
    expect(selectedOrder()).toHaveLength(4)
    stop()
  })

  /** 케이스 16 — 확인 뒤 반영하면 상태가 「반영됨」으로 돌아간다. */
  it('반영에 성공하면 상태가 반영됨이 되고 대조의 두 구성이 같아진다', async () => {
    const user = userEvent.setup()
    await renderScreen()

    await user.click(
      within(unselectedArea()).getByRole('checkbox', { name: '단서 정리' }),
    )
    await user.click(screen.getByRole('button', { name: '변경사항 반영' }))
    await user.click(screen.getByRole('button', { name: '반영' }))

    await waitFor(() => expect(screen.getByText('반영됨')).toBeInTheDocument())
    const compare = screen.getByRole('region', { name: '사용자 노출 미리보기' })
    await user.click(
      within(compare).getByRole('button', { name: '현재 게시본' }),
    )
    expect(within(compare).getAllByRole('listitem')).toHaveLength(4)
  })

  /** 케이스 13 — 서버가 미생성 블록을 이유로 거부하면 그 이름을 알리고 편집분을 지키지 않는다. */
  it('미생성 블록 거부를 이름과 함께 알리고 편집 내용을 지우지 않는다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post(`*/v1/anime/${ANIME_ID}/block-layout/publish`, () =>
        HttpResponse.json(
          {
            type: 'block-not-generated',
            title: 'Conflict',
            status: 409,
            detail: 'blocks not generated yet: deduction-board',
            blockTypes: ['deduction-board'],
          },
          { status: 409 },
        ),
      ),
    )
    await renderScreen()

    await user.click(
      within(unselectedArea()).getByRole('checkbox', { name: '단서 정리' }),
    )
    await user.click(screen.getByRole('button', { name: '변경사항 반영' }))
    await user.click(screen.getByRole('button', { name: '반영' }))

    expect(
      await screen.findByText(/아직 생성되지 않은 블록이 있어/),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/증거\/추론 보드/, { selector: 'div,p,span' }),
    ).toBeInTheDocument()
    expect(selectedOrder()).toHaveLength(4)
    expect(
      screen.getByText('저장하지 않은 편집이 있습니다.'),
    ).toBeInTheDocument()
  })

  /** 케이스 17 — 실패해도 편집분과 게시본 표시가 그대로다. */
  it('반영에 실패하면 편집분을 지키고 상태도 그대로다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post(`*/v1/anime/${ANIME_ID}/block-layout/publish`, () =>
        HttpResponse.json(
          { type: 'server-error', status: 500 },
          { status: 500 },
        ),
      ),
    )
    await renderScreen()

    await user.click(
      within(unselectedArea()).getByRole('checkbox', { name: '단서 정리' }),
    )
    await user.click(screen.getByRole('button', { name: '변경사항 반영' }))
    await user.click(screen.getByRole('button', { name: '반영' }))

    expect(await screen.findByText(/반영하지 못했습니다/)).toBeInTheDocument()
    expect(selectedOrder()).toHaveLength(4)
    expect(
      screen.getByText('저장하지 않은 편집이 있습니다.'),
    ).toBeInTheDocument()
  })
})

describe('대조 확인', () => {
  /** 케이스 18 — 같은 자리에서 편집본과 게시본을 갈아 끼운다. */
  it('편집본과 현재 게시본을 전환해 본다', async () => {
    const user = userEvent.setup()
    await renderScreen()
    const compare = screen.getByRole('region', { name: '사용자 노출 미리보기' })

    await user.click(
      within(unselectedArea()).getByRole('checkbox', { name: '단서 정리' }),
    )
    expect(within(compare).getAllByRole('listitem')).toHaveLength(4)

    await user.click(
      within(compare).getByRole('button', { name: '현재 게시본' }),
    )

    const publishedRows = within(compare)
      .getAllByRole('listitem')
      .map((row) => row.textContent ?? '')
    expect(publishedRows).toHaveLength(3)
    PUBLISHED.forEach((label, index) => {
      expect(publishedRows[index]).toContain(label)
    })
  })

  /** 케이스 19 — 기준 회차를 고르는 장치가 없다. */
  it('대조에 기준 회차 선택이 없다', async () => {
    await renderScreen()

    const compare = screen.getByRole('region', { name: '사용자 노출 미리보기' })
    expect(within(compare).queryByRole('combobox')).not.toBeInTheDocument()
    expect(within(compare).queryByRole('textbox')).not.toBeInTheDocument()
  })
})

describe('회차 선택', () => {
  async function openEpisodeTab() {
    const user = userEvent.setup()
    await renderScreen()
    await user.click(screen.getByRole('button', { name: '회차별' }))
    await screen.findByRole('region', { name: '회차 선택' })
    return user
  }

  /** 케이스 20 — 1000화를 한 화면에 펼치지 않는다. */
  it('회차 목록을 페이지 단위로 보여 준다', async () => {
    const user = await openEpisodeTab()
    const picker = screen.getByRole('region', { name: '회차 선택' })

    await waitFor(() =>
      expect(within(picker).getAllByRole('listitem')).toHaveLength(100),
    )
    expect(within(picker).getByText(/1–100화 · 1 \/ 10/)).toBeInTheDocument()

    await user.click(
      within(picker).getByRole('button', { name: '다음 페이지' }),
    )

    await waitFor(() =>
      expect(
        within(picker).getByRole('button', { name: /^101화/ }),
      ).toBeInTheDocument(),
    )
  })

  /** 케이스 22 — 번호 점프는 그 회차가 있는 페이지로 옮긴다. */
  it('회차 번호를 입력하면 그 회차가 있는 페이지로 이동한다', async () => {
    const user = await openEpisodeTab()
    const picker = screen.getByRole('region', { name: '회차 선택' })

    await user.type(within(picker).getByRole('textbox'), '742')
    await user.click(
      within(picker).getByRole('button', { name: '회차 번호로 이동' }),
    )

    await waitFor(() =>
      expect(
        within(picker).getByRole('button', { name: /^742화/ }),
      ).toBeInTheDocument(),
    )
  })

  /** §8 — 없는 번호는 안내만 하고 목록을 그대로 둔다. */
  it('없는 회차 번호는 안내만 하고 목록을 바꾸지 않는다', async () => {
    const user = await openEpisodeTab()
    const picker = screen.getByRole('region', { name: '회차 선택' })

    await user.type(within(picker).getByRole('textbox'), '99999')
    await user.click(
      within(picker).getByRole('button', { name: '회차 번호로 이동' }),
    )

    expect(await screen.findByText('99999화가 없습니다.')).toBeInTheDocument()
    expect(
      within(picker).getByRole('button', { name: /^1화/ }),
    ).toBeInTheDocument()
  })

  /** 케이스 21 — 시즌으로 좁혀도 표기는 통산 번호다. */
  it('시즌 필터로 좁히면 그 시즌만 · 번호는 통산 번호다', async () => {
    const user = await openEpisodeTab()
    const picker = screen.getByRole('region', { name: '회차 선택' })

    await user.click(within(picker).getByRole('button', { name: 'S4' }))

    await waitFor(() =>
      expect(
        within(picker).getByRole('button', { name: /^751화/ }),
      ).toBeInTheDocument(),
    )
    expect(within(picker).getByText(/751–850화 · 1 \/ 3/)).toBeInTheDocument()
  })

  /** 케이스 21b — 회차가 없는 구간은 오류가 아니다. */
  it('회차가 없는 시즌은 비어 있다는 안내를 보여 준다', async () => {
    server.use(
      http.get(`*/v1/anime/${ANIME_ID}/episodes`, () =>
        HttpResponse.json({ items: [], page: 1, size: 100, totalCount: 0 }),
      ),
    )
    await openEpisodeTab()

    expect(await screen.findByText('회차가 없습니다')).toBeInTheDocument()
  })

  /** 케이스 30 — 영역 단위 오류. 블록 목록은 그대로 선다. */
  it('회차 목록만 실패하면 그 영역만 오류를 보여 준다', async () => {
    server.use(
      http.get(`*/v1/anime/${ANIME_ID}/episodes`, () =>
        HttpResponse.json(
          { type: 'server-error', status: 500 },
          { status: 500 },
        ),
      ),
    )
    await openEpisodeTab()

    expect(
      await screen.findByRole('button', { name: '회차 목록 다시 시도' }),
    ).toBeInTheDocument()
  })
})

/**
 * SPEC-FDH-371-admin-web 케이스 13·14 — 고른 회차 줄은 시즌 대신 사용자에게 보이는 번호를 붙이고,
 * 그 번호를 못 만들면 시즌을 적는다(시즌 목: 통산 24 = S2 · 0화).
 */
describe('회차 선택 — 보이는 번호', () => {
  async function pickEpisode24() {
    const user = userEvent.setup()
    await renderScreen()
    await user.click(screen.getByRole('button', { name: '회차별' }))
    const picker = await screen.findByRole('region', { name: '회차 선택' })
    await user.click(
      await within(picker).findByRole('button', { name: /^24화/ }),
    )
    return picker
  }

  it('고른 회차 줄에 통산 회차와 보이는 번호를 함께 적는다', async () => {
    const picker = await pickEpisode24()

    expect(
      await within(picker).findByText(/통산 24화 · S2 · 0화/),
    ).toBeInTheDocument()
  })

  it('시즌 조회가 실패하면 시즌 번호를 적고 화면은 그대로 선다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/seasons', () =>
        HttpResponse.json(
          { type: 'server-error', status: 500 },
          { status: 500 },
        ),
      ),
    )
    const picker = await pickEpisode24()

    expect(
      await within(picker).findByText(/통산 24화 · 시즌 1/),
    ).toBeInTheDocument()
  })
})

describe('회차 층', () => {
  async function selectEpisode(absoluteNumber: number) {
    const user = userEvent.setup()
    await renderScreen()
    await user.click(screen.getByRole('button', { name: '회차별' }))
    const picker = await screen.findByRole('region', { name: '회차 선택' })
    const cell = await within(picker).findByRole('button', {
      name: new RegExp(`^${absoluteNumber}화`),
    })
    await user.click(cell)
    return user
  }

  /** 케이스 24 — 상속 중인 회차는 읽기 전용이고 예외 만들기 버튼이 있다. */
  it('상속 중인 회차는 작품 기본을 읽기 전용으로 보여 준다', async () => {
    await selectEpisode(1)

    expect(await screen.findByText(/작품 기본 상속 중/)).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '이 회차만 다르게 설정' }),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(within(selectedArea()).getAllByRole('checkbox')[0]).toBeDisabled(),
    )
  })

  /** 케이스 25 — 예외 만들기는 작품 기본을 시작값으로 삼고 요청을 내지 않는다. */
  it('예외 만들기는 작품 기본을 순서까지 시작값으로 삼고 요청 없이 조작을 연다', async () => {
    const user = await selectEpisode(1)
    const { counter, stop } = countRequests(
      (request) => request.method !== 'GET',
    )

    await user.click(
      screen.getByRole('button', { name: '이 회차만 다르게 설정' }),
    )

    expect(counter.value).toBe(0)
    const rows = selectedOrder()
    expect(rows).toHaveLength(3)
    PUBLISHED.forEach((label, index) => expect(rows[index]).toContain(label))
    expect(
      screen.getByText('저장하지 않은 편집이 있습니다.'),
    ).toBeInTheDocument()
    stop()
  })

  /** 케이스 23b·23c — 방금 만든 예외를 목록에 덧칠하고, 페이지를 오가도 남는다. */
  it('방금 만든 예외가 목록에 「직접 설정됨 + 미반영」으로 덧칠된다', async () => {
    const user = await selectEpisode(1)
    await user.click(
      screen.getByRole('button', { name: '이 회차만 다르게 설정' }),
    )

    const picker = screen.getByRole('region', { name: '회차 선택' })
    expect(
      within(picker).getByRole('button', {
        name: '1화 · 직접 설정됨 · 미반영',
      }),
    ).toBeInTheDocument()

    await user.click(
      within(picker).getByRole('button', { name: '다음 페이지' }),
    )
    await waitFor(() =>
      expect(
        within(picker).getByRole('button', { name: /^101화/ }),
      ).toBeInTheDocument(),
    )
    await user.click(
      within(picker).getByRole('button', { name: '이전 페이지' }),
    )

    await waitFor(() =>
      expect(
        within(picker).getByRole('button', {
          name: '1화 · 직접 설정됨 · 미반영',
        }),
      ).toBeInTheDocument(),
    )
  })

  /** 케이스 26·29b — 회차 편집분은 층을 오가도 남고 작품 기본을 건드리지 않는다. */
  it('회차 편집분이 층을 오가도 남고 작품 기본 순서는 그대로다', async () => {
    const user = await selectEpisode(1)
    await user.click(
      screen.getByRole('button', { name: '이 회차만 다르게 설정' }),
    )
    await user.click(screen.getByRole('button', { name: '인물 관계도 위로' }))
    expect(selectedOrder()[0]).toContain('인물 관계도')

    await user.click(screen.getByRole('button', { name: '작품 기본' }))
    await waitFor(() => expect(selectedOrder()[0]).toContain('회차별 요약'))

    await user.click(screen.getByRole('button', { name: '회차별' }))

    await waitFor(() => expect(selectedOrder()[0]).toContain('인물 관계도'))
  })

  /** 케이스 27 — 상속 복귀는 확인을 받고 나간다. */
  it('상속 복귀는 확인을 받은 뒤 요청하고 목록 표시가 상속 중으로 돌아간다', async () => {
    const user = await selectEpisode(1)
    await user.click(
      screen.getByRole('button', { name: '이 회차만 다르게 설정' }),
    )
    await user.click(screen.getByRole('button', { name: '변경사항 반영' }))
    await user.click(screen.getByRole('button', { name: '반영' }))
    await waitFor(() => expect(screen.getByText('반영됨')).toBeInTheDocument())

    await user.click(screen.getByRole('button', { name: '상속으로 되돌리기' }))
    await user.click(screen.getByRole('button', { name: '되돌리기' }))

    await waitFor(() =>
      expect(screen.getByText(/작품 기본 상속 중/)).toBeInTheDocument(),
    )
  })

  /** 케이스 28 — 층별 상태는 각각이다. */
  it('작품 기본이 반영됨인 동안 회차 층만 반영 전일 수 있다', async () => {
    const user = await selectEpisode(1)
    await user.click(
      screen.getByRole('button', { name: '이 회차만 다르게 설정' }),
    )
    expect(
      screen.getByText('저장하지 않은 편집이 있습니다.'),
    ).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '작품 기본' }))

    await waitFor(() => expect(screen.getByText('반영됨')).toBeInTheDocument())
  })
})

describe('이탈 경고', () => {
  /** 케이스 29 — 편집분은 이 화면에만 있다. 나가면 사라진다는 것을 먼저 알린다. */
  it('반영하지 않은 편집분을 두고 나가려 하면 알린다', async () => {
    const user = userEvent.setup()
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await renderScreen()

    await user.click(
      within(unselectedArea()).getByRole('checkbox', { name: '단서 정리' }),
    )
    // 막힌 이동은 끝나지 않는다 — 기다리지 않고 「물어봤는가」만 본다.
    void router.navigate({ to: '/anime' })

    await waitFor(() =>
      expect(confirmSpy).toHaveBeenCalledWith(
        expect.stringContaining('사라집니다'),
      ),
    )
    expect(
      screen.getByRole('list', { name: '선택된 블록' }),
    ).toBeInTheDocument()
  })
})

/** 응답 10행을 만든다 — 목 기본값과 다른 상태를 세울 때만 쓴다. */
function blockRows(selected: string[]) {
  const types = [
    'episode-summary',
    'character-graph',
    'season-summary',
    'clue-board',
    'timeline',
    'music-releases',
    'world-memo',
    'battle-record',
    'deduction-board',
    'ability-table',
  ]
  return types.map((blockType) => {
    const index = selected.indexOf(blockType)
    return {
      blockType,
      generated: !['deduction-board', 'ability-table'].includes(blockType),
      selected: index >= 0,
      displayOrder: index >= 0 ? index + 1 : null,
    }
  })
}
