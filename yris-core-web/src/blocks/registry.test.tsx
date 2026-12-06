import type { ComponentProps } from 'react'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  expectTypeOf,
  it,
  vi,
} from 'vitest'
import type { MockInstance } from 'vitest'
import { BlockContainer } from '@/blocks/BlockContainer'
import { BLOCK_RENDERERS, BLOCK_TYPES } from '@/blocks/registry'
import { INQUIRY_BLOCK_TYPES } from '@/mocks/handlers'
import type {
  AbilityTableBlock,
  BattleRecordBlock,
  ClueBoardBlock,
  DeductionBoardBlock,
  EpisodeSummaryBlock,
  MusicReleasesBlock,
  TimelineBlock,
  SeasonSummaryBlock,
  WorldMemoBlock,
} from '@/blocks/renderers'
import { i18n } from '@/lib/i18n'
import { renderWithProviders } from '@/test/test-utils'
import { blockViewFixtures } from '@/mocks/block-views'
import type { GuideBlock } from '@/schemas/guide'

/**
 * SPEC-FDH-7-block-registry §4 수용 기준.
 *
 * 관측 이벤트는 `reportBlockAnomaly`의 현재 구현(구조화 console.error)을 관찰한다 — 모듈을
 * vi.mock 하지 않는 이유는 Datadog 배선(FDH-10)이 와도 이 관찰 지점만 바꾸면 되게 하기 위해서다.
 */

const FIXTURE_TYPES = Object.keys(
  blockViewFixtures,
) as (keyof typeof blockViewFixtures)[]

function block(
  type: string,
  view?: unknown,
  fillerOverlay: unknown = null,
): GuideBlock {
  return {
    type,
    view: view ?? blockViewFixtures[type as keyof typeof blockViewFixtures],
    fillerOverlay,
  }
}

let consoleErrorSpy: MockInstance<(...args: unknown[]) => void>

/** console.error 호출 중 블록 이상 이벤트만 골라 payload를 돌려준다. */
function anomalyEvents(): { type: string; reason: string }[] {
  return consoleErrorSpy.mock.calls
    .filter((call) => call[0] === '[yris:block-anomaly]')
    .map((call) => call[1] as { type: string; reason: string })
}

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

beforeEach(() => {
  consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
})

afterEach(() => {
  consoleErrorSpy.mockRestore()
})

