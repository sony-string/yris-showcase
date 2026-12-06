import type { RevealActivityRow, RevealRow } from '@/schemas/name-reveals'
import { MOCK_ANIME_ID, MOCK_MAX_BOUNDARY } from './review-fixtures'

/**
 * 공개 회차 목의 말뭉치 — 블록 뷰 목과 같은 작품(12)이다. 마지막 경계도 그 목의 값이라 수정 칸의 회차
 * 상한과 블록 뷰의 회차 축이 같은 수를 말한다.
 *
 * 구성(테스트가 기댄다): 인물 묶음 26개(쪽 둘) · 능력·전투 3개. 조로는 줄 셋(값 다름 — 레지스트리
 * 3화·인물 목록 끝까지 가림·별칭 2화), 나미는 줄 둘(값 같음 5화), 코비는 줄 하나(끝까지 가림), 우솝은
 * 직접 고침, 타시기·스모커는 다시 확인(풀린 값 1화·끝까지 가림), 샹크스는 역할 넷(자막·수동 포함),
 * 루피는 묶음 키에 `/`·공백·`.`이 든다. 나미 묶음에는 대상이 아닌 단서 줄이 하나 숨어 있다.
 */

export const REVEAL_MOCK_ANIME_ID = MOCK_ANIME_ID
export const REVEAL_MOCK_LAST_BOUNDARY = MOCK_MAX_BOUNDARY
/** 사람이 고친 뷰가 있는 회차 — 미리보기·저장의 「다시 볼 뷰」 수 재료다. */
export const REVEAL_ADMIN_EDITED_BOUNDARIES = [1, 2]
/** 회차 하나에 다시 만들어지는 뷰 수(언어 둘 × 블록 셋). */
export const REVEAL_VIEWS_PER_BOUNDARY = 6

export interface MockRevealGroup {
  groupKey: string
  kind: string
  firstAppearance: number | null
  rows: RevealRow[]
}

const QUIET = {
  kind: null,
  pinned: false,
  lastHumanActor: null,
  lastHumanAt: null,
  recheck: false,
  recheckSurfaces: [],
  recheckReleasedRevealStart: null,
  maskedCount: 0,
  maskPending: false,
} satisfies Partial<RevealRow>

function registry(
  key: string,
  surface: string,
  displayKo: string | null,
  revealStart: number | null,
  extra: Partial<RevealRow> = {},
): RevealRow {
  return {
    ...QUIET,
    nameKey: `registry:${key}`,
    role: 'registry',
    source: 'registry',
    surfaces: [surface],
    displayKo,
    revealStart,
    basis: 'registry',
    ...extra,
  }
}

function line(
  role: string,
  nameKey: string,
  surfaces: string[],
  revealStart: number | null,
  extra: Partial<RevealRow> = {},
): RevealRow {
  return {
    ...QUIET,
    nameKey,
    role,
    source: role === 'alias' ? 'subtitle' : role,
    surfaces,
    displayKo: null,
    revealStart,
    basis: role === 'roster' ? 'link' : role === 'alias' ? 'subtitle' : role,
    ...extra,
  }
}

const PINNED_BY = {
  pinned: true,
  basis: 'manual',
  lastHumanActor: 'admin-example4',
  lastHumanAt: '2026-10-26T05:12:00Z',
}

