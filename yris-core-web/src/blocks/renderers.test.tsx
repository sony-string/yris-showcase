import { screen, within } from '@testing-library/react'
import { beforeAll, describe, expect, it } from 'vitest'
import {
  AbilityTableBlock,
  BattleRecordBlock,
  ClueBoardBlock,
  DeductionBoardBlock,
  EpisodeSummaryBlock,
  SeasonSummaryBlock,
  TimelineBlock,
  WorldMemoBlock,
} from '@/blocks/renderers'
import { i18n } from '@/lib/i18n'
import { renderWithProviders } from '@/test/test-utils'
import { blockViewFixtures } from '@/mocks/block-views'
import {
  abilityTableSchema,
  battleRecordSchema,
  clueBoardSchema,
  deductionBoardSchema,
  episodeSummarySchema,
  seasonSummarySchema,
  timelineSchema,
  worldMemoSchema,
} from '@/schemas/blocks'

/**
 * 표준 렌더러가 계약 view(`contracts/fe-view/`)의 필드를 화면에 싣는지 — 블록별 구현 테스트다
 * (SPEC-FDH-7-block-registry §4: 계약 케이스는 registry.test, 렌더러별 정상 렌더는 여기).
 * 시각이 아니라 시맨틱(제목·목록·표·용어 정의)만 단언한다.
 */

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