describe('블록 레지스트리 (SPEC-FDH-7-block-registry §4)', () => {
  it('케이스 1 — 10종 중 5종만 담긴 blocks는 그 5종만, 응답 순서 그대로 렌더하고 각 래퍼에 id={type} 앵커가 있다', () => {
    const subset = [
      'battle-record',
      'clue-board',
      'episode-summary',
      'season-summary',
      'world-memo',
    ]
    renderWithProviders(
      <BlockContainer blocks={subset.map((type) => block(type))} />,
    )

    const region = screen.getByRole('region', { name: '가이드 블록' })
    const anchors = [...region.querySelectorAll('section[id]')].map(
      (section) => section.id,
    )
    expect(anchors).toEqual(subset)
    expect(anomalyEvents()).toEqual([])
  })

  it('케이스 2 — 표준 10종 각각 최소 fixture로 전 타입 맵 hit, miss 0', () => {
    const blocks = BLOCK_TYPES.map((type) => block(type))
    renderWithProviders(<BlockContainer blocks={blocks} />)

    const region = screen.getByRole('region', { name: '가이드 블록' })
    const anchors = [...region.querySelectorAll('section[id]')].map(
      (section) => section.id,
    )
    expect(anchors).toEqual([...BLOCK_TYPES])
    expect(anomalyEvents()).toEqual([])
  })

  it('케이스 3 — 미지 타입은 DOM 부재, unknown-type 이벤트 1회, 나머지는 정상 렌더', () => {
    renderWithProviders(
      <BlockContainer
        blocks={[
          block('episode-summary'),
          block('unknown-block', { anything: true }),
        ]}
      />,
    )

    expect(document.getElementById('unknown-block')).toBeNull()
    expect(document.getElementById('episode-summary')).not.toBeNull()
    expect(anomalyEvents()).toEqual([
      { type: 'unknown-block', reason: 'unknown-type' },
    ])
  })

  it('케이스 4 — view가 스키마 위반인 블록만 숨기고 schema-mismatch 이벤트 1회, 나머지는 정상 — 페이지 생존', () => {
    renderWithProviders(
      <BlockContainer
        blocks={[
          block('episode-summary', {
            synopsisText: 123,
            summaryBase: 'broken',
          }),
          block('ability-table'),
        ]}
      />,
    )

    expect(document.getElementById('episode-summary')).toBeNull()
    expect(document.getElementById('ability-table')).not.toBeNull()
    expect(anomalyEvents()).toEqual([
      { type: 'episode-summary', reason: 'schema-mismatch' },
    ])
  })

  it('케이스 5 — 5종 응답이면 미포함 5종의 자리표시자·안내 DOM이 없다', () => {
    const included = [
      'battle-record',
      'clue-board',
      'episode-summary',
      'season-summary',
      'world-memo',
    ]
    renderWithProviders(
      <BlockContainer blocks={included.map((type) => block(type))} />,
    )

    const excluded = BLOCK_TYPES.filter((type) => !included.includes(type))
    for (const type of excluded) {
      expect(document.getElementById(type)).toBeNull()
      // 라벨 텍스트("삽입곡 정리" 등)로도 안내·자리표시자가 없음을 단언한다.
      expect(screen.queryByText(i18n.t(`guide.block.${type}`))).toBeNull()
    }
  })

  it('케이스 6 — fillerOverlay non-null이면 배지·오버레이 뷰를 렌더하고, null이면 필러 표식이 전무하다', async () => {
    const user = userEvent.setup()
    const overlayView = {
      epNum: 12,
      epTitle: '온천',
      synopsisText: '필러 구간의 온천 회차 요약.',
      summaryBase: [
        { title: '온천 도착', description: '본편 전개와 무관한 휴식.' },
      ],
    }
    const { unmount } = renderWithProviders(
      <BlockContainer
        blocks={[block('episode-summary', undefined, { view: overlayView })]}
      />,
    )

    expect(screen.getByText('필러 구간')).toBeInTheDocument()
    await user.click(screen.getByText('필러 구간 요약 보기'))
    expect(screen.getByText('필러 구간의 온천 회차 요약.')).toBeInTheDocument()
    unmount()

    renderWithProviders(<BlockContainer blocks={[block('episode-summary')]} />)
    expect(screen.queryByText('필러 구간')).toBeNull()
    expect(screen.queryByText('필러 구간 요약 보기')).toBeNull()
  })

  it('케이스 7 — 렌더러는 view·fillerOverlay 외 props를 받지 않는다(타입 단언) + 레지스트리는 전 타입을 덮는다', () => {
    type AllowedKeys = 'view' | 'fillerOverlay'
    expectTypeOf<
      keyof ComponentProps<typeof EpisodeSummaryBlock>
    >().toExtend<AllowedKeys>()
    expectTypeOf<
      keyof ComponentProps<typeof SeasonSummaryBlock>
    >().toExtend<AllowedKeys>()
    expectTypeOf<
      keyof ComponentProps<typeof ClueBoardBlock>
    >().toExtend<AllowedKeys>()
    expectTypeOf<
      keyof ComponentProps<typeof TimelineBlock>
    >().toExtend<AllowedKeys>()
    expectTypeOf<
      keyof ComponentProps<typeof MusicReleasesBlock>
    >().toExtend<AllowedKeys>()
    expectTypeOf<
      keyof ComponentProps<typeof WorldMemoBlock>
    >().toExtend<AllowedKeys>()
    expectTypeOf<
      keyof ComponentProps<typeof BattleRecordBlock>
    >().toExtend<AllowedKeys>()
    expectTypeOf<
      keyof ComponentProps<typeof DeductionBoardBlock>
    >().toExtend<AllowedKeys>()
    expectTypeOf<
      keyof ComponentProps<typeof AbilityTableBlock>
    >().toExtend<AllowedKeys>()

    expect(Object.keys(BLOCK_RENDERERS).toSorted()).toEqual(
      [...BLOCK_TYPES].toSorted(),
    )
  })

  // 05번 블록의 슬러그가 한동안 여기만 `recent-timeline` 이었다. 서버가 `timeline` 으로 내려
  // 주는 블록을 화면은 모르는 타입으로 읽어 건너뛰었고, 신고 폼의 목차 선택지는 「이 페이지에
  // 그려진 것」과의 교집합이라 그 블록만 영영 고를 수 없었다. 둘 다 조용한 실패라 화면을
  // 들여다보기 전에는 드러나지 않는다 — 어휘가 갈리는 순간 여기서 터지게 둔다.
  it('신고 폼의 목차 어휘와 렌더 가능한 블록 종류가 같다', () => {
    expect([...BLOCK_TYPES].toSorted()).toEqual(
      [...INQUIRY_BLOCK_TYPES].toSorted(),
    )
  })

  it('블록 종류마다 목차 문구가 있다', () => {
    const missing = BLOCK_TYPES.filter(
      (type) => !i18n.exists(`guide.block.${type}`),
    )
    expect(missing).toEqual([])
  })

  it('케이스 8 — 프로즈형은 제목 계층, 테이블형은 표 시맨틱 마크업이고 키보드 초점 이동이 가능하다', async () => {
    const user = userEvent.setup()
    renderWithProviders(
      <BlockContainer
        blocks={[
          block('episode-summary'),
          block('ability-table'),
          block('music-releases'),
        ]}
      />,
    )

    // 프로즈형 — 블록 제목(h2) 아래 항목 제목(h3) 계층.
    expect(
      screen.getByRole('heading', { level: 2, name: '회차별 요약' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 3, name: '검의 마을 도착' }),
    ).toBeInTheDocument()

    // 테이블형 — 열 머리글이 있는 표 시맨틱. 머리글은 payload가 아니라 화면 문구다(3열 고정).
    const table = screen.getByRole('table')
    expect(
      within(table)
        .getAllByRole('columnheader')
        .map((th) => th.textContent),
    ).toEqual(['사용자', '능력', '설명'])
    expect(within(table).getAllByRole('row')).toHaveLength(5)

    // 키보드 초점 — 첫 Tab이 본문 내 첫 초점 대상(삽입곡 외부 링크)에 닿는다.
    await user.tab()
    expect(
      screen.getByRole('link', { name: 'YouTube에서 듣기 — Anytime Anywhere' }),
    ).toHaveFocus()
  })

  it('헤더의 영문 오버라인은 ko에서만 그리고, en에서는 제목만 남는다', async () => {
    const { unmount } = renderWithProviders(
      <BlockContainer blocks={[block('season-summary')]} />,
    )
    const ko = screen.getByRole('region', { name: '시즌별 요약' })
    expect(within(ko).getByText('season summary')).toBeInTheDocument()
    expect(
      within(ko).getByRole('heading', { level: 2, name: '시즌별 요약' }),
    ).toBeInTheDocument()
    unmount()

    await i18n.changeLanguage('en')
    try {
      renderWithProviders(<BlockContainer blocks={[block('season-summary')]} />)
      const en = screen.getByRole('region', { name: 'Season Summary' })
      expect(within(en).queryByText('season summary')).toBeNull()
      expect(
        within(en).getByRole('heading', { level: 2, name: 'Season Summary' }),
      ).toBeInTheDocument()
    } finally {
      await i18n.changeLanguage('ko')
    }
  })

  it('§8 방어 — 같은 타입 블록이 2번 오면 뒤 항목도 그대로 렌더하되 duplicate-type 이벤트를 남긴다', () => {
    renderWithProviders(
      <BlockContainer blocks={[block('world-memo'), block('world-memo')]} />,
    )

    expect(screen.getAllByText('마법의 본질')).toHaveLength(2)
    expect(anomalyEvents()).toEqual([
      { type: 'world-memo', reason: 'duplicate-type' },
    ])
  })

  it('§6 드리프트 안전망 — 선택 필드가 전부 빠진 view도 스키마 파싱을 통과한다', () => {
    // 실제 게시본은 계약 예시보다 성기다 — 색·좌표·범위 라벨 같은 선택 필드가 없이 온다.
    const sparse = {
      'character-graph': {
        animeTitle: '체인소 맨',
        seasonId: 1,
        episodeId: 1,
        episodeAbsolute: 1,
        characters: [
          {
            name: '덴지',
            alias: '덴지',
            groupTag: [],
            description: '',
            subDescription: [],
            relations: [],
          },
        ],
        relationType: [],
        relationLine: [],
      },
      'deduction-board': {
        columns: { fact: [{ title: '융합' }], evidence: [], suspicion: [] },
      },
      'ability-table': { rows: [] },
    } as const
    for (const type of Object.keys(sparse) as (keyof typeof sparse)[]) {
      const parsed = BLOCK_RENDERERS[type].schema.safeParse(sparse[type])
      expect(parsed.success, `${type} 최소 view가 스키마와 어긋난다`).toBe(true)
    }
  })

  it('§6 드리프트 안전망 — 픽스처 전 타입이 각자 스키마 파싱을 통과한다(계약이 바뀌면 여기가 먼저 깨진다)', () => {
    for (const type of FIXTURE_TYPES) {
      const parsed = BLOCK_RENDERERS[type].schema.safeParse(
        blockViewFixtures[type],
      )
      expect(parsed.success, `${type} 픽스처가 스키마와 어긋난다`).toBe(true)
    }
  })
})
