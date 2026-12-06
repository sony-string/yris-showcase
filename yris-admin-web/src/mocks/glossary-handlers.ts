import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type { GlossaryEntry, ManualTerm } from '@/schemas/glossary'

/**
 * 글로서리 목 (SPEC-FDH-140-web §6 · 계약 정본은 SPEC-FDH-140-api §3).
 *
 * **목이 곧 계약 예시다** — 검수 필요 두 사유·표기 미확보·소화 대기·철회분이 한 응답에 다 들어
 * 있는 것은 그 값마다 화면이 달라야 하기 때문이다. 응답 필드도 전부 채운다: 목과 실서버가
 * 어긋나면 실제로 붙이는 시점에 처음 드러난다.
 *
 * 쓰기는 목 안의 값을 실제로 고친다 — 재조회가 낙관적 업데이트를 대신하는 구조라, 목이 값을 안
 * 고치면 dev에서 그 구조가 검증되지 않는다.
 */

function problem(status: number, type: string, detail: string) {
  // `detail`은 진단용 영문이다 — FE는 이것을 그리지 않는다.
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

interface GlossaryState {
  entries: GlossaryEntry[]
  manualTerms: ManualTerm[]
}

const ANIME_ID = 23

function entry(
  entityId: string,
  surfaceEn: string,
  displayKo: string | null,
  exposureCount: number,
  overrides: Partial<GlossaryEntry> = {},
): GlossaryEntry {
  return {
    entityId,
    animeId: ANIME_ID,
    surfaceEn,
    displayKo,
    isPerson: entityId.includes(':character:'),
    provenance: 'exact-match',
    matchStage: 'exact-key',
    exposureCount,
    firstAppearanceOrdinal: 1,
    canonConflict: null,
    needsReview: false,
    isWithdrawn: false,
    withdrawnAt: null,
    withdrawnBy: null,
    withdrawReason: null,
    supersededDisplayKo: [],
    correctionPending: false,
    pendingDisplayKo: null,
    ...overrides,
  }
}

/** 132건 — 쪽 나누기를 dev에서 눈으로 볼 수 있어야 한다(US-1.2의 실측 규모다). */
function createEntries(): GlossaryEntry[] {
  const fixed: GlossaryEntry[] = [
    entry(`${ANIME_ID}:character:luffy`, 'Luffy', '몽키 D. 루피', 31, {
      firstAppearanceOrdinal: 1,
    }),
    entry(`${ANIME_ID}:term:marines`, 'Marines', '마린즈', 24, {
      provenance: 'llm-generated',
      matchStage: 'transliteration',
      needsReview: true,
      firstAppearanceOrdinal: 2,
    }),
    // 두 사유를 동시에 가진 행 — 라벨 하나로 접으면 이 행에서 사유 하나가 사라진다(SD-8).
    entry(`${ANIME_ID}:term:shellstown`, 'Shells Town', '쉘즈 타운', 18, {
      provenance: 'llm-generated',
      matchStage: 'llm-judge',
      needsReview: true,
      canonConflict: '쉘즈타운',
      firstAppearanceOrdinal: 3,
    }),
    entry(`${ANIME_ID}:character:zoro`, 'Zoro', null, 17, {
      provenance: 'llm-generated',
      matchStage: 'transliteration',
      needsReview: true,
    }),
    entry(`${ANIME_ID}:term:grandline`, 'Grand Line', '위대한 항로', 12, {
      matchStage: 'manual-dict',
    }),
    entry(`${ANIME_ID}:term:strawhat`, 'Straw Hat Crew', '밀짚모자 일당', 9, {
      provenance: 'llm-generated',
      matchStage: 'transliteration',
      needsReview: true,
      correctionPending: true,
      pendingDisplayKo: '밀짚모자 해적단',
    }),
    entry(`${ANIME_ID}:character:iso`, 'a girl', '어 걸', 3, {
      provenance: 'llm-generated',
      matchStage: 'transliteration',
      needsReview: true,
      isWithdrawn: true,
      withdrawnAt: '2026-08-25T11:58:39Z',
      withdrawnBy: '김민우',
      withdrawReason: '이름이 아닌 무명 지칭 서술구',
      firstAppearanceOrdinal: 3,
    }),
  ]

  const filler = Array.from({ length: 125 }, (_, index) =>
    entry(
      `${ANIME_ID}:term:t${String(index).padStart(3, '0')}`,
      `Term ${index + 1}`,
      `용어 ${index + 1}`,
      Math.max(1, 8 - Math.floor(index / 20)),
      { supersededDisplayKo: index % 20 === 0 ? ['옛 표기'] : [] },
    ),
  )

  // 서버가 확정하는 순서를 목도 그대로 낸다 — 노출 빈도 내림차순, 동률은 엔티티 식별자.
  return [...fixed, ...filler].sort(
    (left, right) =>
      right.exposureCount - left.exposureCount ||
      left.entityId.localeCompare(right.entityId),
  )
}

function manualTerm(
  surfaceEn: string,
  displayKo: string,
  actorName: string,
  updatedAt: string,
  overrides: Partial<ManualTerm> = {},
): ManualTerm {
  return {
    animeId: ANIME_ID,
    surfaceEn,
    surfaceKey: normalizeSurface(surfaceEn),
    displayKo,
    actorName,
    createdAt: '2026-08-04T12:10:05Z',
    updatedAt,
    isWithdrawn: false,
    withdrawnAt: null,
    withdrawnBy: null,
    withdrawReason: null,
    ...overrides,
  }
}

/** 계약의 정규화 규칙 — 공백·가운뎃점·하이픈·어깨점·마침표를 털고 소문자로 접는다. */
function normalizeSurface(surfaceEn: string) {
  return surfaceEn.replace(/[\s·・'’.-]/g, '').toLowerCase()
}

function createManualTerms(): ManualTerm[] {
  return [
    manualTerm('Grand Line', '위대한 항로', '김민우', '2026-08-05T00:12:40Z'),
    manualTerm('Devil Fruit', '악마의 열매', '손의현', '2026-08-04T12:10:05Z'),
    manualTerm('Log Pose', '로그 포스', '김민우', '2026-08-03T08:40:00Z', {
      isWithdrawn: true,
      withdrawnAt: '2026-08-06T02:00:00Z',
      withdrawnBy: '김민우',
      withdrawReason: '공식 표기 미확정',
    }),
  ]
}

const states = new Map<string, GlossaryState>()

function stateOf(animeId: string): GlossaryState {
  const found = states.get(animeId)
  if (found) return found
  const created: GlossaryState = {
    entries: createEntries(),
    manualTerms: createManualTerms(),
  }
  states.set(animeId, created)
  return created
}

/** 테스트 간 격리 — 쓰기가 목 상태를 실제로 고치므로 파일마다 초기 상태에서 시작해야 한다. */
export function resetGlossaryMocks(): void {
  states.clear()
}

function findEntry(state: GlossaryState, entityId: string) {
  return state.entries.find((row) => row.entityId === entityId)
}

export const glossaryHandlers: RequestHandler[] = [
  http.get('*/v1/anime/:animeId/glossaries', ({ params }) =>
    HttpResponse.json({ items: stateOf(String(params.animeId)).entries }),
  ),

  http.post(
    '*/v1/anime/:animeId/glossaries/:entityId/corrections',
    async ({ params, request }) => {
      const state = stateOf(String(params.animeId))
      const target = findEntry(state, String(params.entityId))
      if (!target) {
        return problem(404, 'not-found', 'glossary entry does not exist')
      }

      const body = (await request.json()) as { displayKo?: unknown }
      const displayKo =
        typeof body.displayKo === 'string' ? body.displayKo.trim() : ''
      if (displayKo === '') {
        return problem(400, 'invalid-request', 'displayKo must not be blank')
      }
      if (target.correctionPending) {
        return problem(
          409,
          'correction-pending',
          'an open correction command already exists',
        )
      }

      target.correctionPending = true
      target.pendingDisplayKo = displayKo
      return new HttpResponse(null, { status: 200 })
    },
  ),

  http.delete(
    '*/v1/anime/:animeId/glossaries/:entityId/corrections',
    ({ params }) => {
      const state = stateOf(String(params.animeId))
      const target = findEntry(state, String(params.entityId))
      if (!target) {
        return problem(404, 'not-found', 'glossary entry does not exist')
      }
      if (!target.correctionPending) {
        return problem(
          409,
          'command-consumed',
          'the command was consumed by a job',
        )
      }

      target.correctionPending = false
      target.pendingDisplayKo = null
      return new HttpResponse(null, { status: 200 })
    },
  ),

  http.post(
    '*/v1/anime/:animeId/glossaries/:entityId/withdraw',
    async ({ params, request }) => {
      const state = stateOf(String(params.animeId))
      const target = findEntry(state, String(params.entityId))
      if (!target) {
        return problem(404, 'not-found', 'glossary entry does not exist')
      }

      const body = (await request.json()) as { reason?: unknown }
      const reason = typeof body.reason === 'string' ? body.reason.trim() : ''
      if (reason === '') {
        return problem(400, 'invalid-request', 'reason is required')
      }

      // 재철회는 최초 스탬프를 유지한 채 성공이다(계약 멱등).
      if (!target.isWithdrawn) {
        target.isWithdrawn = true
        target.withdrawnAt = '2026-08-27T02:00:00Z'
        target.withdrawnBy = '김민우'
        target.withdrawReason = reason
      }
      return new HttpResponse(null, { status: 200 })
    },
  ),

  http.get('*/v1/anime/:animeId/manual-terms', ({ params }) =>
    HttpResponse.json({ items: stateOf(String(params.animeId)).manualTerms }),
  ),

  http.put('*/v1/anime/:animeId/manual-terms', async ({ params, request }) => {
    const state = stateOf(String(params.animeId))
    const body = (await request.json()) as {
      surfaceEn?: unknown
      displayKo?: unknown
    }
    const surfaceEn =
      typeof body.surfaceEn === 'string' ? body.surfaceEn.trim() : ''
    const displayKo =
      typeof body.displayKo === 'string' ? body.displayKo.trim() : ''
    if (surfaceEn === '' || displayKo === '') {
      return problem(
        400,
        'invalid-request',
        'surfaceEn and displayKo are required',
      )
    }

    // 정규화 표면 기준 upsert — 표기 변형이 새 행으로 쌓이지 않고 철회도 함께 풀린다.
    const surfaceKey = normalizeSurface(surfaceEn)
    const existing = state.manualTerms.find(
      (term) => term.surfaceKey === surfaceKey,
    )
    if (existing) {
      existing.surfaceEn = surfaceEn
      existing.displayKo = displayKo
      existing.isWithdrawn = false
      existing.withdrawnAt = null
      existing.withdrawnBy = null
      existing.withdrawReason = null
    } else {
      state.manualTerms.unshift(
        manualTerm(surfaceEn, displayKo, '김민우', '2026-08-27T02:00:00Z'),
      )
    }
    return new HttpResponse(null, { status: 200 })
  }),

  http.post(
    '*/v1/anime/:animeId/manual-terms/withdraw',
    async ({ params, request }) => {
      const state = stateOf(String(params.animeId))
      const body = (await request.json()) as {
        surfaceEn?: unknown
        reason?: unknown
      }
      const surfaceEn =
        typeof body.surfaceEn === 'string' ? body.surfaceEn.trim() : ''
      const target = state.manualTerms.find(
        (term) => term.surfaceKey === normalizeSurface(surfaceEn),
      )
      if (!target) {
        return problem(404, 'not-found', 'manual term does not exist')
      }

      if (!target.isWithdrawn) {
        target.isWithdrawn = true
        target.withdrawnAt = '2026-08-27T02:00:00Z'
        target.withdrawnBy = '김민우'
        target.withdrawReason =
          typeof body.reason === 'string' ? body.reason : null
      }
      return new HttpResponse(null, { status: 200 })
    },
  ),
]
