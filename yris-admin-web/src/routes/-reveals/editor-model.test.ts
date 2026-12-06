import { describe, expect, it } from 'vitest'
import type { RevealGroup, RevealRow } from '@/schemas/name-reveals'
import {
  buildRevertRows,
  buildSaveRows,
  bulkValue,
  canSave,
  changedLines,
  createEditorState,
  hasModeToggle,
  lineSurfaces,
  mergeConflictRows,
  previewFingerprint,
  reasonProblem,
  resetLine,
  setBulkDraft,
  setLineDraft,
  surfaceCount,
  switchMode,
} from './editor-model'

function row(
  nameKey: string,
  revealStart: number | null,
  extra: Partial<RevealRow> = {},
): RevealRow {
  return {
    nameKey,
    kind: null,
    role: 'registry',
    source: 'registry',
    surfaces: [nameKey],
    displayKo: null,
    revealStart,
    basis: 'registry',
    pinned: false,
    lastHumanActor: null,
    lastHumanAt: null,
    recheck: false,
    recheckSurfaces: [],
    recheckReleasedRevealStart: null,
    maskedCount: 0,
    maskPending: false,
    ...extra,
  }
}

function group(rows: RevealRow[]): RevealGroup {
  return {
    groupRef: 'ref',
    groupKey: 'character:zoro',
    kind: 'person',
    nameKo: '롤로노아 조로',
    nameEn: 'Roronoa Zoro',
    firstAppearance: 1,
    lastBoundary: 12,
    rows,
  }
}

const ZORO = group([
  row('registry:zoro', 3, {
    surfaces: ['Roronoa Zoro'],
    displayKo: '롤로노아 조로',
  }),
  row('roster:조로', null, {
    role: 'roster',
    surfaces: ['롤로노아 조로', '조로'],
    basis: 'link',
  }),
  row('alias:해적 사냥꾼', 2, { role: 'alias', basis: 'subtitle' }),
])
const NAMI = group([row('registry:nami', 5), row('roster:나미', 5)])

describe('createEditorState', () => {
  it('줄 값이 같으면 일괄, 다르면 표기별, 줄이 하나면 전환 없이 일괄로 연다', () => {
    const single = createEditorState(group([row('registry:koby', null)]))

    expect(createEditorState(NAMI).mode).toBe('bulk')
    expect(createEditorState(ZORO).mode).toBe('perLine')
    expect(single.mode).toBe('bulk')
    expect(hasModeToggle(single)).toBe(false)
    expect(hasModeToggle(createEditorState(ZORO))).toBe(true)
  })
})

describe('createEditorState 줄 종류', () => {
  it('줄 종류가 있으면 그 종류를, 없으면 묶음 종류를 쓴다', () => {
    const state = createEditorState(
      group([
        row('registry:zoro', 3),
        row('ability:santoryu', 5, { kind: 'ability' }),
      ]),
    )

    expect(state.lines.map((line) => line.kind)).toStrictEqual([
      'person',
      'ability',
    ])
  })
})

