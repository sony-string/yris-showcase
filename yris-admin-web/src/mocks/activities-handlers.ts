import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { COMMAND_PAGE_SIZE } from '@/api/activities'
import type { CommandRow, TransitionRow } from '@/schemas/activities'

/**
 * 활동 기록 목 — 명령 기록(SPEC-FDH-144-commands §3) · 상태 전이(SPEC-FDH-144-transitions §3).
 * 계약 정본은 ARCH-FDH-144 §5.
 *
 * **목이 곧 계약 예시다** — 세 상태(소화 대기·소화됨·취소됨) · 라벨 조인과 폴백 · 수리 지침이 있는
 * 재생성 · 모르는 유형·상태와 초과 필드 · 유형마다 다른 JSONB 키가 한 말뭉치에 다 들어 있는 것은
 * 그 값마다 화면이 달라야 하기 때문이다. 필터·정렬·페이징·요약도 서버 규칙 그대로 흉내 낸다 —
 * 화면은 그 결과를 그릴 뿐 계산하지 않는다(ARCH §6 LD-1).
 *
 * 명령 말뭉치 47건의 구성(케이스 7·9·12·25가 이 수에 기댄다): 표기 교정 6건 · 적재자 김민우 11건 ·
 * 소화됨 3건 · 취소됨 2건. 전이 말뭉치 312건(전이 케이스 8·15): 한 트랜잭션의 동시각 3건 ·
 * `unattributed` 사람·파이프라인 양쪽 · 첫 상태(`fromStatus` null) · 모르는 원인·블록 + 초과 필드.
 */

