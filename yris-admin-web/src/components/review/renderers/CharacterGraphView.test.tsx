import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { BLOCK_PAYLOADS } from '@/mocks/review-fixtures'
import { CharacterGraphView } from './CharacterGraphView'
import { buildPreviewModel } from './block-renderers'
import type { PreviewGraph } from './model'

function graphOf(): PreviewGraph {
  const model = buildPreviewModel(
    'character-graph',
    BLOCK_PAYLOADS['character-graph'],
  )
  if (!model.graph) throw new Error('인물 관계도 모델에 그래프가 없다')
  return model.graph
}

describe('<CharacterGraphView />', () => {
  it('미선택 상태는 인물 상세 대신 안내 문구를 세운다', () => {
    render(<CharacterGraphView graph={graphOf()} isPicking={false} />)

    expect(
      screen.getByText(/인물을 누르면 상세가, 선을 누르면/),
    ).toBeInTheDocument()
    expect(
      screen.queryByText('사라진 항로를 쫓는 관측대의 대장.'),
    ).not.toBeInTheDocument()
  })

  it('노드를 누르면 그 인물의 설명으로 바뀐다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphView graph={graphOf()} isPicking={false} />)

    await user.click(screen.getByRole('button', { name: '카일 인물 선택' }))

    expect(
      screen.getByText('항로도를 팔아넘기려는 밀항단의 우두머리.'),
    ).toBeInTheDocument()
    expect(
      screen.queryByText('사라진 항로를 쫓는 관측대의 대장.'),
    ).not.toBeInTheDocument()
  })

  it('선을 누르면 두 인물의 관계가 방향별로 함께 펼쳐진다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphView graph={graphOf()} isPicking={false} />)

    await user.click(
      screen.getByRole('button', { name: '리안 ↔ 세라 대표 관계 보기' }),
    )

    expect(screen.getByText('리안 ↔ 세라')).toBeInTheDocument()
    expect(screen.getByText('리안 → 세라')).toBeInTheDocument()
    expect(screen.getByText('세라 → 리안')).toBeInTheDocument()
    expect(
      screen.getByText('관측대장의 판단을 믿고 봉인의 조건을 넘긴다.'),
    ).toBeInTheDocument()
  })

  it('전체 보기로 돌아오면 미선택 안내로 돌아간다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphView graph={graphOf()} isPicking={false} />)
    await user.click(
      screen.getByRole('button', { name: '리안 ↔ 세라 대표 관계 보기' }),
    )

    await user.click(screen.getByRole('button', { name: '전체 보기' }))

    expect(
      screen.getByText(/인물을 누르면 상세가, 선을 누르면/),
    ).toBeInTheDocument()
  })

  it('인물을 고른 뒤 나가는 관계를 누르면 그 방향의 설명이 붙는다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphView graph={graphOf()} isPicking={false} />)

    await user.click(screen.getByRole('button', { name: '세라 인물 선택' }))
    await user.click(
      screen.getByRole('button', { name: '카일로 가는 관계 보기' }),
    )

    expect(screen.getByText('세라 → 카일')).toBeInTheDocument()
    expect(
      screen.getByText('항로도를 노리는 상대라 거리를 둔다.'),
    ).toBeInTheDocument()
  })

  it('바둑판의 빈 자리를 누르면 선택이 풀려 처음 상태로 돌아온다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphView graph={graphOf()} isPicking={false} />)
    await user.click(
      screen.getByRole('button', { name: '리안 ↔ 세라 대표 관계 보기' }),
    )
    expect(screen.getByText('리안 ↔ 세라')).toBeInTheDocument()

    await user.click(screen.getByLabelText('인물 관계도'))

    expect(screen.queryByText('리안 ↔ 세라')).not.toBeInTheDocument()
    expect(
      screen.getByText(/인물을 누르면 상세가, 선을 누르면/),
    ).toBeInTheDocument()
  })

  it('선택은 Esc로도 풀린다', async () => {
    const user = userEvent.setup()
    render(<CharacterGraphView graph={graphOf()} isPicking={false} />)
    await user.click(screen.getByRole('button', { name: '카일 인물 선택' }))

    await user.keyboard('{Escape}')

    expect(
      screen.queryByText('항로도를 팔아넘기려는 밀항단의 우두머리.'),
    ).not.toBeInTheDocument()
    expect(
      screen.getByText(/인물을 누르면 상세가, 선을 누르면/),
    ).toBeInTheDocument()
  })

  it('값 교정 지목 모드에서는 그래프 조작이 잠긴다', () => {
    render(<CharacterGraphView graph={graphOf()} isPicking />)

    expect(
      screen.queryByRole('button', { name: '리안 인물 선택' }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: /대표 관계 보기/ }),
    ).not.toBeInTheDocument()
    expect(
      screen.getByText('지목 모드에서는 그래프 조작이 잠깁니다'),
    ).toBeInTheDocument()
  })

  /**
   * 이름을 참조 식별자에 쓰면 공백에서 `url(#…)`가 끊겨 자르기가 죽는다 — 원형 대신 사각
   * 원본이 이름 글자 위로 얹힌다. 운영에서 공백 있는 이름만 사각으로 나왔던 자리다.
   */
  it('공백이 든 이름의 인물도 이미지가 원형 자르기를 가리킨다', () => {
    const { container } = render(
      <CharacterGraphView
        graph={{
          nodes: [
            {
              name: '아르민 알레르토',
              alias: '',
              color: '#111111',
              imageUrl: 'https://asset.test/character/3/armin.img',
              description: '조사병단의 작전 입안자.',
              details: [],
              tags: [],
            },
          ],
          edges: [],
          isImageMode: true,
        }}
        isPicking={false}
      />,
    )

    const image = container.querySelector('image')
    const reference = image?.getAttribute('clip-path') ?? ''
    const clipId = reference.replace(/^url\(#|\)$/g, '')

    expect(clipId).not.toContain(' ')
    expect(
      container.querySelector(`clipPath#${CSS.escape(clipId)}`),
    ).not.toBeNull()
  })

  /** 지워진 원본·만료된 주소 — 깨진 이미지 대신 이름 글자와 노드 색으로 되돌린다. */
  it('이미지 로드가 실패하면 이름 글자 렌더로 되돌아간다', () => {
    const { container } = render(
      <CharacterGraphView
        graph={{
          nodes: [
            {
              name: '아르민 알레르토',
              alias: '',
              color: '#111111',
              imageUrl: 'https://asset.test/character/3/armin.img',
              description: '조사병단의 작전 입안자.',
              details: [],
              tags: [],
            },
          ],
          edges: [],
          isImageMode: true,
        }}
        isPicking={false}
      />,
    )
    const image = container.querySelector('image')
    if (!image) throw new Error('이미지 노드가 없다')

    fireEvent.error(image)

    expect(container.querySelector('image')).toBeNull()
    expect(screen.getByText('아')).toBeInTheDocument()
  })

  it('인물이 0건이면 그래프 자리를 세우지 않는다', () => {
    const { container } = render(
      <CharacterGraphView
        graph={{ nodes: [], edges: [], isImageMode: false }}
        isPicking={false}
      />,
    )

    expect(container).toBeEmptyDOMElement()
  })
})
