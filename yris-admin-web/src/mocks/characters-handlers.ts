import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type {
  CastRow,
  CharacterList,
  CharacterRow,
  PendingDecision,
} from '@/schemas/characters'
import { currentMockAccountId } from './session-state'

/**
 * 등장인물 탭 목 — 목록 조회 · 결정 적재 · 결정 취소 (계약 정본은 SPEC-FDH-355-identity-api §3).
 *
 * **목이 곧 계약 예시다** — 리제로(작품 18): 대표 에밀리아에 어드민이 묶은 사테라(잠김), 출연 대조
 * 무매칭과 후보 둘(Emilia · Satella), 그림은 있는데 공개 회차를 못 정한 초상. 사테라는 14화 기준으로
 * 나뉘어 있어 새 인물 `satella~14`(질투의 마녀 쪽)가 맨 뒤 행으로 선다. 스바루 · 퍽 · 펠트 · 라인하르트는
 * 정상 짝이다. 출연 목록에는 AniList id가 없는 `r0` 행과 짝지어진 인물이 없는 행(렘)도 있다. 다른 작품은
 * 인물이 없다.
 *
 * 성공은 팀 규칙대로 200 하나다(context/backend/api.md 「성공 상태코드: 200 통일」) — 적재는 명령 번호
 * 바디, 취소는 빈 바디다.
 *
 * 쓰기는 상태를 실제로 바꾸고, 검사 순서는 서버의 사본이다: 형식(사유 · 유형별 필수 · 표에 없는 필드 ·
 * 다른 작품의 엔티티 · 나누기 기준 회차 2 이상) → 같은 계열 대기(`decision-pending`) → 계약 거절(대표
 * 아님 · 같은 무리끼리 묶기 · 묶이지 않은 인물 풀기 · 이미 나뉜 인물 나누기 · 규칙 없는 해제). 취소는
 * 대기면 지우고, 이미 취소된 것은 성공, 반영된 것은 `command-consumed`, 모르는 번호는 404다. 테스트는
 * `resetCharacterMocks()`로 처음 상태를 되돌리고 `patchMockCharacters()`로 상태를 고치며,
 * `fulfillMockCharacterDecision()`으로 잡이 소화한 것을 흉내 낸다.
 */

export const CHARACTER_MOCK_ANIME_ID = 18

function problem(
  status: number,
  type: string,
  detail: string,
  extension: Record<string, unknown> = {},
) {
  return HttpResponse.json(
    { type, title: type, status, detail, ...extension },
    { status },
  )
}