function problem(status: number, type: string, detail: string) {
  // `detail`은 진단용이다 — 화면은 슬러그로만 분기한다(SPEC §3).
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

/** 말뭉치가 있는 작품. */
export const ACTIVITY_ANIME_ID = 21
/** 등록은 됐고 명령이 한 건도 없는 작품 — 「기록 없음」 상태의 예시다. */
export const EMPTY_ACTIVITY_ANIME_ID = 22

/** 서버 `CommandGroup`의 미러 — 갈래 슬러그 → 유형 목록. 정의의 소유자는 서버다. */
const GROUPS: Record<string, string[]> = {
  'block-feedback': ['block_regen', 'delta_correct', 'retranslate'],
  exposure: ['soft_hide', 'soft_hide_release'],
  glossary: ['glossary_correct'],
  subtitle: ['subtitle_absence_confirm'],
  'song-link': ['song_link_confirm', 'song_link_reject'],
  'source-mapping': ['mapping_correct', 'source_mapping_correct'],
  enrichment: ['enrich_promote', 'enrich_reject'],
  character: [
    'entity_merge',
    'entity_unmerge',
    'cast_designate',
    'cast_designate_clear',
    'portrait_reveal',
    'portrait_reveal_clear',
    'entity_split',
    'entity_split_clear',
  ],
}

function commandId(sequence: number) {
  return `00000000-0000-4000-8000-${String(sequence).padStart(12, '0')}`
}

type RowSeed = Pick<
  CommandRow,
  'commandType' | 'targetKey' | 'actorName' | 'createdAt' | 'targetLabel'
> &
  Partial<CommandRow>

let sequence = 0

function row(seed: RowSeed): CommandRow {
  sequence += 1
  return {
    commandId: commandId(sequence),
    animeId: ACTIVITY_ANIME_ID,
    correction: null,
    prior: null,
    instruction: null,
    reason: null,
    fulfilled: false,
    fulfilledAt: null,
    canceledAt: null,
    canceledBy: null,
    cancelReason: null,
    activityState: 'open',
    ...seed,
  }
}

/** 눈에 띄는 14건 — 화면이 갈라지는 값마다 한 건씩. */
const NOTABLE_ROWS: CommandRow[] = [
  // US-1.2 — 표기 교정 소화 대기. 케이스 19의 값이다.
  row({
    commandType: 'glossary_correct',
    targetKey: { entity_id: '21:term:marines' },
    prior: {
      entity_id: '21:term:marines',
      display_ko: '해병대',
      is_person: false,
    },
    correction: { display_ko: '해군' },
    reason: '표기 통일 — 자막 표기와 위키 표기가 갈림',
    actorName: '김민우',
    createdAt: '2026-08-06T02:20:00Z',
    targetLabel: '표기 교정 · Marines',
  }),
  // US-1.3 — 수기 입력한 곡 링크 승인을 소화 전에 회수. 케이스 20의 값이다.
  row({
    commandType: 'song_link_confirm',
    targetKey: {
      song_key: '21:op:1',
      link_id: '4d2f1c0e-9b7a-4c3d-8e5f-6a7b8c9d0e1f',
    },
    correction: {
      url: 'https://www.youtube.com/watch?v=4Vk0LItAhwI',
      platform: 'youtube',
    },
    reason: '공식 채널 영상으로 수기 등재',
    actorName: '김영표',
    createdAt: '2026-08-05T14:10:00Z',
    canceledAt: '2026-08-05T14:40:00Z',
    canceledBy: '김민우',
    cancelReason: '실수 적재 — URL 재확인 필요',
    activityState: 'canceled',
    targetLabel: '곡 링크 · YouTube · 21:op:1',
  }),
  // 수리 지침이 있는 재생성 — 고칠 값이 없어 전후 값 줄이 생략된다.
  row({
    commandType: 'block_regen',
    targetKey: { episode_ordinal: 3, lang: 'ko', view: 'evidence' },
    instruction: '추론 근거 2번 문단이 자막과 어긋남 — 12:40 구간을 다시 볼 것',
    reason: '증거 보드 오류',
    actorName: '김민우',
    createdAt: '2026-08-05T11:00:00Z',
    targetLabel: '3화 · KO · 증거/추론 보드',
  }),
  // 화면이 모르는 유형·상태와 초과 필드 — 케이스 23. 슬러그 원값이 그대로 서야 한다.
  {
    ...row({
      commandType: 'future_command',
      targetKey: { scope: 'anime' },
      actorName: '박서연',
      createdAt: '2026-08-05T09:30:00Z',
      activityState: 'archived',
      targetLabel: 'future_command · scope=anime',
    }),
    priority: 'low',
  } as CommandRow,
  // 라벨 폴백 — 표에 없는 대상은 슬러그 + 키 요약이다(케이스 5의 화면 쪽).
  row({
    commandType: 'soft_hide',
    targetKey: { block_id: 'blk-0042' },
    reason: '스포일러 신고',
    actorName: '김민우',
    createdAt: '2026-08-04T18:00:00Z',
    targetLabel: 'soft_hide · block_id=blk-0042',
  }),
  row({
    commandType: 'glossary_correct',
    targetKey: { entity_id: '21:person:luffy' },
    prior: {
      entity_id: '21:person:luffy',
      display_ko: '루피',
      is_person: true,
    },
    correction: { display_ko: '몽키 D. 루피' },
    reason: '풀네임 표기',
    actorName: '손의현',
    createdAt: '2026-08-04T10:00:00Z',
    fulfilled: true,
    fulfilledAt: '2026-08-04T11:00:00Z',
    activityState: 'fulfilled',
    targetLabel: '표기 교정 · Monkey D. Luffy',
  }),
  row({
    commandType: 'soft_hide_release',
    targetKey: { block_id: 'blk-0017' },
    actorName: '박서연',
    createdAt: '2026-08-03T16:00:00Z',
    fulfilled: true,
    fulfilledAt: '2026-08-03T17:00:00Z',
    activityState: 'fulfilled',
    targetLabel: 'soft_hide_release · block_id=blk-0017',
  }),
  // 자막 매핑 교정 — `prior`가 값 없는 키만 든 객체다(SPEC §8).
  row({
    commandType: 'mapping_correct',
    targetKey: { source_name: 'subs-ko', entry: 'S01E04.srt' },
    prior: { episode_ordinal: null, is_resolved: false },
    correction: { episode_ordinal: 4 },
    actorName: '김민우',
    createdAt: '2026-08-03T09:15:00Z',
    targetLabel: '자막 매핑 · subs-ko/S01E04.srt',
  }),
  row({
    commandType: 'enrich_reject',
    targetKey: { candidate_id: 'c9d1e2f3-0a1b-4c2d-9e3f-4a5b6c7d8e9f' },
    reason: '중복 후보',
    actorName: '손의현',
    createdAt: '2026-08-02T15:00:00Z',
    canceledAt: '2026-08-02T15:05:00Z',
    canceledBy: '손의현',
    cancelReason: '잘못 누름',
    activityState: 'canceled',
    targetLabel: '보강 후보 · c9d1e2f3-0a1b-4c2d-9e3f-4a5b6c7d8e9f',
  }),
  row({
    commandType: 'subtitle_absence_confirm',
    targetKey: { episode_ordinal: 7 },
    actorName: '박서연',
    createdAt: '2026-08-02T08:00:00Z',
    fulfilled: true,
    fulfilledAt: '2026-08-02T09:00:00Z',
    activityState: 'fulfilled',
    targetLabel: '자막 부재 · 7화',
  }),
  row({
    commandType: 'retranslate',
    targetKey: { episode_ordinal: 2, lang: 'en', view: 'summary' },
    instruction: '고유명사는 글로서리 표기를 따를 것',
    actorName: '손의현',
    createdAt: '2026-08-01T13:00:00Z',
    targetLabel: '2화 · EN · 요약 보드',
  }),
  // 요약 키가 하나도 없는 전후 값 — 값들을 이어 붙인 폴백 요약이 선다.
  row({
    commandType: 'delta_correct',
    targetKey: { episode_ordinal: 1, lang: 'ko', view: 'timeline' },
    prior: { text: '루피가 배를 탔다' },
    correction: { text: '루피가 배를 띄웠다' },
    reason: '오역',
    actorName: '김민우',
    createdAt: '2026-08-01T10:30:00Z',
    targetLabel: '1화 · KO · 타임라인',
  }),
  row({
    commandType: 'source_mapping_correct',
    targetKey: { source_name: 'anilist', entry: 'ep-05' },
    correction: { episode_ordinal: 5 },
    actorName: '박서연',
    createdAt: '2026-07-31T17:45:00Z',
    targetLabel: '자막 매핑 · anilist/ep-05',
  }),
  row({
    commandType: 'enrich_promote',
    targetKey: { candidate_id: '3b7e9a1c-5d2f-4e8b-a6c4-1f0d2e3a4b5c' },
    actorName: '김민우',
    createdAt: '2026-07-31T09:00:00Z',
    targetLabel: '보강 후보 · 3b7e9a1c-5d2f-4e8b-a6c4-1f0d2e3a4b5c',
  }),
]

/** 나머지 33건의 유형 순환 — 표기 교정은 따로 넣어 6건을 맞춘다. */
const FILLER_TYPES = [
  'block_regen',
  'soft_hide',
  'song_link_reject',
  'mapping_correct',
  'enrich_promote',
  'subtitle_absence_confirm',
  'delta_correct',
  'source_mapping_correct',
  'retranslate',
  'soft_hide_release',
  'enrich_reject',
]
const FILLER_GLOSSARY_AT = new Set([2, 7, 12, 17])
const FILLER_MINWOO_AT = new Set([0, 5, 10, 15, 20])
const FILLER_ACTORS = ['손의현', '박서연', '김영표']
const FILLER_START = Date.UTC(2026, 6, 30, 8, 0, 0)
const DAY_MS = 24 * 60 * 60 * 1000

function fillerRow(index: number): CommandRow {
  const createdAt = new Date(FILLER_START - index * DAY_MS).toISOString()
  const actorName = FILLER_MINWOO_AT.has(index)
    ? '김민우'
    : FILLER_ACTORS[index % FILLER_ACTORS.length]
  const ordinal = (index % 12) + 1
  if (FILLER_GLOSSARY_AT.has(index)) {
    return row({
      commandType: 'glossary_correct',
      targetKey: { entity_id: `21:term:t${index}` },
      prior: { display_ko: `용어 ${index}` },
      correction: { display_ko: `용어 ${index} 개정` },
      actorName,
      createdAt,
      targetLabel: `표기 교정 · Term ${index}`,
    })
  }
  const commandType = FILLER_TYPES[index % FILLER_TYPES.length]
  switch (commandType) {
    case 'block_regen':
    case 'delta_correct':
    case 'retranslate':
      return row({
        commandType,
        targetKey: { episode_ordinal: ordinal, lang: 'ko', view: 'summary' },
        actorName,
        createdAt,
        targetLabel: `${ordinal}화 · KO · 요약 보드`,
      })
    case 'soft_hide':
    case 'soft_hide_release':
      return row({
        commandType,
        targetKey: { block_id: `blk-${1000 + index}` },
        actorName,
        createdAt,
        targetLabel: `${commandType} · block_id=blk-${1000 + index}`,
      })
    case 'song_link_reject':
      return row({
        commandType,
        targetKey: { link_id: commandId(900 + index) },
        prior: { status: 'candidate' },
        actorName,
        createdAt,
        targetLabel: '곡 링크 · Spotify',
      })
    case 'mapping_correct':
    case 'source_mapping_correct':
      return row({
        commandType,
        targetKey: { source_name: 'subs-ko', entry: `S01E${index}.srt` },
        correction: { episode_ordinal: ordinal },
        actorName,
        createdAt,
        targetLabel: `자막 매핑 · subs-ko/S01E${index}.srt`,
      })
    case 'subtitle_absence_confirm':
      return row({
        commandType,
        targetKey: { episode_ordinal: ordinal },
        actorName,
        createdAt,
        targetLabel: `자막 부재 · ${ordinal}화`,
      })
    default:
      return row({
        commandType,
        targetKey: { candidate_id: commandId(800 + index) },
        actorName,
        createdAt,
        targetLabel: `보강 후보 · ${commandId(800 + index)}`,
      })
  }
}

/** 작품 21의 명령 말뭉치 47건 — 적재 순서가 아니라 값 순서로 적혀 있고, 정렬은 핸들러가 한다. */
export const ACTIVITY_COMMAND_ROWS: CommandRow[] = [
  ...NOTABLE_ROWS,
  ...Array.from({ length: 33 }, (_, index) => fillerRow(index)),
]

const CORPUS: Record<number, CommandRow[]> = {
  [ACTIVITY_ANIME_ID]: ACTIVITY_COMMAND_ROWS,
  [EMPTY_ACTIVITY_ANIME_ID]: [],
}

/** 서버 정렬의 미러 — 적재 시각 내림차순, 동률은 `commandId` 오름차순. */
function byRecency(left: CommandRow, right: CommandRow) {
  if (left.createdAt !== right.createdAt) {
    return left.createdAt < right.createdAt ? 1 : -1
  }
  return left.commandId < right.commandId ? -1 : 1
}

/* ───────────────────────── 상태 전이 말뭉치 ───────────────────────── */

const PIPELINE = 'pipeline'
const HUMAN_ACTORS = ['손의현', '김영표', '박서연']
/** 전이 번호는 계약의 자동 증가 번호다 — 시안의 `#370`이 가장 최근 행이 되도록 여기서 시작한다. */
const TRANSITION_COUNT = 312
const LAST_TRANSITION_ID = 370
const TRANSITION_BASE = Date.UTC(2026, 8, 2, 1, 0, 0)
const TEN_MINUTES_MS = 10 * 60 * 1000

interface TransitionSeed {
  transitionId: number
  boundaryN: number
  lang: string
  blockType: string
  version: number
  fromStatus: string | null
  toStatus: string
  actor: string
  cause: string
  reason: string | null
  occurredAt: string
}

function transition(seed: TransitionSeed): TransitionRow {
  return { animeId: ACTIVITY_ANIME_ID, ...seed }
}

/** 눈에 띄는 7건 — 케이스 12·13·14가 이 값에 기댄다. 번호가 클수록 최근이다. */
function notableTransitions(): TransitionRow[] {
  const at = (minutesAgo: number) =>
    new Date(TRANSITION_BASE - minutesAgo * 60 * 1000).toISOString()
  return [
    // 롤백 — 판 3의 상태는 그대로(published → published), 무슨 일인지는 원인 이름이 말한다.
    transition({
      transitionId: 370,
      boundaryN: 3,
      lang: 'ko',
      blockType: 'deduction-board',
      version: 3,
      fromStatus: 'published',
      toStatus: 'published',
      actor: '김영표',
      cause: 'rollback',
      reason: '오게시 — 12:40 자막 싱크 어긋남',
      occurredAt: at(0),
    }),
    // 한 트랜잭션의 전이 3건 — 시각이 같아 선후는 번호가 정한다.
    transition({
      transitionId: 369,
      boundaryN: 3,
      lang: 'ko',
      blockType: 'deduction-board',
      version: 4,
      fromStatus: 'approved',
      toStatus: 'published',
      actor: PIPELINE,
      cause: 'publish',
      reason: null,
      occurredAt: at(30),
    }),
    transition({
      transitionId: 368,
      boundaryN: 3,
      lang: 'ko',
      blockType: 'deduction-board',
      version: 4,
      fromStatus: 'validated',
      toStatus: 'approved',
      actor: '손의현',
      cause: 'approve',
      reason: null,
      occurredAt: at(30),
    }),
    transition({
      transitionId: 367,
      boundaryN: 3,
      lang: 'ko',
      blockType: 'deduction-board',
      version: 4,
      fromStatus: 'draft',
      toStatus: 'validated',
      actor: PIPELINE,
      cause: 'validate',
      reason: null,
      occurredAt: at(30),
    }),
    // 첫 상태 — 전 상태가 없다.
    transition({
      transitionId: 366,
      boundaryN: 3,
      lang: 'ko',
      blockType: 'deduction-board',
      version: 4,
      fromStatus: null,
      toStatus: 'draft',
      actor: PIPELINE,
      cause: 'rematerialize',
      reason: null,
      occurredAt: at(45),
    }),
    // 화면이 모르는 원인·블록과 초과 필드 — 슬러그 원값이 그대로 서야 한다(케이스 14).
    {
      ...transition({
        transitionId: 365,
        boundaryN: 2,
        lang: 'en',
        blockType: 'holo-board',
        version: 1,
        fromStatus: 'approved',
        toStatus: 'hidden',
        actor: '박서연',
        cause: 'future_cause',
        reason: null,
        occurredAt: at(60),
      }),
      priority: 'low',
    } as TransitionRow,
    // 원인 미신고 — 사람 쪽. 파이프라인 쪽은 채움 행에 있다.
    transition({
      transitionId: 364,
      boundaryN: 1,
      lang: 'ko',
      blockType: 'timeline',
      version: 2,
      fromStatus: 'published',
      toStatus: 'hidden',
      actor: '김영표',
      cause: 'unattributed',
      reason: '원인 미기재 경로로 내림',
      occurredAt: at(75),
    }),
  ]
}

/** 뷰 한 판의 생애 — 물질화 → 게이트 → 승인 → 게시, 사이사이 내림·승계·검역 해제·미신고. */
const LIFECYCLE: Omit<
  TransitionSeed,
  'transitionId' | 'occurredAt' | 'boundaryN' | 'lang' | 'blockType' | 'version'
>[] = [
  {
    fromStatus: null,
    toStatus: 'draft',
    actor: PIPELINE,
    cause: 'materialize',
    reason: null,
  },
  {
    fromStatus: 'draft',
    toStatus: 'validated',
    actor: PIPELINE,
    cause: 'validate',
    reason: null,
  },
  {
    fromStatus: 'validated',
    toStatus: 'approved',
    actor: '손의현',
    cause: 'approve',
    reason: null,
  },
  {
    fromStatus: 'approved',
    toStatus: 'published',
    actor: PIPELINE,
    cause: 'publish',
    reason: null,
  },
  {
    fromStatus: 'published',
    toStatus: 'hidden',
    actor: '박서연',
    cause: 'hide',
    reason: '스포일러',
  },
  {
    fromStatus: 'hidden',
    toStatus: 'approved',
    actor: PIPELINE,
    cause: 'unattributed',
    reason: null,
  },
  {
    fromStatus: 'approved',
    toStatus: 'validated',
    actor: '김영표',
    cause: 'demote',
    reason: '근거 부족',
  },
  {
    fromStatus: 'validated',
    toStatus: 'approved',
    actor: PIPELINE,
    cause: 'succession',
    reason: null,
  },
  {
    fromStatus: 'approved',
    toStatus: 'approved',
    actor: '손의현',
    cause: 'select',
    reason: null,
  },
  {
    fromStatus: 'hidden',
    toStatus: 'validated',
    actor: PIPELINE,
    cause: 'quarantine_release',
    reason: null,
  },
]
const BLOCK_CYCLE = [
  'episode-summary',
  'character-graph',
  'season-summary',
  'clue-board',
  'battle-record',
]

function fillerTransition(index: number, transitionId: number): TransitionRow {
  const step = LIFECYCLE[index % LIFECYCLE.length]
  return transition({
    transitionId,
    boundaryN: (index % 12) + 1,
    lang: index % 4 === 3 ? 'en' : 'ko',
    blockType: BLOCK_CYCLE[index % BLOCK_CYCLE.length],
    version: (index % 3) + 1,
    ...step,
    actor:
      step.actor === PIPELINE
        ? PIPELINE
        : HUMAN_ACTORS[index % HUMAN_ACTORS.length],
    occurredAt: new Date(
      TRANSITION_BASE - (90 + index) * TEN_MINUTES_MS,
    ).toISOString(),
  })
}

/** 작품 21의 전이 말뭉치 312건 — 번호 59~370. */
export const ACTIVITY_TRANSITION_ROWS: TransitionRow[] = (() => {
  const notable = notableTransitions()
  const fillerCount = TRANSITION_COUNT - notable.length
  const firstFillerId = LAST_TRANSITION_ID - notable.length
  const filler = Array.from({ length: fillerCount }, (_, index) =>
    fillerTransition(index, firstFillerId - index),
  )
  return [...notable, ...filler]
})()

const TRANSITION_CORPUS: Record<number, TransitionRow[]> = {
  [ACTIVITY_ANIME_ID]: ACTIVITY_TRANSITION_ROWS,
  [EMPTY_ACTIVITY_ANIME_ID]: [],
}

/** 서버 `TransitionGroup`의 미러 — 슬러그 → 행 술어. */
const TRANSITION_GROUPS: Record<string, (row: TransitionRow) => boolean> = {
  human: (row) => row.actor !== PIPELINE,
  publish: (row) => row.cause === 'publish',
  rollback: (row) => row.cause === 'rollback',
  pipeline: (row) => row.actor === PIPELINE,
}

/* ───────────────────────── 공용 파라미터 해석 ───────────────────────── */

interface ListQuery {
  group: string | null
  actor: string | null
  from: number | null
  to: number | null
  page: number
}

function parseInstant(value: string | null): number | null | undefined {
  if (value === null) return null
  const time = Date.parse(value)
  return Number.isNaN(time) ? undefined : time
}

/** 두 목록이 같은 파라미터 규칙을 쓴다 — 갈래 어휘만 부르는 쪽이 준다. 위반은 400 응답이다. */
function parseListQuery(
  request: Request,
  groups: readonly string[],
): ListQuery | Response {
  const search = new URL(request.url).searchParams
  const group = search.get('group')
  const actor = search.get('actor')?.trim() ?? null
  const from = parseInstant(search.get('from'))
  const to = parseInstant(search.get('to'))
  const page = search.has('page') ? Number(search.get('page')) : 1
  const size = search.get('size')

  if (group !== null && !groups.includes(group)) {
    return problem(400, 'invalid-request', `unknown group: ${group}`)
  }
  if (from === undefined || to === undefined) {
    return problem(400, 'invalid-request', 'from/to must be ISO-8601')
  }
  if (from !== null && to !== null && from >= to) {
    return problem(400, 'invalid-request', 'from must be before to')
  }
  if (!Number.isInteger(page) || page < 1) {
    return problem(400, 'invalid-request', 'page must be a positive integer')
  }
  if (size !== null && size !== String(COMMAND_PAGE_SIZE)) {
    return problem(400, 'invalid-request', `size must be ${COMMAND_PAGE_SIZE}`)
  }
  return {
    group,
    actor: actor === null || actor === '' ? null : actor.toLowerCase(),
    from,
    to,
    page,
  }
}

function pageOf<T>(rows: T[], page: number) {
  const start = (page - 1) * COMMAND_PAGE_SIZE
  return {
    items: rows.slice(start, start + COMMAND_PAGE_SIZE),
    page,
    size: COMMAND_PAGE_SIZE,
    totalCount: rows.length,
  }
}

export const activityHandlers: RequestHandler[] = [
  http.get('*/v1/anime/:animeId/activities/commands', ({ params, request }) => {
    const query = parseListQuery(request, Object.keys(GROUPS))
    if (query instanceof Response) return query

    const rows = CORPUS[Number(params.animeId)]
    if (!rows) {
      return problem(
        404,
        'not-found',
        `anime ${String(params.animeId)} not found`,
      )
    }

    const types = query.group === null ? null : GROUPS[query.group]
    const filtered = rows
      .filter(
        (candidate) => types === null || types.includes(candidate.commandType),
      )
      .filter(
        (candidate) =>
          query.actor === null ||
          candidate.actorName.toLowerCase().includes(query.actor),
      )
      .filter(
        (candidate) =>
          query.from === null || Date.parse(candidate.createdAt) >= query.from,
      )
      .filter(
        (candidate) =>
          query.to === null || Date.parse(candidate.createdAt) < query.to,
      )
      .sort(byRecency)

    return HttpResponse.json({
      page: pageOf(filtered, query.page),
      summary: {
        totalCount: rows.length,
        openCount: rows.filter(
          (candidate) => candidate.activityState === 'open',
        ).length,
        canceledCount: rows.filter(
          (candidate) => candidate.activityState === 'canceled',
        ).length,
      },
    })
  }),

  http.get(
    '*/v1/anime/:animeId/activities/transitions',
    ({ params, request }) => {
      const query = parseListQuery(request, Object.keys(TRANSITION_GROUPS))
      if (query instanceof Response) return query

      const rows = TRANSITION_CORPUS[Number(params.animeId)]
      if (!rows) {
        return problem(
          404,
          'not-found',
          `anime ${String(params.animeId)} not found`,
        )
      }

      const inGroup =
        query.group === null ? null : TRANSITION_GROUPS[query.group]
      const filtered = rows
        .filter((candidate) => inGroup === null || inGroup(candidate))
        // 이름 검색은 사람만 대상이다 — 파이프라인 전이는 칩이 담당한다.
        .filter(
          (candidate) =>
            query.actor === null ||
            (candidate.actor !== PIPELINE &&
              candidate.actor.toLowerCase().includes(query.actor)),
        )
        .filter(
          (candidate) =>
            query.from === null ||
            Date.parse(candidate.occurredAt) >= query.from,
        )
        .filter(
          (candidate) =>
            query.to === null || Date.parse(candidate.occurredAt) < query.to,
        )
        .sort((left, right) => right.transitionId - left.transitionId)

      return HttpResponse.json({
        page: pageOf(filtered, query.page),
        summary: { totalCount: rows.length },
      })
    },
  ),
]
