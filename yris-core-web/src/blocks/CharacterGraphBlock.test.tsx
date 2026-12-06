import {
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeAll, describe, expect, it } from 'vitest'
import { CharacterGraphBlock } from '@/blocks/CharacterGraphBlock'
import { i18n } from '@/lib/i18n'
import { blockViewFixtures } from '@/mocks/block-views'
import { characterGraphSchema } from '@/schemas/blocks'

/**
 * SPEC-FDH-7-character-graph §4 수용 기준 — 시각 배치는 계약이 아니라 DOM 계약만 단언한다
 * (라이브러리 교체 내성 — §4 티어 주기).
 */

// `as const` 픽스처는 readonly라 parse를 거쳐 스키마 출력 타입으로 쓴다(케이스 8의 검증이 겸사).
const graphFixture = characterGraphSchema.parse(
  blockViewFixtures['character-graph'],
)
type GraphView = typeof graphFixture
type GraphCharacter = GraphView['characters'][number]

/** 상세 필드가 빈 인물 — 케이스마다 필요한 값만 덮어쓴다. */
function character(
  name: string,
  overrides: Partial<GraphCharacter> = {},
): GraphCharacter {
  return {
    name,
    alias: '',
    groupTag: [],
    description: '',
    subDescription: [],
    relations: [],
    ...overrides,
  }
}

function graphView(
  characters: GraphCharacter[],
  overrides: Partial<GraphView> = {},
): GraphView {
  return {
    animeTitle: '작품',
    seasonId: 1,
    episodeId: 1,
    episodeAbsolute: 1,
    characters,
    relationType: [],
    relationLine: [],
    ...overrides,
  }
}

function nodeButtons(view: GraphView) {
  return screen.getAllByRole('button', {
    name: (name) => view.characters.some((item) => name.startsWith(item.name)),
    pressed: false,
  })
}

/** setup.ts 스텁은 전 쿼리 미매치(=비-데스크톱) — 데스크톱 케이스만 이 오버라이드를 쓴다. */
function overrideMatchMedia(matcher: (query: string) => boolean) {
  window.matchMedia = (query: string): MediaQueryList =>
    ({
      matches: matcher(query),
      media: query,
      onchange: null,
      addEventListener: () => {},
      removeEventListener: () => {},
      addListener: () => {},
      removeListener: () => {},
      dispatchEvent: () => false,
    }) as MediaQueryList
}

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

afterEach(() => {
  overrideMatchMedia(() => false)
})