/** 레지스트리 한 줄만 있는 인물 — 쪽을 채우는 이름들. 가린 곳이 없어 늘 뒤쪽에 선다. */
const FILLERS: [string, string, string, number | null, number][] = [
  ['helmeppo', 'Helmeppo', '헬메포', 3, 3],
  ['morgan', 'Morgan', '모건', 3, 3],
  ['kaya', 'Kaya', '카야', 8, 8],
  ['kuro', 'Kuro', '쿠로', 9, 8],
  ['jango', 'Jango', '장고', 9, 8],
  ['sanji', 'Sanji', '상디', 6, 6],
  ['zeff', 'Zeff', '제프', 7, 6],
  ['arlong', 'Arlong', '아론', 10, 9],
  ['nojiko', 'Nojiko', '노지코', 10, 10],
  ['genzo', 'Genzo', '겐조', 10, 10],
  ['gin', 'Gin', '긴', 7, 7],
  ['fullbody', 'Fullbody', '풀바디', 7, 7],
  ['mihawk', 'Dracule Mihawk', '드라큘 미호크', 8, 8],
  ['krieg', 'Don Krieg', '돈 크리그', 7, 6],
  ['patty', 'Patty', '패티', 6, 6],
  ['carne', 'Carne', '카르네', 6, 6],
]

/** 줄 종류는 묶음 종류를 물려받는다 — 따로 정한 줄(단서)만 제 종류를 든다. */
export function createMockRevealGroups(): MockRevealGroup[] {
  return seedRevealGroups().map((group) => ({
    ...group,
    rows: group.rows.map((row) => ({ ...row, kind: row.kind ?? group.kind })),
  }))
}

function seedRevealGroups(): MockRevealGroup[] {
  return [
    {
      groupKey: 'character:zoro',
      kind: 'person',
      firstAppearance: 1,
      rows: [
        registry('zoro', 'Roronoa Zoro', '롤로노아 조로', 3, {
          maskedCount: 8,
        }),
        line(
          'roster',
          'roster:롤로노아 조로',
          ['롤로노아 조로', '조로'],
          null,
          {
            maskedCount: 4,
          },
        ),
        line('alias', 'alias:해적 사냥꾼', ['해적 사냥꾼'], 2),
      ],
    },
    {
      groupKey: 'character:nami',
      kind: 'person',
      firstAppearance: 3,
      rows: [
        registry('nami', 'Nami', '나미', 5, { maskedCount: 1 }),
        line('roster', 'roster:나미', ['나미'], 5, { maskedCount: 1 }),
        // 대상이 아닌 줄(단서) — 목록·상세에 나오지 않고, 바꾸려 하면 고칠 수 없는 이름으로 거절된다.
        line('alias', 'clue:나미의 해도', ['나미의 해도'], null, {
          kind: 'clue',
        }),
      ],
    },
    {
      groupKey: 'character:koby',
      kind: 'person',
      firstAppearance: 2,
      rows: [registry('koby', 'Koby', '코비', null, { maskedCount: 5 })],
    },
    {
      groupKey: 'character:buggy',
      kind: 'person',
      firstAppearance: 4,
      rows: [
        registry('buggy', 'Buggy', '버기', 6),
        line('roster', 'roster:버기', ['버기'], 6),
      ],
    },
    {
      groupKey: 'character:alvida',
      kind: 'person',
      firstAppearance: 2,
      rows: [registry('alvida', 'Alvida', '알비다', null)],
    },
    {
      groupKey: 'character:usopp',
      kind: 'person',
      firstAppearance: 9,
      rows: [
        registry('usopp', 'Usopp', '우솝', 9, PINNED_BY),
        line('roster', 'roster:우솝', ['우솝'], 9, PINNED_BY),
      ],
    },
    {
      groupKey: 'character:tashigi',
      kind: 'person',
      firstAppearance: 11,
      rows: [
        registry('tashigi', 'Tashigi', '타시기', 11, {
          recheck: true,
          recheckSurfaces: ['Tashigi-chan'],
          recheckReleasedRevealStart: 1,
        }),
      ],
    },
    {
      groupKey: 'character:smoker',
      kind: 'person',
      firstAppearance: 11,
      rows: [
        registry('smoker', 'Smoker', '스모커', 11, {
          recheck: true,
          recheckSurfaces: ['White Hunter', '흰 사냥꾼'],
          recheckReleasedRevealStart: null,
        }),
      ],
    },
    {
      groupKey: 'character:shanks',
      kind: 'person',
      firstAppearance: 1,
      rows: [
        registry('shanks', 'Shanks', '샹크스', 1),
        line('subtitle', 'subtitle:샹크스', ['샹크스'], 1),
        line('manual', 'manual:빨간 머리', ['빨간 머리'], 1, PINNED_BY),
      ],
    },
    {
      groupKey: 'character:monkey d. luffy/captain',
      kind: 'person',
      firstAppearance: 1,
      rows: [registry('luffy', 'Monkey D. Luffy', '몽키 D. 루피', 1)],
    },
    ...FILLERS.map(([key, surface, displayKo, revealStart, first]) => ({
      groupKey: `character:${key}`,
      kind: 'person',
      firstAppearance: first,
      rows: [registry(key, surface, displayKo, revealStart)],
    })),
    {
      groupKey: 'ability:three-sword-style',
      kind: 'ability',
      firstAppearance: 2,
      rows: [
        registry('three-sword-style', 'Three Sword Style', '삼도류', 5, {
          maskedCount: 7,
        }),
      ],
    },
    {
      groupKey: 'ability:haki',
      kind: 'ability',
      firstAppearance: 4,
      rows: [registry('haki', 'Haki', '패기', null, { maskedCount: 3 })],
    },
    {
      groupKey: 'battle:zoro-vs-morgan',
      kind: 'battle',
      firstAppearance: 3,
      rows: [
        registry('zoro-vs-morgan', 'Zoro vs. Morgan', '조로 대 모건', 4, {
          maskedCount: 2,
        }),
      ],
    },
  ]
}