/** 초상 그림 대역 — 글자 하나를 얹은 회색 칸이다. 바깥 CDN을 부르지 않는다. */
function portraitUrl(letter: string) {
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="88" height="88"><rect width="88" height="88" fill="#d9d4cc"/><text x="44" y="57" font-family="sans-serif" font-size="34" font-weight="700" text-anchor="middle" fill="#3b3935">${letter}</text></svg>`
  return `data:image/svg+xml,${encodeURIComponent(svg)}`
}

function castRow(
  castId: string,
  nameFull: string,
  nameNative: string | null,
  overrides: Partial<CastRow> = {},
): CastRow {
  return {
    castId,
    nameFull,
    nameNative,
    role: 'SUPPORTING',
    altNames: [],
    altSpoilerNames: [],
    portraitUrl: portraitUrl(nameFull.charAt(0)),
    portraitEnabled: true,
    identitySuspect: false,
    revealFrom: null,
    hidden: false,
    pending: [],
    ...overrides,
  }
}

/** 출연 대조가 본명으로 짝지은 평범한 인물 — 이름 하나, 1화부터 보이는 초상. */
function matchedRow(
  slug: string,
  displayKo: string,
  surface: string,
  castId: string,
  factCount: number,
  kind = 'real',
): CharacterRow {
  const entityId = `${CHARACTER_MOCK_ANIME_ID}:character:${slug}`
  return {
    rootEntityId: entityId,
    confident: true,
    nameClass: null,
    displayKo,
    factCount,
    members: [
      {
        entityId,
        names: [{ surface, revealEpisode: 1, isRealName: true, maskOf: null }],
        displayKo,
        mergeOrigin: null,
        mergeLocked: false,
        factCount,
        split: null,
      },
    ],
    castDesignation: null,
    castMatch: { castId, kind },
    castCandidates: [],
    signals: {
      castUnmatched: false,
      castDropped: false,
      portraitGap: false,
      suspicionReasons: [],
    },
    portrait: {
      castId,
      url: portraitUrl(surface.charAt(0)),
      revealEpisode: 1,
      overridden: false,
      hidden: false,
    },
    pending: [],
    splitSource: null,
  }
}

/** 처음 상태 — 서버 순서(무리 사실 수 내림차순)대로 둔다. */
export function createMockCharacterList(): CharacterList {
  const emilia = `${CHARACTER_MOCK_ANIME_ID}:character:emilia`
  const satella = `${CHARACTER_MOCK_ANIME_ID}:character:satella`
  const satellaSplit = `${satella}~14`
  return {
    castAvailable: true,
    observedAt: '2026-10-26T09:00:00Z',
    characters: [
      {
        rootEntityId: emilia,
        confident: true,
        nameClass: null,
        displayKo: '에밀리아',
        factCount: 812,
        members: [
          {
            entityId: emilia,
            names: [
              {
                surface: 'Emilia',
                revealEpisode: 3,
                isRealName: true,
                maskOf: null,
              },
            ],
            displayKo: '에밀리아',
            mergeOrigin: null,
            mergeLocked: false,
            factCount: 640,
            split: null,
          },
          {
            entityId: satella,
            names: [
              {
                surface: 'Satella',
                revealEpisode: 1,
                isRealName: false,
                maskOf: null,
              },
            ],
            displayKo: '사테라',
            mergeOrigin: 'admin',
            mergeLocked: true,
            factCount: 172,
            split: { fromEpisode: 14, intoEntityId: satellaSplit },
          },
        ],
        castDesignation: null,
        castMatch: null,
        castCandidates: ['88572', '88573'],
        signals: {
          castUnmatched: true,
          castDropped: false,
          portraitGap: true,
          suspicionReasons: [],
        },
        portrait: {
          castId: '88572',
          url: portraitUrl('E'),
          revealEpisode: null,
          overridden: false,
          hidden: false,
        },
        pending: [],
        splitSource: null,
      },
      matchedRow(
        'natsuki-subaru',
        '나츠키 스바루',
        'Natsuki Subaru',
        '88574',
        690,
      ),
      matchedRow('puck', '퍽', 'Puck', '88575', 240),
      matchedRow('felt', '펠트', 'Felt', '89010', 180),
      matchedRow('reinhard', '라인하르트', 'Reinhard', '89011', 150, 'alias'),
      // 사테라를 14화 기준으로 나눠 생긴 새 인물 — 이름 「Satella」가 14화부터 이쪽으로 온다.
      {
        ...matchedRow('satella~14', '사테라', 'Satella', '88573', 46),
        members: [
          {
            entityId: satellaSplit,
            names: [
              {
                surface: 'Satella',
                revealEpisode: 14,
                isRealName: false,
                maskOf: null,
              },
            ],
            displayKo: '사테라',
            mergeOrigin: null,
            mergeLocked: true,
            factCount: 46,
            split: null,
          },
        ],
        portrait: {
          castId: '88573',
          url: portraitUrl('S'),
          revealEpisode: 14,
          overridden: false,
          hidden: false,
        },
        splitSource: { entityId: satella, fromEpisode: 14 },
      },
    ],
    cast: [
      castRow('88572', 'Emilia', 'エミリア', {
        role: 'MAIN',
        altNames: ['Satella', 'Emilia-tan'],
        altSpoilerNames: ["Witch's Daughter"],
        identitySuspect: true,
      }),
      castRow('88573', 'Satella', 'サテラ', { altNames: ['Witch of Envy'] }),
      castRow('88574', 'Subaru Natsuki', 'ナツキ・スバル', { role: 'MAIN' }),
      castRow('88575', 'Puck', 'パック'),
      castRow('88576', 'Rem', 'レム', { role: 'MAIN' }),
      castRow('89010', 'Felt', 'フェルト'),
      castRow(
        '89011',
        'Reinhard van Astrea',
        'ラインハルト・ヴァン・アストレア',
        {
          altNames: ['Reinhard'],
        },
      ),
      castRow('r0', 'Witch Cultist', '魔女教徒', {
        role: 'BACKGROUND',
        portraitUrl: null,
      }),
    ],
  }
}

let list = createMockCharacterList()
let sequence = 0
/** 대기에서 빠진 결정 — 취소의 멱등과 늦은 취소(`command-consumed`)를 가르는 기록이다. */
const settled = new Map<string, 'fulfilled' | 'canceled'>()

export function resetCharacterMocks() {
  list = createMockCharacterList()
  sequence = 0
  settled.clear()
}

/** 다른 어드민·잡이 상태를 바꾼 것처럼 목 상태를 고친다. */
export function patchMockCharacters(patch: (current: CharacterList) => void) {
  patch(list)
}

/** 잡이 그 결정을 소화한 것처럼 대기에서 뺀다 — 이 뒤의 취소는 `command-consumed`다. */
export function fulfillMockCharacterDecision(commandId: string) {
  detach(commandId)
  settled.set(commandId, 'fulfilled')
}

function allPending() {
  return [
    ...list.characters.flatMap((row) => row.pending),
    ...list.cast.flatMap((row) => row.pending),
  ]
}

function detach(commandId: string) {
  for (const row of [...list.characters, ...list.cast]) {
    row.pending = row.pending.filter(
      (decision) => decision.commandId !== commandId,
    )
  }
}

function rowOf(entityId: string) {
  return list.characters.find((row) =>
    row.members.some((member) => member.entityId === entityId),
  )
}

function memberOf(entityId: string) {
  return rowOf(entityId)?.members.find((member) => member.entityId === entityId)
}

/** 유형마다 받는 필드 — 표에 없는 필드는 거부한다(identity-api §3.2 표). */
const FIELDS: Record<string, string[]> = {
  entity_merge: ['entityId', 'into'],
  entity_unmerge: ['entityId'],
  cast_designate: ['entityId', 'castId'],
  cast_designate_clear: ['entityId'],
  portrait_reveal: ['castId'],
  portrait_reveal_clear: ['castId'],
  entity_split: ['entityId', 'fromEpisode'],
  entity_split_clear: ['entityId'],
}

/** 같은 계열 — 한 대상에 계열마다 대기 결정은 하나뿐이다(PRD SD-9). */
const FAMILIES: Record<string, string> = {
  entity_merge: 'merge',
  entity_unmerge: 'merge',
  cast_designate: 'cast',
  cast_designate_clear: 'cast',
  portrait_reveal: 'portrait',
  portrait_reveal_clear: 'portrait',
  entity_split: 'split',
  entity_split_clear: 'split',
}

type Body = Record<string, unknown>

/** 형식 검사 — 통과하면 본문을, 아니면 어느 항목인지 적은 글을 돌려준다. */
function checkBody(body: unknown): Body | string {
  if (typeof body !== 'object' || body === null) return '본문이 없다'
  const fields = body as Body
  const type = String(fields.commandType)
  const required = FIELDS[type]
  if (required === undefined) return `모르는 유형이다: ${type}`
  if (typeof fields.reason !== 'string' || fields.reason.trim() === '') {
    return '사유가 비었다'
  }
  const optional = type === 'portrait_reveal' ? ['revealFrom', 'hidden'] : []
  const allowed = ['commandType', 'reason', ...required, ...optional]
  const extra = Object.keys(fields).find((key) => !allowed.includes(key))
  if (extra !== undefined) return `${extra} 필드는 이 유형에 없다`
  // 기준 회차만 숫자 필드다 — 값의 형태는 아래에서 따로 본다.
  const missing = required.find((key) =>
    key === 'fromEpisode'
      ? fields[key] === undefined
      : typeof fields[key] !== 'string' || fields[key] === '',
  )
  if (missing !== undefined) return `${missing} 필드가 없다`
  if (type === 'entity_split') {
    // 계약의 형태 위반(「등장인물 결정 형태 위반: 」)이 서버에서 400이 된다 — detail은 머리말 뒤 문장이다.
    const fromEpisode = fields.fromEpisode
    if (!Number.isInteger(fromEpisode) || (fromEpisode as number) < 2) {
      return `기준 회차는 2화 이상이다: ${String(fromEpisode)}`
    }
  }
  if (type === 'portrait_reveal') {
    const revealFrom = fields.revealFrom
    const hasFrom = typeof revealFrom === 'number' && revealFrom >= 1
    if (hasFrom === (fields.hidden === true)) {
      return 'revealFrom과 hidden 중 하나만 싣는다'
    }
  }
  for (const key of ['entityId', 'into']) {
    const value = fields[key]
    if (
      typeof value === 'string' &&
      !value.startsWith(`${CHARACTER_MOCK_ANIME_ID}:`)
    ) {
      return `${key}가 이 작품의 엔티티가 아니다`
    }
  }
  return fields
}

/** 계약 거절 — 거절 문장은 사람이 읽는 한국어다. 통과면 null이다. */
function contractRejection(fields: Body): string | null {
  const entityId = String(fields.entityId ?? '')
  if (fields.commandType === 'entity_merge') {
    const from = list.characters.find((row) => row.rootEntityId === entityId)
    const into = list.characters.find((row) => row.rootEntityId === fields.into)
    if (!from || !into) return '대표 아님 — 묶기는 두 무리의 대표끼리만 한다'
    if (from === into) return '순환 — 같은 무리 안의 인물끼리 묶을 수 없다'
  }
  if (fields.commandType === 'entity_unmerge') {
    const row = rowOf(entityId)
    if (!row || row.rootEntityId === entityId) {
      return '묶인 인물이 아니다 — 대표는 떼어 낼 수 없다'
    }
  }
  const split = memberOf(entityId)?.split ?? null
  if (fields.commandType === 'entity_split' && split !== null) {
    return `이미 나뉘어 있다 — 먼저 나누기를 해제한다: ${entityId}`
  }
  if (fields.commandType === 'entity_split_clear' && split === null) {
    return `나누기 규칙이 없어 해제할 것이 없다: ${entityId}`
  }
  return null
}

function correctionOf(fields: Body): Record<string, unknown> | null {
  switch (fields.commandType) {
    case 'entity_merge':
      return { into: fields.into }
    case 'cast_designate':
      return { cast_id: fields.castId }
    case 'portrait_reveal':
      return fields.hidden === true
        ? { hidden: true }
        : { reveal_from: fields.revealFrom }
    case 'entity_split':
      return { from_episode: fields.fromEpisode }
    default:
      return null
  }
}

/** 서버처럼 대기 결정을 그 대상의 행에 붙인다 — 초상 결정은 출연 행과, 그 그림이 붙거나 짝지어진 행에. */
function attach(decision: PendingDecision) {
  if (decision.targetEntityId !== null) {
    rowOf(decision.targetEntityId)?.pending.push(decision)
    return
  }
  const castId = decision.castId
  list.cast.find((row) => row.castId === castId)?.pending.push(decision)
  const owner =
    list.characters.find((row) => row.portrait?.castId === castId) ??
    list.characters.find((row) => row.castMatch?.castId === castId)
  owner?.pending.push(decision)
}

function emptyList(): CharacterList {
  return { castAvailable: false, observedAt: null, characters: [], cast: [] }
}

export const characterHandlers: RequestHandler[] = [
  http.get('*/v1/anime/:animeId/characters', ({ params }) =>
    HttpResponse.json(
      Number(params.animeId) === CHARACTER_MOCK_ANIME_ID ? list : emptyList(),
    ),
  ),

  http.post('*/v1/anime/:animeId/character-decisions', async ({ request }) => {
    const fields = checkBody(await request.json().catch(() => null))
    if (typeof fields === 'string') {
      return problem(400, 'invalid-request', fields)
    }
    const type = String(fields.commandType)
    const isPortrait = type.startsWith('portrait_')
    const target = String(isPortrait ? fields.castId : fields.entityId)
    const waiting = allPending().find(
      (decision) =>
        FAMILIES[decision.commandType] === FAMILIES[type] &&
        (decision.targetEntityId ?? decision.castId) === target,
    )
    if (waiting) {
      return problem(
        409,
        'decision-pending',
        `등장인물 결정 대기 중: ${waiting.commandId}`,
        { pendingCommandId: waiting.commandId },
      )
    }
    const rejection = contractRejection(fields)
    if (rejection !== null) {
      return problem(409, 'contract-rejected', rejection)
    }

    sequence += 1
    const decision: PendingDecision = {
      commandId: `00000000-0000-4000-9000-${String(sequence).padStart(12, '0')}`,
      commandType: type,
      targetEntityId: isPortrait ? null : target,
      castId: isPortrait ? target : null,
      correction: correctionOf(fields),
      reason: String(fields.reason).trim(),
      actorName: currentMockAccountId() ?? 'admin',
      createdAt: new Date().toISOString(),
      lastDigestFailure: null,
    }
    attach(decision)
    return HttpResponse.json({ commandId: decision.commandId })
  }),

  http.post(
    '*/v1/anime/:animeId/character-decisions/:commandId/cancel',
    async ({ params, request }) => {
      const body = (await request.json().catch(() => null)) as Body | null
      if (typeof body?.reason !== 'string' || body.reason.trim() === '') {
        return problem(400, 'invalid-request', '사유가 비었다')
      }
      const commandId = String(params.commandId)
      if (allPending().some((decision) => decision.commandId === commandId)) {
        detach(commandId)
        settled.set(commandId, 'canceled')
        return new HttpResponse(null, { status: 200 })
      }
      const state = settled.get(commandId)
      if (state === 'canceled') return new HttpResponse(null, { status: 200 })
      if (state === 'fulfilled') {
        return problem(409, 'command-consumed', '이미 반영된 결정이다')
      }
      return problem(404, 'not-found', `결정 ${commandId}를 찾을 수 없다`)
    },
  ),
]