describe('인물 관계도 (SPEC-FDH-7-character-graph §4)', () => {
  it('케이스 1 — 전 노드가 이미지 URL을 가지면 노드 수만큼 렌더하고 <img src>는 준 URL 그대로다', () => {
    const view = graphView(
      graphFixture.characters.map((item, index) => ({
        ...item,
        image: `https://cdn.example/${index}.jpg`,
      })),
    )
    render(<CharacterGraphBlock view={view} />)

    expect(nodeButtons(view)).toHaveLength(view.characters.length)
    view.characters.forEach((_, index) => {
      const image = [...document.querySelectorAll('img')].find(
        (img) => img.getAttribute('src') === `https://cdn.example/${index}.jpg`,
      )
      // prepend·변환 없음(SD-8) — 속성값 바이트 그대로.
      expect(image).toBeDefined()
    })
  })

  it('케이스 2 — 이미지 URL 없는 노드는 이름칩으로 렌더하고 빈 이미지 자리가 없다(혼재 정상)', () => {
    render(<CharacterGraphBlock view={graphFixture} />)

    // 슈타르크(`image` 없음)는 img가 없고 이름은 보인다 — 이름칩 폴백(SD-3).
    expect(screen.getAllByText('슈타르크').length).toBeGreaterThan(0)
    const images = [...document.querySelectorAll('img')]
    expect(images).toHaveLength(
      graphFixture.characters.filter((item) => item.image !== undefined).length,
    )
    expect(images.every((img) => img.getAttribute('src'))).toBe(true)
  })

  it('케이스 2 — 이미지 값이 절대 URL이 아니면(저장 키가 변환 없이 온 경우) 그 노드만 이름칩으로 렌더한다', () => {
    render(
      <CharacterGraphBlock
        view={graphView([
          character('덴지', {
            image: 'character/4/4:character:denji.699f94173503d68e.img',
          }),
          character('마키마', { image: 'https://cdn.example/makima.jpg' }),
        ])}
      />,
    )

    const sources = [...document.querySelectorAll('img')].map((img) =>
      img.getAttribute('src'),
    )
    expect(sources).toEqual(['https://cdn.example/makima.jpg'])
    expect(screen.getByRole('button', { name: /^덴지/ })).toBeInTheDocument()
  })

  it('케이스 3 — 이미지 로드 실패 시 그 노드만 이름칩으로 강등하고 깨진 아이콘을 노출하지 않는다', () => {
    render(<CharacterGraphBlock view={graphFixture} />)

    const frierenImage = [...document.querySelectorAll('img')].find((img) =>
      img.getAttribute('src')?.includes('frieren'),
    )
    // 네트워크 이벤트라 userEvent 대상이 아니다 — error 이벤트를 직접 발화한다.
    fireEvent.error(frierenImage as HTMLImageElement)

    expect(
      [...document.querySelectorAll('img')].find((img) =>
        img.getAttribute('src')?.includes('frieren'),
      ),
    ).toBeUndefined()
    // 다른 이미지 노드는 그대로다 — 강등은 노드 단위.
    expect(
      [...document.querySelectorAll('img')].find((img) =>
        img.getAttribute('src')?.includes('fern'),
      ),
    ).toBeDefined()
    expect(screen.getAllByText('프리렌').length).toBeGreaterThan(0)
  })

  it('케이스 4 — 노드 N개 fixture면 렌더 노드 수 = N (reveal·회차 비교 코드 경로 부재)', () => {
    render(<CharacterGraphBlock view={graphFixture} />)

    // 정적 검사 병행: 렌더러 props는 view뿐이라(케이스 7 — registry.test) 회차·진행도가
    // 들어올 통로 자체가 없다.
    expect(nodeButtons(graphFixture)).toHaveLength(
      graphFixture.characters.length,
    )
  })

  it('케이스 5 — 엣지의 관계 라벨 텍스트를 표시한다(방향 재해석 없음)', () => {
    render(<CharacterGraphBlock view={graphFixture} />)

    // 계약은 방향 간선을 인물마다 싣는다 — 화면은 한 쌍을 선 하나로 묶어 라벨을 한 번만 건다.
    expect(
      screen
        .getAllByRole('button', { name: / ↔ / })
        .map((trigger) => trigger.getAttribute('aria-label')),
    ).toEqual([
      '프리렌 ↔ 페른: 동료',
      '프리렌 ↔ 힘멜: 동료',
      '프리렌 ↔ 아우라: 적',
      '페른 ↔ 슈타르크: 동료',
      '슈타르크 ↔ 프리렌: 동료',
    ])
    expect(
      screen.getByRole('button', { name: '프리렌 ↔ 아우라: 적' }),
    ).toHaveTextContent('적')
  })

  it('케이스 5 — 노출되지 않은 인물로 향하는 관계는 선을 긋지 않는다', () => {
    render(
      <CharacterGraphBlock
        view={graphView([
          character('가', {
            relations: [
              { characterName: '나', tag: ['동료', '호감'], description: '' },
              { characterName: '없음', tag: ['적', '적대'], description: '' },
            ],
          }),
          character('나'),
        ])}
      />,
    )

    expect(
      screen
        .getAllByRole('button', { name: / ↔ / })
        .map((trigger) => trigger.getAttribute('aria-label')),
    ).toEqual(['가 ↔ 나: 동료'])
  })

  it('케이스 5 — 선 모양은 감정 범례를, 선 색은 관계 유형 범례를 따른다', () => {
    const relation = (characterName: string, tag: string[]) => ({
      characterName,
      tag,
      description: '',
    })
    render(
      <CharacterGraphBlock
        view={graphView(
          [
            character('가', {
              relations: [
                relation('나', ['동료', '호감']),
                relation('다', ['적', '적대']),
                relation('라', ['이웃', '중립']),
              ],
            }),
            character('나'),
            character('다'),
            character('라'),
          ],
          {
            relationType: [
              { name: '동료', color: '#2563eb' },
              { name: '적', color: '#dc2626' },
            ],
            relationLine: [
              { name: '호감', type: 'solid' },
              { name: '적대', type: 'zigzag' },
              { name: '중립', type: 'dotted' },
            ],
          },
        )}
      />,
    )

    const lines = [...document.querySelectorAll('path[data-line]')]
    expect(lines.map((line) => line.getAttribute('data-line'))).toEqual([
      'solid',
      'zigzag',
      'dotted',
    ])
    expect(lines.map((line) => line.getAttribute('stroke'))).toEqual([
      '#2563eb',
      '#dc2626',
      // 범례에 없는 유형 — 색을 지어내지 않고 기본 선색으로 긋는다.
      null,
    ])
    // 지그재그는 꺾은선, 점선은 대시 패턴이다.
    expect(lines[1].getAttribute('d')?.match(/L/g)?.length).toBeGreaterThan(2)
    expect(lines[2]).toHaveAttribute('stroke-dasharray')
  })

  it('케이스 6 — 비-데스크톱은 트리거로 전체화면 확장·Esc 복귀·배경 스크롤 잠금, 데스크톱은 트리거 부재', async () => {
    const user = userEvent.setup()
    const { unmount } = render(<CharacterGraphBlock view={graphFixture} />)

    // setup.ts 스텁 = 전 쿼리 미매치 → 비-데스크톱 경로.
    await user.click(screen.getByRole('button', { name: '관계도 전체화면' }))
    expect(
      screen.getByRole('dialog', { name: '인물 관계도' }),
    ).toBeInTheDocument()
    expect(document.body.style.overflow).toBe('hidden')

    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(document.body.style.overflow).toBe('')
    unmount()

    // 데스크톱(1024+) — 인라인이 정본, 트리거를 두지 않는다(2026-07-30 확정).
    overrideMatchMedia((query) => query === '(min-width: 1024px)')
    render(<CharacterGraphBlock view={graphFixture} />)
    await waitFor(() =>
      expect(
        screen.queryByRole('button', { name: '관계도 전체화면' }),
      ).toBeNull(),
    )
    expect(screen.getAllByText('프리렌').length).toBeGreaterThan(0)
  })

  it('케이스 7 — Tab으로 노드 초점 진입, 화살표로 노드 간 이동, 초점 노드의 관계 정보에 접근할 수 있다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphBlock view={graphFixture} />)

    // 로빙 탭인덱스 — 그래프 안에서 Tab 정지점은 노드 1개뿐이고 화살표가 노드를 순회한다.
    const first = screen.getByRole('button', { name: /^프리렌 —/ })
    first.focus()
    expect(first).toHaveFocus()
    expect(first).toHaveAccessibleName(
      '프리렌 — 동료: 페른, 동료: 힘멜, 적: 아우라, 동료: 슈타르크',
    )

    await user.keyboard('{ArrowRight}')
    expect(screen.getByRole('button', { name: /^페른 —/ })).toHaveFocus()

    await user.keyboard('{ArrowLeft}')
    expect(first).toHaveFocus()
  })

  it('케이스 8 — 픽스처가 블록 02 스키마 파싱을 통과한다(계약이 바뀌면 여기가 먼저 깨진다)', () => {
    expect(
      characterGraphSchema.safeParse(blockViewFixtures['character-graph'])
        .success,
    ).toBe(true)
  })

  it('케이스 9 — 노드를 선택하면 비인접 노드가 디밍되고 상세에 이름·부제·소속·설명·부가 항목이 보이며 재클릭으로 해제된다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphBlock view={graphFixture} />)

    await user.click(screen.getByRole('button', { name: /^페른 —/ }))

    // 상세 — 부제(노드 라벨과 합쳐 2개째)·소속 칩·설명·부가 항목(목표/성향/행적).
    expect(screen.getAllByText('프리렌의 제자').length).toBeGreaterThan(1)
    expect(screen.getByText('제자')).toBeInTheDocument()
    expect(
      screen.getByText('하이터가 거둔 고아 출신. 프리렌에게 마법을 배운다.'),
    ).toBeInTheDocument()
    expect(screen.getByText('목표')).toBeInTheDocument()
    expect(
      screen.getByText('프리렌과 함께 여정을 끝까지 하는 것.'),
    ).toBeInTheDocument()
    // 디밍 — 페른과 엣지가 없는 힘멜·아우라만 35%, 인접(프리렌·슈타르크)은 정상.
    expect(screen.getByRole('button', { name: /^힘멜 —/ })).toHaveClass(
      'opacity-35',
    )
    expect(screen.getByRole('button', { name: /^프리렌 —/ })).not.toHaveClass(
      'opacity-35',
    )
    expect(screen.getByRole('button', { name: /^페른 —/ })).toHaveAttribute(
      'aria-pressed',
      'true',
    )

    // 재클릭 = 해제(SPEC §2) — 디밍·상세가 걷힌다.
    await user.click(screen.getByRole('button', { name: /^페른 —/ }))
    expect(screen.queryByText('목표')).toBeNull()
    expect(screen.getByRole('button', { name: /^힘멜 —/ })).not.toHaveClass(
      'opacity-35',
    )
  })

  it('케이스 10 — 관계(선)를 선택하면 상세에 양끝 인물·유형·설명이 방향별로 보이고 나머지가 디밍된다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphBlock view={graphFixture} />)

    await user.click(
      screen.getByRole('button', { name: '프리렌 ↔ 아우라: 적' }),
    )

    expect(screen.getByText('프리렌 ↔ 아우라')).toBeInTheDocument()
    // 두 방향의 설명이 따로 선다 — 계약의 방향 간선 그대로.
    expect(screen.getByText('프리렌 → 아우라')).toBeInTheDocument()
    expect(
      screen.getByText('과거에 격파했던 적과 다시 대치한다.'),
    ).toBeInTheDocument()
    expect(screen.getByText('아우라 → 프리렌')).toBeInTheDocument()
    expect(
      screen.getByText('굴욕을 안긴 상대로 복수심을 품고 있다.'),
    ).toBeInTheDocument()
    // '적대'는 범례에도 있다 — 방향별 태그 칩이 더해져 2개 이상.
    expect(screen.getAllByText('적대').length).toBeGreaterThan(1)
    // 양끝이 아닌 노드는 디밍.
    expect(screen.getByRole('button', { name: /^페른 —/ })).toHaveClass(
      'opacity-35',
    )
    expect(screen.getByRole('button', { name: /^아우라 —/ })).not.toHaveClass(
      'opacity-35',
    )
  })

  it('케이스 10 — 양방향 관계의 선을 누르면 그래프 위에서 방향마다 따로 선다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphBlock view={graphFixture} />)

    const edgeTrigger = screen.getByRole('button', {
      name: '프리렌 ↔ 아우라: 적',
    })
    await user.click(edgeTrigger)

    // 묶인 칩이 방향별 칩 두 개로 펼쳐지고, 첫 칩은 같은 버튼이라 초점이 남는다.
    expect(
      screen
        .getAllByRole('button', { name: /^(프리렌|아우라) → / })
        .map((trigger) => trigger.getAttribute('aria-label')?.split(':')[0]),
    ).toEqual(['프리렌 → 아우라', '아우라 → 프리렌'])
    expect(edgeTrigger).toHaveAttribute('aria-label', '프리렌 → 아우라: 적')
    expect(document.querySelectorAll('[data-direction]')).toHaveLength(2)

    // 다시 누르면 선 하나로 돌아간다.
    await user.click(edgeTrigger)
    expect(document.querySelectorAll('[data-direction]')).toHaveLength(0)
    expect(edgeTrigger).toHaveAttribute('aria-label', '프리렌 ↔ 아우라: 적')
  })

  it('케이스 11 — 선택 중 그래프 배경을 누르면 디밍·상세가 제거된다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphBlock view={graphFixture} />)

    await user.click(screen.getByRole('button', { name: /^페른 —/ }))
    expect(screen.getByText('목표')).toBeInTheDocument()

    await user.click(screen.getByTestId('graph-canvas'))
    expect(screen.queryByText('목표')).toBeNull()
    expect(screen.getByRole('button', { name: /^힘멜 —/ })).not.toHaveClass(
      'opacity-35',
    )
  })

  it('케이스 12 — 키보드로 노드를 선택할 수 있고 관계 트리거도 초점·선택이 가능하다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphBlock view={graphFixture} />)

    screen.getByRole('button', { name: /^페른 —/ }).focus()
    await user.keyboard('{Enter}')
    expect(screen.getByText('목표')).toBeInTheDocument()

    const edgeTrigger = screen.getByRole('button', {
      name: '프리렌 ↔ 아우라: 적',
    })
    edgeTrigger.focus()
    expect(edgeTrigger).toHaveFocus()
    await user.keyboard('{Enter}')
    expect(screen.getByText('프리렌 ↔ 아우라')).toBeInTheDocument()
  })

  it('케이스 13 — 상세 값이 빈 인물도 선택·디밍이 동작하고 빈 줄은 생략된다(범례가 비면 범례 없음)', async () => {
    const user = userEvent.setup()
    render(
      <CharacterGraphBlock
        view={graphView([
          character('가', {
            relations: [
              { characterName: '나', tag: ['동료', '호감'], description: '' },
            ],
          }),
          character('나'),
          character('다'),
        ])}
      />,
    )

    expect(screen.queryByText('관계 유형')).toBeNull()
    expect(screen.queryByText('감정 선')).toBeNull()

    await user.click(screen.getByRole('button', { name: /^가 —/ }))
    expect(screen.getByRole('button', { name: '다' })).toHaveClass('opacity-35')
    // 패널은 이름만 — 부제·설명·부가 항목 줄이 없고 렌더 오류도 없다.
    expect(screen.getAllByText('가').length).toBeGreaterThan(1)
  })

  it('케이스 14 — 범례는 관계 유형과 감정 선 두 묶음을 payload가 준 이름으로 세운다', () => {
    render(<CharacterGraphBlock view={graphFixture} />)

    expect(screen.getByText('관계 유형')).toBeInTheDocument()
    expect(screen.getByText('스승')).toBeInTheDocument()
    expect(screen.getByText('감정 선')).toBeInTheDocument()
    expect(screen.getByText('복합')).toBeInTheDocument()
  })

  it('케이스 15 — 이름칩 색은 payload 색이 있으면 그 색이고, 없으면 이름으로 정해 순서가 바뀌어도 같다', () => {
    const { unmount } = render(
      <CharacterGraphBlock
        view={graphView([
          character('가', { color: '#d6a55a' }),
          character('나'),
          character('다'),
        ])}
      />,
    )
    const chipOf = (name: string) =>
      screen.getByRole('button', { name }).querySelector('[aria-hidden]')
    expect(chipOf('가')).toHaveStyle({ backgroundColor: '#d6a55a' })
    const before = chipOf('다')?.className
    unmount()

    render(
      <CharacterGraphBlock
        view={graphView([character('다'), character('가'), character('나')])}
      />,
    )
    expect(chipOf('다')?.className).toBe(before)
  })

  it('케이스 16 — 전체화면 상세는 접기 아이콘으로 머리부만 남기고 접히며, 다른 인물을 고르면 펼친 상태로 열린다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphBlock view={graphFixture} />)
    await user.click(screen.getByRole('button', { name: '관계도 전체화면' }))
    const dialog = within(screen.getByRole('dialog'))

    await user.click(dialog.getByRole('button', { name: /^페른 —/ }))
    expect(dialog.getByText('목표')).toBeInTheDocument()

    await user.click(dialog.getByRole('button', { name: '설명 접기' }))
    expect(dialog.queryByText('목표')).toBeNull()
    expect(dialog.getAllByText('페른').length).toBeGreaterThan(1)

    await user.click(dialog.getByRole('button', { name: '설명 펼치기' }))
    expect(dialog.getByText('목표')).toBeInTheDocument()

    await user.click(dialog.getByRole('button', { name: '설명 접기' }))
    await user.click(dialog.getByRole('button', { name: /^프리렌 —/ }))
    expect(
      dialog.getByRole('button', { name: '설명 접기' }),
    ).toBeInTheDocument()
  })

  it('휠 — 마우스 휠과 터치패드 핀치는 확대하고, 터치패드 두 손가락 스크롤은 페이지 스크롤로 넘긴다', () => {
    render(<CharacterGraphBlock view={graphFixture} />)
    const canvas = screen.getByTestId('graph-canvas')
    const layer = canvas.firstElementChild as HTMLElement
    const scaleOf = () =>
      Number(/scale\(([\d.]+)\)/.exec(layer.style.transform)?.[1])
    // jsdom의 휠 이벤트에는 `wheelDeltaY`가 없다 — 마우스 휠만 값을 얹어 흉내 낸다.
    const wheel = (init: WheelEventInit, wheelDeltaY?: number) => {
      const event = new WheelEvent('wheel', {
        bubbles: true,
        cancelable: true,
        ...init,
      })
      if (wheelDeltaY !== undefined) {
        Object.defineProperty(event, 'wheelDeltaY', { value: wheelDeltaY })
      }
      // 리스너가 preventDefault를 부르면 false다.
      return fireEvent(canvas, event)
    }

    expect(wheel({ deltaY: 30 })).toBe(true)
    expect(scaleOf()).toBe(1)

    expect(wheel({ deltaY: -100 }, 120)).toBe(false)
    const afterMouseWheel = scaleOf()
    expect(afterMouseWheel).toBeGreaterThan(1)

    expect(wheel({ deltaY: -10, ctrlKey: true })).toBe(false)
    expect(scaleOf()).toBeGreaterThan(afterMouseWheel)
  })

  it('끌기 — 노드의 사진은 브라우저가 집어 끌지 못한다', () => {
    render(<CharacterGraphBlock view={graphFixture} />)

    const images = document.querySelectorAll('img')
    expect(images.length).toBeGreaterThan(0)
    for (const image of images) expect(image.draggable).toBe(false)
  })

  it('§8 — 노드 1개(관계 0)면 그래프 대신 단일 카드로 렌더한다', () => {
    render(<CharacterGraphBlock view={graphView([character('프리렌')])} />)

    expect(screen.getByText('프리렌')).toBeInTheDocument()
    expect(document.querySelector('svg')).toBeNull()
    expect(screen.queryByRole('button', { name: '확대' })).toBeNull()
  })
})
