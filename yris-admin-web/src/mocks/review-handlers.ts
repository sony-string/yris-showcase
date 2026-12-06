import { http, HttpResponse } from 'msw'
import { containsHangul } from '@/lib/source-value'
import type { MockCommand, MockView } from './review-fixtures'
import { createMockViews } from './review-fixtures'
import {
  AMBIGUOUS_SOURCE_FOLD_KEY,
  STALE_SOURCE_FOLD_KEY,
} from './fact-fixtures'
import { currentMockAccountId } from './session-state'

/**
 * 검수 작업대 API의 목 핸들러.
 *
 * 조작이 상태를 실제로 바꾼다 — 조작 뒤 재조회가 무엇을 다시 그리는지(재조회 지도)를 목이
 * 흉내 내야 화면의 최신화 계약을 테스트가 검증할 수 있다. 상태를 들고 있으므로 테스트는
 * `resetReviewMocks()`로 초기 상태를 되돌린다.
 *
 * 판정식·검증 규칙은 서버의 사본이다 — 요약본으로 두면 목에서 열리는 승인이 실서버에서 막히는
 * 식으로 화면 검증이 어긋난다. 서버가 400으로 거절하는 요청은 목도 400으로 거절한다.
 */

let views = createMockViews()
let commandSequence = 0

export function resetReviewMocks() {
  views = createMockViews()
  commandSequence = 0
}

/** 공개 회차 저장이 남긴 표시를 흉내 낸다 — 다시 만들어질 까닭과 다시 볼 뷰. */
export function markMockViewRebuild(
  boundary: number,
  lang: string,
  blockType: string,
  patch: Pick<
    MockView,
    | 'rebuildPending'
    | 'rebuildPendingAt'
    | 'rebuildPendingOrigin'
    | 'revisitView'
  >,
) {
  const view = views.find(
    (candidate) =>
      candidate.boundary === boundary &&
      candidate.lang === lang &&
      candidate.blockType === blockType,
  )
  if (view) Object.assign(view, patch)
}

/** 계약 블록 순서 — 서버 목록이 이 순서로 나온다. */
const BLOCK_ORDER = [
  'episode-summary',
  'character-graph',
  'season-summary',
  'clue-board',
  'timeline',
  'music-releases',
  'world-memo',
  'battle-record',
  'deduction-board',
  'ability-table',
]

const COMMAND_TYPES = ['block_regen', 'delta_correct', 'retranslate']
const INSTRUCTION_TYPES = ['block_regen', 'retranslate']
const TARGET_STATUSES = ['validated', 'approved', 'draft']
/** 해제·취소는 한 뷰씩만 — 서버가 키 수를 검증한다. */
const SINGLE_KEY_TARGETS = ['validated', 'draft']
const REASON_MAX_LENGTH = 1_000
const INSTRUCTION_MAX_LENGTH = 4_000
/** 화면은 근원 축을 싣지 않는다 — 어느 방식이든 두 표기 모두 거절이다(서버가 카드 대응에서 채운다). */
const SOURCE_AXIS_KEYS = [
  'foldKey',
  'fold_key',
  'factPath',
  'fact_path',
  'episodeOrdinal',
  'episode_ordinal',
  'remove',
]

function blockRank(blockType: string) {
  const rank = BLOCK_ORDER.indexOf(blockType)
  return rank === -1 ? BLOCK_ORDER.length : rank
}

function viewKeyOf(animeId: string, view: MockView) {
  return `${animeId}:${view.boundary}:${view.lang}:${view.blockType}`
}

/** 4튜플 문자열을 축으로 되푼다. 서버는 형식 위반을 400으로 가르지만 목은 «뷰 없음» 404로 접는다. */
function parseViewKey(viewKey: string) {
  const [animeId, boundary, lang, blockType] = viewKey.split(':')
  if (!animeId || !boundary || !lang || !blockType) return null
  return { animeId, boundary: Number(boundary), lang, blockType }
}