describe('switchMode', () => {
  it('일괄에서 정한 값은 표기별로 넘어가도 모든 줄에 남는다', () => {
    const bulk = setBulkDraft(switchMode(createEditorState(ZORO), 'bulk'), 1)
    const perLine = switchMode(bulk, 'perLine')

    expect(perLine.lines.map((line) => line.draft)).toStrictEqual([1, 1, 1])
    expect(changedLines(perLine)).toHaveLength(3)
  })

  it('표기별에서 한 줄만 지금 값으로 돌리면 그 줄만 바뀐 줄에서 빠진다', () => {
    const perLine = switchMode(
      setBulkDraft(switchMode(createEditorState(ZORO), 'bulk'), 1),
      'perLine',
    )
    const next = setLineDraft(perLine, 'alias:해적 사냥꾼', 2)

    expect(changedLines(next).map((line) => line.nameKey)).toStrictEqual([
      'registry:zoro',
      'roster:조로',
    ])
    expect(changedLines(resetLine(next, 'roster:조로'))).toHaveLength(1)
  })

  it('표기별에서 일괄로 바꾸면 첫 줄 값을 보여 주기만 하고 줄 값은 건드리지 않는다', () => {
    const bulk = switchMode(createEditorState(ZORO), 'bulk')

    expect(bulkValue(bulk)).toBe(3)
    expect(bulk.lines.map((line) => line.draft)).toStrictEqual([
      undefined,
      undefined,
      undefined,
    ])
    expect(bulk.bulkOverrides).toBe(true)
    expect(changedLines(bulk)).toStrictEqual([])
    expect(canSave({ ...bulk, reason: '확인' })).toBe(false)
  })

  it('일괄을 들여다보고 값을 안 바꾼 채 표기별로 돌아오면 전환 전 줄 값이 그대로다', () => {
    const edited = setLineDraft(createEditorState(ZORO), 'registry:zoro', 1)
    const back = switchMode(switchMode(edited, 'bulk'), 'perLine')

    expect(back.lines.map((line) => line.draft)).toStrictEqual([
      1,
      undefined,
      undefined,
    ])
    expect(changedLines(back).map((line) => line.nameKey)).toStrictEqual([
      'registry:zoro',
    ])
  })

  it('일괄 값을 바꾼 뒤 표기별로 가면 모든 줄이 그 값으로 채워진다', () => {
    const bulk = setBulkDraft(switchMode(createEditorState(ZORO), 'bulk'), 4)
    const perLine = switchMode(bulk, 'perLine')

    expect(perLine.lines.map((line) => line.draft)).toStrictEqual([4, 4, 4])
  })

  it('표기별에서 고친 뒤 다시 일괄로 가면 앞서 정한 일괄 값이 되살아나지 않는다', () => {
    const once = switchMode(
      setBulkDraft(switchMode(createEditorState(ZORO), 'bulk'), 4),
      'perLine',
    )
    const again = switchMode(setLineDraft(once, 'alias:해적 사냥꾼', 2), 'bulk')

    expect(again.bulkDraft).toBe(undefined)
    expect(bulkValue(again)).toBe(4)
  })

  it('값이 같은 줄들을 일괄로 바꾸면 덮어쓴다는 표시를 남기지 않는다', () => {
    const state = switchMode(
      switchMode(createEditorState(NAMI), 'perLine'),
      'bulk',
    )

    expect(state.bulkOverrides).toBe(false)
  })
})

describe('canSave', () => {
  it('바뀐 줄이 없거나 사유가 비거나 1,001자면 저장할 수 없다', () => {
    const changed = setBulkDraft(createEditorState(NAMI), 3)

    expect(canSave({ ...createEditorState(NAMI), reason: '확인' })).toBe(false)
    expect(canSave({ ...changed, reason: '   ' })).toBe(false)
    expect(canSave({ ...changed, reason: '가'.repeat(1001) })).toBe(false)
    expect(canSave({ ...changed, reason: ' 3화 자막 ' })).toBe(true)
    expect(reasonProblem('가'.repeat(1001))).toBe('tooLong')
    expect(reasonProblem('')).toBe('empty')
  })

  it('일괄 값을 지금 값과 같게 두면 바뀐 줄이 없다', () => {
    const same = setBulkDraft(createEditorState(NAMI), 5)

    expect(changedLines(same)).toStrictEqual([])
  })
})