function change(
  changeId: number,
  seed: Pick<
    RevealActivityRow,
    'nameKey' | 'groupKey' | 'surface' | 'changeKind' | 'before' | 'after'
  > &
    Partial<RevealActivityRow>,
): RevealActivityRow {
  return {
    changeId,
    kind: 'person',
    beforeBasis: 'registry',
    afterBasis: 'manual',
    addedSurfaces: [],
    actor: 'admin-example4',
    reason: null,
    jobId: null,
    createdAt: `2026-10-${String(1 + Math.floor(changeId / 2)).padStart(2, '0')}T0${changeId % 10}:00:00Z`,
    ...seed,
  }
}

/**
 * 변경 기록 23건(쪽 둘) — 저장·자동값으로·고정 풀림이 섞이고, 고정 풀림은 행위자가 파이프라인이며
 * 새 표기를 싣는다. 표기가 없는 줄(`surface` null)은 이름 키로 그린다.
 */
export function createMockRevealChanges(): RevealActivityRow[] {
  const filler = Array.from({ length: 20 }, (_, index) =>
    change(index + 1, {
      nameKey: `registry:${FILLERS[index % FILLERS.length][0]}`,
      groupKey: `character:${FILLERS[index % FILLERS.length][0]}`,
      surface: FILLERS[index % FILLERS.length][1],
      changeKind: 'save',
      before: 5,
      after: 6,
      reason: `${index + 1}화 자막 확인`,
    }),
  )
  return [
    ...filler,
    change(21, {
      nameKey: 'registry:usopp',
      groupKey: 'character:usopp',
      surface: 'Usopp',
      changeKind: 'save',
      before: 11,
      after: 9,
      reason: '9화 자막에서 「우솝」으로 불림',
    }),
    change(22, {
      nameKey: 'registry:tashigi',
      groupKey: 'character:tashigi',
      surface: 'Tashigi',
      changeKind: 'pin_released',
      before: 1,
      after: 11,
      beforeBasis: 'manual',
      afterBasis: 'registry',
      addedSurfaces: ['Tashigi-chan'],
      actor: 'pipeline',
      jobId: 'job-0042',
    }),
    change(23, {
      nameKey: 'roster:헬메포',
      groupKey: 'character:helmeppo',
      surface: null,
      changeKind: 'revert',
      before: 3,
      after: 3,
      beforeBasis: 'manual',
      afterBasis: null,
      reason: '자동값이 맞음',
    }),
  ]
}