function findView(viewKey: string) {
  const parsed = parseViewKey(viewKey)
  if (!parsed) return null
  return (
    views.find(
      (view) =>
        view.boundary === parsed.boundary &&
        view.lang === parsed.lang &&
        view.blockType === parsed.blockType,
    ) ?? null
  )
}

function signalCountOf(view: MockView) {
  return Object.values(view.signals).filter(Boolean).length
}

/** ProblemDetail — 사유의 기계 축은 확장 속성(`reason`·`conflicts`)이고 `detail`은 사람이 읽는 요약이다. */
function problem(
  status: number,
  slug: string,
  detail: string,
  extra: Record<string, unknown> = {},
) {
  return HttpResponse.json(
    { type: slug, title: slug, status, detail, ...extra },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

/** 원어(EN) 형제 활성 판. 원어 행 자신은 형제가 없다. */
function sourceSiblingOf(view: MockView) {
  if (view.lang === 'en') return null
  return (
    views.find(
      (row) =>
        row.boundary === view.boundary &&
        row.lang === 'en' &&
        row.blockType === view.blockType,
    ) ?? null
  )
}

/** 원어 행·형제 부재는 null — 서버가 그렇게 낸다(화면 가드는 null을 «승인 불가»로 읽는다). */
function sourceStatusOf(view: MockView): string | null {
  return sourceSiblingOf(view)?.status ?? null
}

/**
 * KO 승인은 원어를 동반 승인한다 — 원어가 검역 없는 validated이거나 이미 승인·게시여야 한다.
 * 형제가 없는 것도 같은 거절이다(서버 판정식과 같다).
 */
function isSourceApprovable(view: MockView) {
  if (view.lang === 'en') return true
  const sibling = sourceSiblingOf(view)
  if (!sibling) return false
  if (sibling.status === 'validated') return !sibling.signals.forwardBleed
  return sibling.status === 'approved' || sibling.status === 'published'
}

/** 단건 승인 사전 판정 — 걸린 첫 조건을 말한다(서버와 같은 순서). */
function approvalBlocker(view: MockView): string | null {
  if (view.status !== 'validated') return 'status'
  if (view.signals.forwardBleed) return 'quarantine'
  if (view.signals.isolation) return 'isolation'
  if (view.commands.length > 0) return 'pending-commands'
  if (!isSourceApprovable(view)) return 'source-not-approvable'
  return null
}

/** 일괄 승인 자격 — 단건 사전 판정 통과 + 신호 6종 전부 꺼짐(서버가 판정한다). */
function isBatchApprovable(view: MockView) {
  return approvalBlocker(view) === null && signalCountOf(view) === 0
}

function activeVersionOf(view: MockView) {
  return view.versions.find((version) => version.isActive) ?? view.versions[0]
}

function detailOf(view: MockView) {
  return {
    status: view.status,
    payload: activeVersionOf(view).payload,
    payloadLen: JSON.stringify(activeVersionOf(view).payload).length,
    signals: view.signals,
    gate1Passed: view.gate1Passed,
    gate2Passed: view.gate2Passed,
    reasons: view.reasons,
    quality: view.quality,
    sourceQuality: view.sourceQuality ?? null,
    sourceStatus: sourceStatusOf(view),
    hallucination: view.hallucination ?? null,
    maskTokenCount: view.maskTokenCount,
    maskedSurfaces: view.maskedSurfaces,
    pendingCommandCount: view.commands.length,
    quarantineConfirmedBy: view.quarantineConfirmedBy,
    quarantineConfirmedAt: view.quarantineConfirmedAt,
    releasedBy: view.releasedBy ?? null,
    releasedAt: view.releasedAt ?? null,
    generatedTraceUrl: view.generatedTraceUrl,
    cardTargets: view.cardTargets,
    adminEdited: view.adminEdited,
    ...rebuildPendingOf(view),
  }
}

function rebuildPendingOf(view: MockView) {
  return {
    rebuildPending: view.rebuildPending ?? false,
    rebuildPendingAt: view.rebuildPending
      ? (view.rebuildPendingAt ?? null)
      : null,
    rebuildPendingOrigin: view.rebuildPending
      ? (view.rebuildPendingOrigin ?? 'fact')
      : null,
    revisitView: view.revisitView ?? false,
  }
}

/** 명령 행 — 서버가 나중에 더한 세 칸은 고정물 명령에 없으면 null이다. */
function commandRowOf(command: MockCommand) {
  return {
    ...command,
    actorName: command.actorName ?? null,
    sourceFact: command.sourceFact ?? null,
    digestFailure: command.digestFailure ?? null,
  }
}

/** 409 `conflicts`의 조건 — 서버 사전 판정이 걸린 첫 축 하나. null이면 전이가 허용된다. */
function conflictConditionOf(view: MockView, targetStatus: string) {
  if (targetStatus === 'approved') {
    return approvalBlocker(view)
  }
  if (targetStatus === 'validated') {
    // 검역 해제 — 검역이 걸린 초안만 풀 수 있다.
    if (view.status !== 'draft') return 'status'
    if (!view.signals.forwardBleed) return 'quarantine'
    return null
  }
  if (targetStatus === 'draft') {
    // 승인 취소는 게시본이 나가기 전에만 성립한다.
    if (activeVersionOf(view).status === 'published') return 'published'
    if (view.status !== 'approved') return 'status'
    return null
  }
  return 'status'
}

/** 양의 정수 조회 파라미터 — 생략은 허용, 형식 위반은 400 `invalid-query`다. */
function positiveIntegerParam(raw: string | null) {
  if (raw === null || raw.length === 0) return { value: null, isValid: true }
  const value = Number(raw)
  return Number.isInteger(value) && value > 0
    ? { value, isValid: true }
    : { value: null, isValid: false }
}

interface PromoteBody {
  viewKeys?: string[]
  targetStatus?: string
  reason?: string
}

interface ActiveVersionBody {
  version?: number
}

interface CommandBody {
  commandType?: string
  targetKey?: { viewKey?: string }
  reason?: string
  instruction?: string
  correction?: Record<string, unknown> | null
}

const CORRECTION_MODES = ['view', 'source', 'remove']

/** 값 교정의 방식 — 생략은 이 뷰만 고치기다. */
function correctionModeOf(
  correction: Record<string, unknown> | null | undefined,
) {
  return typeof correction?.mode === 'string' ? correction.mode : 'view'
}

/** 값 교정 본문 검증 — 서버 검증 표의 사본. 거절 사유 문장을 돌려주고 통과면 null이다. */
function correctionProblem(
  commandType: string,
  correction: Record<string, unknown> | null | undefined,
): string | null {
  // null은 «없음»이다 — 서버도 그렇게 읽는다.
  if (commandType !== 'delta_correct') {
    return correction != null
      ? 'correction is only accepted for delta_correct'
      : null
  }
  if (correction == null) return 'correction is required for delta_correct'
  const mode = correctionModeOf(correction)
  if (!CORRECTION_MODES.includes(mode)) {
    return 'correction.mode must be one of [view, source, remove]'
  }
  for (const key of Object.keys(correction)) {
    if (SOURCE_AXIS_KEYS.includes(key)) {
      return 'correction must not carry the source-fact axis'
    }
    const isKnown =
      key === 'mode' ||
      key === 'viewPath' ||
      (mode !== 'remove' && key === 'correctedFields') ||
      (mode === 'source' && key === 'sourceIndex')
    if (!isKnown) {
      return `correction has an unknown key for mode ${mode}: ${key}`
    }
  }
  if (typeof correction.viewPath !== 'string') {
    return 'correction.viewPath must be a string'
  }
  if (mode === 'remove') return null
  const fields = correction.correctedFields
  if (
    typeof fields !== 'object' ||
    fields === null ||
    Array.isArray(fields) ||
    Object.keys(fields).length === 0
  ) {
    return 'correction.correctedFields must be a non-empty object'
  }
  return null
}

const CORRECTION_MODE_LABELS: Record<string, string> = {
  view: '이 뷰만 고치기',
  source: '원천 사실 고치기',
  remove: '카드 삭제',
}

/** 근원 방식의 카드 판정 — 서버가 카드 대응을 다시 읽어 내리는 판정의 사본이다. */
function sourceCardProblem(
  view: MockView,
  correction: Record<string, unknown> | null | undefined,
): string | null {
  const mode = correctionModeOf(correction)
  if (correction == null || mode === 'view') return null
  const card = view.cardTargets.find(
    (target) => target.viewPath === correction.viewPath,
  )
  if (!card) return `view has no card at ${String(correction.viewPath)}`
  if (mode === 'remove') {
    return card.removable ? null : 'card cannot be removed'
  }
  if (!card.sourceEditable || card.sources === null) {
    return 'card has no per-episode sources yet'
  }
  const fields = correction.correctedFields as Record<string, unknown>
  // 접기 키·회차·사실 경로는 서버가 순번으로 고른다 — 여럿이면 순번 필수, 고칠 필드는 그 회차 사실의 몫만.
  const index = correction.sourceIndex
  if (index === undefined && card.sources.length > 1) {
    return 'correction.sourceIndex is required'
  }
  const chosen = card.sources[typeof index === 'number' ? index : 0]
  if (!chosen) return 'correction.sourceIndex out of range'
  const editable = Object.keys(chosen.fields)
  const outside = Object.keys(fields).filter(
    (field) => !editable.includes(field),
  )
  if (outside.length > 0) {
    return `correction.correctedFields must be within the card's editable fields: ${outside.join(', ')}`
  }
  // 원천 사실은 영어로 저장된다 — 서버도 한글이 섞인 값을 거절한다.
  return containsHangul(fields)
    ? 'source correction values must be English'
    : null
}

/**
 * 근원 교정 명령이 걸리는 뷰 — 그 접기 키를 카드 대응에 실은 같은 블록의 모든 경계·언어 뷰다.
 *
 * 서버의 「그 뷰의 미소화 명령」 좁히기 사본이다. 근원 교정은 다음 잡에서 그 뷰들을 전부 다시
 * 만들므로 그 뷰들의 명령 목록과 승인 자격에 함께 잡힌다.
 */
function viewsCarryingFact(
  view: MockView,
  correction: Record<string, unknown> | null | undefined,
) {
  const { foldKey, episodeOrdinal } = sourceFactOf(view, correction)
  return views.filter(
    (row) =>
      row.blockType === view.blockType &&
      // 회차 있는 명령은 그 회차 이후 경계의 뷰만 막는다 — 대상 전체(카드 삭제)는 모든 경계.
      (episodeOrdinal === null || row.boundary >= episodeOrdinal) &&
      row.cardTargets.some(
        (target) =>
          target.foldKey === foldKey ||
          (target.sources ?? []).some((source) => source.foldKey === foldKey),
      ),
  )
}

/**
 * 근원 명령이 가리키는 사실 — 원천 사실 고치기는 고른 회차 사실(저장 키·회차·경로), 카드 삭제는
 * 카드의 대표 키(회차 없음, 대상 전체)다.
 */
function sourceFactOf(
  view: MockView,
  correction: Record<string, unknown> | null | undefined,
) {
  const card = view.cardTargets.find(
    (target) => target.viewPath === correction?.viewPath,
  )
  if (correctionModeOf(correction) === 'source') {
    const index =
      typeof correction?.sourceIndex === 'number' ? correction.sourceIndex : 0
    const chosen = card?.sources?.[index]
    return {
      foldKey: chosen?.foldKey ?? null,
      episodeOrdinal: chosen?.episodeOrdinal ?? null,
      factPath: chosen?.factPath ?? null,
      action: 'correct',
      scope: 'item',
    }
  }
  return {
    foldKey: card?.foldKey ?? null,
    episodeOrdinal: null,
    factPath: null,
    action: 'remove',
    scope: 'subject',
  }
}

/**
 * 원천 사실 고치기가 지금 활성 사실과 맞는가 — 서버는 고른 출처로 사실을 다시 읽어 값이 다르면
 * 404, 같은 키가 둘이면 409를 준다. 목은 사실 목록 고정물이 정한 두 출처로 흉내 낸다.
 */
function activeFactProblem(
  view: MockView,
  correction: Record<string, unknown> | null | undefined,
) {
  if (correctionModeOf(correction) !== 'source') return null
  const { foldKey } = sourceFactOf(view, correction)
  if (foldKey === STALE_SOURCE_FOLD_KEY) {
    return problem(404, 'fact-not-found', 'card source differs from the fact')
  }
  if (foldKey === AMBIGUOUS_SOURCE_FOLD_KEY) {
    return problem(409, 'fact-ambiguous', 'same key appears twice')
  }
  return null
}

/** 같은 블록에서 가장 높은 경계 — 카드 삭제의 적재 경계(작품 진행 회차)를 흉내 낸다. */
function latestBoundary(view: MockView) {
  return Math.max(
    ...views
      .filter((row) => row.blockType === view.blockType)
      .map((row) => row.boundary),
  )
}

export const reviewHandlers = [
  http.get('*/v1/anime/:animeId/views', ({ request, params }) => {
    const animeId = String(params.animeId)
    const search = new URL(request.url).searchParams
    const lang = search.get('lang')
    if (!lang) {
      return problem(400, 'invalid-query', 'lang is required')
    }
    const boundaryParam = positiveIntegerParam(search.get('boundary'))
    if (!boundaryParam.isValid) {
      return problem(
        400,
        'invalid-query',
        'boundary must be a positive integer',
      )
    }
    const unreviewedOnly = search.get('unreviewedOnly') === 'true'

    // 최대 경계는 요청 언어 기준이다 — 그 언어의 뷰가 없으면 null과 빈 목록이다(맨몸 진입 규약).
    const boundaries = views
      .filter((view) => view.lang === lang)
      .map((view) => view.boundary)
    const maxBoundary = boundaries.length > 0 ? Math.max(...boundaries) : null
    const boundary = boundaryParam.value ?? maxBoundary

    const items = views
      .filter((view) => view.boundary === boundary && view.lang === lang)
      .filter(
        (view) =>
          !unreviewedOnly ||
          view.status === 'draft' ||
          view.status === 'validated',
      )
      .sort(
        (left, right) =>
          blockRank(left.blockType) - blockRank(right.blockType) ||
          left.blockType.localeCompare(right.blockType),
      )
      .map((view) => ({
        viewKey: viewKeyOf(animeId, view),
        blockType: view.blockType,
        status: view.status,
        signalCount: signalCountOf(view),
        isBatchApprovable: isBatchApprovable(view),
        ...rebuildPendingOf(view),
      }))

    return HttpResponse.json({ maxBoundary, items })
  }),

  http.get('*/v1/views/:viewKey/versions/:version', ({ params }) => {
    const view = findView(decodeURIComponent(String(params.viewKey)))
    const version = view?.versions.find(
      (row) => row.version === Number(params.version),
    )
    if (!version) {
      return problem(404, 'not-found', 'version not found')
    }
    return HttpResponse.json({ payload: version.payload })
  }),

  http.get('*/v1/views/:viewKey/versions', ({ params }) => {
    const view = findView(decodeURIComponent(String(params.viewKey)))
    if (!view) {
      return problem(404, 'not-found', 'view not found')
    }
    // 목록에는 본문을 싣지 않는다 — 고른 판만 단건으로 읽는다.
    return HttpResponse.json({
      items: view.versions.map((version) => ({
        version: version.version,
        isActive: version.isActive,
        status: version.status,
        createdAt: version.createdAt,
        versionPublishedAt: version.versionPublishedAt,
        adminEdited: version.adminEdited,
      })),
    })
  }),

  http.get('*/v1/views/:viewKey', ({ params }) => {
    const view = findView(decodeURIComponent(String(params.viewKey)))
    if (!view) {
      return problem(404, 'not-found', 'view not found')
    }
    return HttpResponse.json(detailOf(view))
  }),

  http.post('*/v1/views/promote', async ({ request }) => {
    const body = (await request.json()) as PromoteBody
    const targetStatus = body.targetStatus ?? ''
    if (!TARGET_STATUSES.includes(targetStatus)) {
      return problem(
        400,
        'invalid-request',
        'targetStatus must be one of validated, approved, draft',
      )
    }
    // 서버는 중복 키를 순서를 지키며 접은 뒤 개수를 센다.
    const keys = Array.from(new Set(body.viewKeys ?? []))
    if (keys.length === 0) {
      return problem(
        400,
        'invalid-request',
        'viewKeys must contain at least one viewKey',
      )
    }
    if ((body.reason ?? '').length > REASON_MAX_LENGTH) {
      return problem(400, 'invalid-request', 'reason is too long')
    }
    if (SINGLE_KEY_TARGETS.includes(targetStatus) && keys.length !== 1) {
      return problem(
        400,
        'invalid-request',
        `${targetStatus} accepts exactly one viewKey`,
      )
    }
    const targets = keys.map((viewKey) => findView(viewKey))
    if (targets.some((view) => view === null)) {
      return problem(404, 'not-found', 'view not found')
    }
    // 전량 원자 — 하나라도 조건을 어기면 전체가 무효다. 걸린 뷰와 조건은 확장 속성으로 싣는다.
    const resolved = targets as MockView[]
    const conflicts = resolved.flatMap((view, index) => {
      const condition = conflictConditionOf(view, targetStatus)
      return condition === null ? [] : [{ viewKey: keys[index], condition }]
    })
    if (conflicts.length > 0) {
      return problem(409, 'transition-conflict', 'transition not allowed', {
        conflicts,
      })
    }

    for (const view of resolved) {
      view.status = targetStatus
      activeVersionOf(view).status = targetStatus
      // 검역 해제 — 계약 함수는 상태·신호·해제 스탬프를 한 문장에서 함께 쓴다. 같은 delta의 동반
      // 해제는 픽스처에 delta 축이 없어 흉내 내지 않는다.
      if (targetStatus === 'validated') {
        view.signals.forwardBleed = false
        view.releasedBy = '검수자 김민우'
        view.releasedAt = '2026-08-14T05:40:00Z'
      }
      // 동반 승인 — 번역 키 승인이 검역 없는 validated 원어 형제를 함께 approved로 올린다(계약 규칙 ①·②).
      if (targetStatus === 'approved') {
        const sibling = sourceSiblingOf(view)
        if (sibling?.status === 'validated' && !sibling.signals.forwardBleed) {
          sibling.status = 'approved'
          activeVersionOf(sibling).status = 'approved'
        }
      }
    }
    return new HttpResponse(null, { status: 200 })
  }),

  http.post('*/v1/views/:viewKey/hold-quarantine', ({ params }) => {
    const view = findView(decodeURIComponent(String(params.viewKey)))
    if (!view) {
      return problem(404, 'not-found', 'view not found')
    }
    if (!view.signals.forwardBleed) {
      return problem(409, 'no-quarantine', 'quarantine not raised')
    }
    // 계약 함수는 조건 없이 덮어쓴다 — 재확인하면 마지막 확인자·시각이 남는다.
    view.quarantineConfirmedBy = '검수자 김민우'
    view.quarantineConfirmedAt = '2026-08-14T05:30:00Z'
    return new HttpResponse(null, { status: 200 })
  }),

  http.post(
    '*/v1/views/:viewKey/active-version',
    async ({ params, request }) => {
      const view = findView(decodeURIComponent(String(params.viewKey)))
      if (!view) {
        return problem(404, 'not-found', 'view not found')
      }
      const body = (await request.json()) as ActiveVersionBody
      // 판정 순서는 계약과 같다 — 뷰 자격(이미 대표 → 억제 중 → 게시 중)이 먼저, 대상 판 부재가 뒤다.
      if (activeVersionOf(view).version === body.version) {
        return problem(
          409,
          'version-select-conflict',
          'version already active',
          { reason: 'already-active' },
        )
      }
      if (view.isSuppressed) {
        return problem(409, 'version-select-conflict', 'view is suppressed', {
          reason: 'suppressed',
        })
      }
      if (activeVersionOf(view).status === 'published') {
        return problem(
          409,
          'version-select-conflict',
          'active version is published',
          { reason: 'published' },
        )
      }
      const target = view.versions.find((row) => row.version === body.version)
      if (!target) {
        return problem(404, 'not-found', 'version not found')
      }

      for (const row of view.versions) {
        row.isActive = row.version === target.version
      }
      view.status = target.status
      return new HttpResponse(null, { status: 200 })
    },
  ),

  http.post('*/v1/commands', async ({ request }) => {
    const body = (await request.json()) as CommandBody
    const commandType = body.commandType ?? ''
    if (!COMMAND_TYPES.includes(commandType)) {
      return problem(
        400,
        'invalid-request',
        'commandType must be one of block_regen, delta_correct, retranslate',
      )
    }
    const reason = body.reason?.trim() ?? ''
    if (reason.length === 0) {
      return problem(400, 'invalid-request', 'reason is required')
    }
    if (reason.length > REASON_MAX_LENGTH) {
      return problem(400, 'invalid-request', 'reason is too long')
    }
    const instruction = body.instruction?.trim() ?? ''
    // 재생성형은 지침이 필수다 — 서버와 같다.
    if (instruction.length === 0 && INSTRUCTION_TYPES.includes(commandType)) {
      return problem(
        400,
        'invalid-request',
        'instruction is required for block_regen, retranslate',
      )
    }
    if (instruction.length > 0 && !INSTRUCTION_TYPES.includes(commandType)) {
      return problem(
        400,
        'invalid-request',
        'instruction is only accepted for block_regen, retranslate',
      )
    }
    if (instruction.length > INSTRUCTION_MAX_LENGTH) {
      return problem(400, 'invalid-request', 'instruction is too long')
    }
    const rejected = correctionProblem(commandType, body.correction)
    if (rejected !== null) {
      return problem(400, 'invalid-request', rejected)
    }
    // 재번역은 번역 뷰만 — 원어 뷰에는 지울 번역이 없어 서버가 거절한다.
    if (
      commandType === 'retranslate' &&
      (parseViewKey(body.targetKey?.viewKey ?? '')?.lang ?? '') === 'en'
    ) {
      return problem(
        400,
        'invalid-request',
        'retranslate is not accepted for source-language (en) views',
      )
    }
    // 수집 블록(삽입곡 정리)의 값 교정은 서버가 거절한다 — 사실이 곡 자산의 거울이라 다음 수집이 되돌린다.
    if (
      commandType === 'delta_correct' &&
      (parseViewKey(body.targetKey?.viewKey ?? '')?.blockType ?? '') ===
        'music-releases'
    ) {
      return problem(
        400,
        'invalid-request',
        'delta_correct is not accepted for collected blocks (music-releases)',
      )
    }
    // 뷰 부재는 형태 검증 뒤에 본다 — 서버가 계약을 부른 뒤에야 «없는 뷰»를 가르기 때문이다.
    const viewKey = body.targetKey?.viewKey ?? ''
    const view = findView(viewKey)
    if (!view) {
      return problem(404, 'not-found', 'view not found')
    }

    const cardProblem = sourceCardProblem(view, body.correction)
    if (cardProblem !== null) {
      return problem(400, 'invalid-request', cardProblem)
    }
    const factProblem = activeFactProblem(view, body.correction)
    if (factProblem !== null) return factProblem

    commandSequence += 1
    const commandId = `cmd-new-${commandSequence}`
    const mode = correctionModeOf(body.correction)
    const isSourceCommand = commandType === 'delta_correct' && mode !== 'view'
    // 근원 방식의 대상 키는 원어 뷰다 — 카드 삭제는 작품 진행 회차 경계(목은 가장 높은 경계로 흉내 낸다).
    const targetBoundary =
      isSourceCommand && mode === 'remove'
        ? latestBoundary(view)
        : view.boundary
    const targetLang = isSourceCommand ? 'en' : view.lang
    const sourceFact = isSourceCommand
      ? sourceFactOf(view, body.correction)
      : null
    // 이름표 꼬리는 방식이고, 원천 사실 명령은 그 앞에 접기 키를 넣는다(서버 형태).
    const modeLabel =
      commandType !== 'delta_correct'
        ? ''
        : sourceFact
          ? ` · ${sourceFact.foldKey} · ${CORRECTION_MODE_LABELS[mode]}`
          : ` · ${CORRECTION_MODE_LABELS[mode]}`
    const owners = isSourceCommand
      ? viewsCarryingFact(view, body.correction)
      : [view]
    for (const owner of owners) {
      // 최신 순 — 서버가 적재 시각 내림차순으로 낸다.
      owner.commands.unshift({
        commandId,
        commandType,
        targetLabel: `${targetBoundary}화 · ${targetLang.toUpperCase()} · ${view.blockType}${modeLabel}`,
        createdAt: '2026-08-14T06:00:00Z',
        actorName: currentMockAccountId(),
        sourceFact:
          sourceFact && sourceFact.foldKey !== null
            ? {
                blockType: view.blockType,
                foldKey: sourceFact.foldKey,
                episodeOrdinal: sourceFact.episodeOrdinal,
                factPath: sourceFact.factPath,
                itemDigest: null,
                action: sourceFact.action,
                scope: sourceFact.scope,
              }
            : null,
        digestFailure: null,
      })
    }
    return HttpResponse.json({ commandId })
  }),

  http.post('*/v1/commands/:commandId/cancel', ({ params }) => {
    const commandId = String(params.commandId)
    // 근원 교정 명령은 여러 뷰에 걸려 있다 — 취소하면 모든 뷰에서 빠진다.
    const owners = views.filter((view) =>
      view.commands.some((command) => command.commandId === commandId),
    )
    if (owners.length === 0) {
      return problem(409, 'command-consumed', 'command already consumed')
    }
    for (const owner of owners) {
      owner.commands = owner.commands.filter(
        (command) => command.commandId !== commandId,
      )
    }
    return new HttpResponse(null, { status: 200 })
  }),

  http.get('*/v1/anime/:animeId/pending-commands', ({ request }) => {
    const viewKey = new URL(request.url).searchParams.get('viewKey')

    // ⚠ **뷰로 좁힌 요청만 받는다.** 이 표면은 작품 개요 탭과 같은 경로를 쓰는데, 이 목이 먼저
    // 서 있어 축이 없는 요청까지 삼키면 개요의 「미소화 검수 명령」이 작품 전체가 아니라 검수
    // 목의 명령을 그리게 된다. 응답을 만들지 않고 돌려보내면 MSW가 뒤의 개요 핸들러로 넘긴다.
    if (!viewKey) return undefined

    const scoped = findView(viewKey)
    const items = scoped ? scoped.commands.map(commandRowOf) : []

    // `hasActiveJob`은 작품 개요 탭이 쓰는 값이다 — 같은 표면이라 형태를 맞춰 둔다.
    return HttpResponse.json({ items, hasActiveJob: false })
  }),
]