describe('buildSaveRows', () => {
  it('일괄은 모든 줄을 바뀐 줄로 같은 값과 함께 보낸다', () => {
    const state = setBulkDraft(createEditorState(NAMI), 3)

    expect(buildSaveRows(state)).toStrictEqual([
      {
        nameKey: 'registry:nami',
        seenRevealStart: 5,
        seenBasis: 'registry',
        change: true,
        revealStart: 3,
      },
      {
        nameKey: 'roster:나미',
        seenRevealStart: 5,
        seenBasis: 'registry',
        change: true,
        revealStart: 3,
      },
    ])
  })

  it('일괄에서 값이 이미 같은 줄도 change로 보낸다', () => {
    const state = setBulkDraft(switchMode(createEditorState(ZORO), 'bulk'), 3)

    expect(
      buildSaveRows(state).map((line) => [line.change, line.revealStart]),
    ).toStrictEqual([
      [true, 3],
      [true, 3],
      [true, 3],
    ])
  })

  it('표기별은 바뀐 줄만 change가 참이고 나머지는 지금 값을 싣는다', () => {
    const state = setLineDraft(createEditorState(ZORO), 'roster:조로', null)
    const withEnd = setLineDraft(state, 'registry:zoro', 1)

    expect(buildSaveRows(withEnd)).toStrictEqual([
      {
        nameKey: 'registry:zoro',
        seenRevealStart: 3,
        seenBasis: 'registry',
        change: true,
        revealStart: 1,
      },
      {
        nameKey: 'roster:조로',
        seenRevealStart: null,
        seenBasis: 'link',
        change: false,
        revealStart: null,
      },
      {
        nameKey: 'alias:해적 사냥꾼',
        seenRevealStart: 2,
        seenBasis: 'subtitle',
        change: false,
        revealStart: 2,
      },
    ])
  })

  it('미리보기 지문은 바뀐 줄의 이름 키와 새 값만 정렬해 잇는다', () => {
    const state = setLineDraft(
      setLineDraft(createEditorState(ZORO), 'roster:조로', 1),
      'alias:해적 사냥꾼',
      null,
    )

    expect(previewFingerprint(buildSaveRows(state))).toBe(
      'alias:해적 사냥꾼=end|roster:조로=1',
    )
    expect(previewFingerprint(buildSaveRows(createEditorState(ZORO)))).toBe('')
  })
})

describe('buildRevertRows', () => {
  it('줄 전부를 싣고 고정 줄만 revert가 참이다', () => {
    expect(
      buildRevertRows([
        row('registry:usopp', 9, { pinned: true, basis: 'manual' }),
        row('roster:우솝', 9),
      ]),
    ).toStrictEqual([
      {
        nameKey: 'registry:usopp',
        seenRevealStart: 9,
        seenBasis: 'manual',
        revert: true,
      },
      {
        nameKey: 'roster:우솝',
        seenRevealStart: 9,
        seenBasis: 'registry',
        revert: false,
      },
    ])
  })
})

describe('mergeConflictRows', () => {
  it('지금 값으로 seen을 바꾸고 달라진 줄에 표시하며 넣은 값·사유·모드는 지킨다', () => {
    const edited = {
      ...setLineDraft(createEditorState(ZORO), 'registry:zoro', 1),
      reason: '1화 자막',
    }
    const merged = mergeConflictRows(edited, [
      ZORO.rows[0],
      { ...ZORO.rows[1], revealStart: 4, basis: 'manual' },
      ZORO.rows[2],
    ])

    expect(merged.reason).toBe('1화 자막')
    expect(merged.mode).toBe('perLine')
    expect(merged.lines[0].draft).toBe(1)
    expect(merged.lines.map((line) => line.justChanged)).toStrictEqual([
      false,
      true,
      false,
    ])
    expect(merged.lines[1].seenRevealStart).toBe(4)
    expect(merged.lines[1].seenBasis).toBe('manual')
  })

  it('새 줄은 바꾸지 않은 줄로 더하고 없어진 줄은 뺀다', () => {
    const merged = mergeConflictRows(createEditorState(ZORO), [
      ZORO.rows[0],
      ZORO.rows[2],
      row('subtitle:조로', 1, { role: 'subtitle' }),
    ])

    expect(
      merged.lines.map((line) => [line.nameKey, line.draft]),
    ).toStrictEqual([
      ['registry:zoro', undefined],
      ['alias:해적 사냥꾼', undefined],
      ['subtitle:조로', undefined],
    ])
  })

  it('일괄 값은 충돌 뒤 더해진 줄에도 실린다', () => {
    const bulk = setBulkDraft(createEditorState(NAMI), 3)
    const merged = mergeConflictRows(bulk, [
      ...NAMI.rows,
      row('alias:고양이 도둑', 5),
    ])

    expect(buildSaveRows(merged).map((line) => line.revealStart)).toStrictEqual(
      [3, 3, 3],
    )
  })
})

describe('surfaceCount', () => {
  it('줄 표기와 한국어 표기를 합쳐 서로 다른 수를 세고 줄 표기는 겹침 없이 잇는다', () => {
    const state = createEditorState(ZORO)

    expect(surfaceCount(state.lines)).toBe(4)
    expect(lineSurfaces(state.lines[0])).toBe('Roronoa Zoro · 롤로노아 조로')
  })
})