describe('표준 블록 렌더러 — 계약 view 렌더', () => {
  it('회차별 요약은 시놉시스와 전개 비트를 받은 순서대로 그린다', () => {
    const view = episodeSummarySchema.parse(
      blockViewFixtures['episode-summary'],
    )
    renderWithProviders(<EpisodeSummaryBlock view={view} />)

    expect(screen.getByText(view.synopsisText)).toBeInTheDocument()
    expect(
      screen.getAllByRole('heading', { level: 3 }).map((h) => h.textContent),
    ).toEqual(['검의 마을 도착', '뽑히지 않는 검', '영웅의 정의'])
  })

  it('시즌별 요약은 시즌마다 제목·회차 범위·본문을 그린다', () => {
    const view = seasonSummarySchema.parse(blockViewFixtures['season-summary'])
    renderWithProviders(<SeasonSummaryBlock view={view} />)

    const cards = screen.getAllByRole('listitem')
    expect(cards).toHaveLength(3)
    expect(
      within(cards[1]).getByRole('heading', {
        level: 3,
        name: '북부 고원의 마족',
      }),
    ).toBeInTheDocument()
    expect(within(cards[1]).getByText('5–16화')).toBeInTheDocument()
    expect(
      within(cards[1]).getByText(/오레올로 향하는 길목에서/),
    ).toBeInTheDocument()
  })

  it('시즌별 요약은 한 회차뿐인 시즌의 범위를 그 회차 하나로 적는다', () => {
    renderWithProviders(
      <SeasonSummaryBlock
        view={{
          season: [
            {
              seasonNum: 1,
              summaryTitle: '시즌 1',
              startEpNum: 1,
              endEpNum: 1,
              summaryDescription: '',
            },
          ],
        }}
      />,
    )

    expect(screen.getByText('1화')).toBeInTheDocument()
  })

  it('단서 정리는 단서마다 나온 회차를 붙인다', () => {
    const view = clueBoardSchema.parse(blockViewFixtures['clue-board'])
    renderWithProviders(<ClueBoardBlock view={view} />)

    const cards = screen.getAllByRole('listitem')
    expect(cards).toHaveLength(3)
    expect(
      within(cards[0]).getByRole('heading', {
        level: 3,
        name: '단두대의 아우라의 천칭',
      }),
    ).toBeInTheDocument()
    expect(within(cards[0]).getByText('S1 · 10화')).toBeInTheDocument()
  })

  it('최근 타임라인은 받은 순서로 그리고 경계 회차 항목에만 「지금 여기」를 붙인다', () => {
    const view = timelineSchema.parse(blockViewFixtures.timeline)
    renderWithProviders(<TimelineBlock view={view} />)

    const entries = screen.getAllByRole('listitem')
    expect(
      entries.map(
        (entry) => within(entry).getByRole('heading', { level: 3 }).textContent,
      ),
    ).toEqual(['그라나트의 요새 도시', '마차 여정과 휴식', '검의 마을'])
    expect(within(entries[0]).getByText('S1 · 8화')).toBeInTheDocument()
    expect(within(entries[0]).queryByText('지금 여기')).toBeNull()
    expect(within(entries[2]).getByText('지금 여기')).toBeInTheDocument()
  })

  it('세계관 메모는 메모마다 제목과 본문을 그린다', () => {
    const view = worldMemoSchema.parse(blockViewFixtures['world-memo'])
    renderWithProviders(<WorldMemoBlock view={view} />)

    expect(screen.getAllByRole('listitem')).toHaveLength(4)
    expect(
      screen.getByRole('heading', { level: 3, name: '엘프의 시간 감각' }),
    ).toBeInTheDocument()
  })

  it('전투 기록은 끝난 전투의 회차 범위·장소·발단·진영·결과·영향을 그린다', () => {
    const view = battleRecordSchema.parse(blockViewFixtures['battle-record'])
    renderWithProviders(<BattleRecordBlock view={view} />)

    expect(screen.getByText(view.note)).toBeInTheDocument()
    const ended = screen.getByRole('article', {
      name: '단두대의 아우라 토벌전',
    })
    expect(within(ended).getByText('칠붕현 vs 프리렌 일행')).toBeInTheDocument()
    expect(within(ended).getByText('8–10화')).toBeInTheDocument()
    expect(within(ended).getByText('종료')).toBeInTheDocument()
    expect(definition(ended, '장소')).toHaveTextContent('그라나트 백작령')
    expect(definition(ended, '발단')).toHaveTextContent('인간 영토를 침공')
    // 진영 이름표는 payload 값(`sidesLabel`) 그대로다.
    const sides = definition(ended, '교전 세력')
    expect(sides).toHaveTextContent('프리렌 일행')
    expect(sides).toHaveTextContent('참여')
    expect(sides).toHaveTextContent('페른 · 슈타르크')
    expect(sides).toHaveTextContent('칠붕현 (마족)')
    expect(definition(ended, '결과')).toHaveTextContent('프리렌 일행의 승리')
    expect(definition(ended, '영향')).toHaveTextContent('북부 마족 전력 약화')
  })

  it('전투 기록은 끝나지 않은 전투의 결과 자리에 진행 중임을 적고 영향을 세우지 않는다', () => {
    const view = battleRecordSchema.parse(blockViewFixtures['battle-record'])
    renderWithProviders(<BattleRecordBlock view={view} />)

    const ongoing = screen.getByRole('article', {
      name: '북부 고원의 마족 추격전',
    })
    expect(within(ongoing).getByText('11화~')).toBeInTheDocument()
    expect(within(ongoing).getByText('진행 중')).toBeInTheDocument()
    expect(definition(ongoing, '결과')).toHaveTextContent(
      '아직 진행 중이에요. 결과는 전투가 끝난 회차에서 공개돼요.',
    )
    expect(within(ongoing).queryByText('영향')).toBeNull()
    expect(definition(ongoing, '참여자')).toHaveTextContent('프리렌 일행')
  })

  it('증거/추론 보드는 사실·증거·추론·의심 네 열을 고정 순서로 그리고 열마다 개수를 적는다', () => {
    const view = deductionBoardSchema.parse(
      blockViewFixtures['deduction-board'],
    )
    renderWithProviders(<DeductionBoardBlock view={view} />)

    expect(screen.getByText('단두대의 아우라')).toBeInTheDocument()
    const columns = screen.getAllByRole('region')
    expect(columns.map((column) => column.getAttribute('aria-label'))).toEqual([
      '사실',
      '증거',
      '추론',
      '의심',
    ])
    expect(within(columns[0]).getAllByRole('listitem')).toHaveLength(2)
    expect(
      within(columns[2]).getByRole('heading', {
        level: 4,
        name: '마력 은폐로 천칭을 역전시킬 수 있다',
      }),
    ).toBeInTheDocument()
    expect(
      within(columns[2]).getByText(
        '은폐를 풀면 천칭이 한순간에 프리렌 쪽으로 기운다.',
      ),
    ).toBeInTheDocument()
  })

  it('증거/추론 보드는 추론 열이 없는 view도 빈 열로 그린다', () => {
    renderWithProviders(
      <DeductionBoardBlock
        view={{
          columns: {
            fact: [{ title: '포치타와 덴지의 융합' }],
            evidence: [],
            suspicion: [],
          },
        }}
      />,
    )

    const inference = screen.getByRole('region', { name: '추론' })
    expect(within(inference).queryAllByRole('listitem')).toHaveLength(0)
    expect(
      screen.getByRole('heading', { level: 4, name: '포치타와 덴지의 융합' }),
    ).toBeInTheDocument()
  })

  it('능력 정리는 사용자·능력·설명 세 열로 그리고 설명이 빈 행도 유지한다', () => {
    const view = abilityTableSchema.parse(blockViewFixtures['ability-table'])
    renderWithProviders(<AbilityTableBlock view={view} />)

    expect(screen.getByText(view.caption ?? '')).toBeInTheDocument()
    const rows = within(screen.getByRole('table')).getAllByRole('row')
    expect(rows).toHaveLength(5)
    expect(
      within(rows[1])
        .getAllByRole('cell')
        .map((cell) => cell.textContent),
    ).toEqual([
      '프리렌',
      '일반 공격 마법 (조르트라크)',
      expect.stringContaining('마력을 모아 영창 후 발사하는'),
    ])
    expect(
      within(rows[4])
        .getAllByRole('cell')
        .map((cell) => cell.textContent),
    ).toEqual(['아우라', "천칭 '아우슈라겐'", ''])
  })
})

/** 용어 정의 목록에서 `term`에 딸린 설명 칸을 찾는다. */
function definition(container: HTMLElement, term: string): HTMLElement {
  const label = within(container).getByText(term, { selector: 'dt' })
  return label.nextElementSibling as HTMLElement
}
