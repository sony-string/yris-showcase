import { describe, expect, it } from 'vitest'
import type { FactPendingCommand } from '@/schemas/fact-list'
import { overlappingCommands, rangesOverlap } from './fact-command-overlap'
import type { FactCommandRange } from './fact-command-overlap'

const item = (path: string, action = 'correct'): FactCommandRange => ({
  scope: 'item',
  action,
  episode: 7,
  foldKey: 'eren',
  path,
})
const factRemoval: FactCommandRange = {
  scope: 'fact',
  action: 'remove',
  episode: 7,
  foldKey: 'eren',
  path: '',
}
const subjectRemoval = (foldKey: string): FactCommandRange => ({
  scope: 'subject',
  action: 'remove',
  episode: null,
  foldKey,
  path: '',
})

describe('rangesOverlap', () => {
  it.each([
    [
      '회차 사실 삭제 대기 · 항목 고치기는 겹친다',
      factRemoval,
      item('characters.0.relations.1'),
      true,
    ],
    [
      '다른 항목 고치기끼리는 겹치지 않는다',
      item('characters.0.relations.0'),
      item('characters.0.relations.1'),
      false,
    ],
    [
      '대상 전체 삭제 대기는 무엇과도 겹친다',
      subjectRemoval('eren'),
      item('characters.0'),
      true,
    ],
    [
      '합쳐진 키의 대상 전체 삭제 대기도 겹친다',
      subjectRemoval('eren-alt'),
      item(''),
      true,
    ],
    [
      '루트 고치기 대기 · 새 항목 고치기는 공존한다',
      item(''),
      item('characters.0'),
      false,
    ],
    [
      '항목 삭제 대기 · 새 루트 고치기는 공존한다',
      item('characters.0', 'remove'),
      item(''),
      false,
    ],
    ['루트 고치기끼리는 겹친다', item(''), item(''), true],
    ['루트 고치기 대기 · 회차 사실 삭제는 겹친다', item(''), factRemoval, true],
    [
      '삭제 경로 아래 항목 고치기는 겹친다',
      item('characters.0', 'remove'),
      item('characters.0.relations.1'),
      true,
    ],
    [
      '다른 회차 사실끼리는 겹치지 않는다',
      factRemoval,
      { ...item('characters.0'), episode: 3 },
      false,
    ],
  ])('%s', (_, a, b, expected) => {
    expect(rangesOverlap(a, b)).toBe(expected)
    expect(rangesOverlap(b, a)).toBe(expected)
  })
})

function command(
  commandId: string,
  overrides: Partial<FactPendingCommand>,
): FactPendingCommand {
  return {
    commandId,
    scope: 'item',
    action: 'correct',
    factPath: null,
    correctedFields: null,
    actorName: 'admin-example2',
    createdAt: '2026-10-19T09:00:00Z',
    digestFailure: null,
    ...overrides,
  }
}

describe('overlappingCommands', () => {
  const fact = { episode: 7, foldKey: 'eren' }

  it('한 대기 명령이 여러 항목과 겹쳐도 한 번만, 적재 순으로 돌려준다', () => {
    const removal = command('c-fact', {
      scope: 'fact',
      action: 'remove',
      createdAt: '2026-10-19T10:00:00Z',
    })
    const correction = command('c-item', {
      factPath: 'characters.0.relations.0',
      createdAt: '2026-10-19T08:00:00Z',
    })
    const other = command('c-other', { factPath: 'characters.0.relations.2' })

    const result = overlappingCommands(
      [removal, correction, other, removal].map((entry) => ({
        command: entry,
        fact,
      })),
      [item('characters.0.relations.0'), item('characters.0.relations.1')],
    )

    expect(result.map((entry) => entry.commandId)).toStrictEqual([
      'c-item',
      'c-fact',
    ])
  })
})
