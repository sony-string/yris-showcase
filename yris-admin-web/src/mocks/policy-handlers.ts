import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { currentMockAccountId } from '@/mocks/session-state'
import { isPolicySlug } from '@/schemas/policies'
import type {
  PolicyHistoryAction,
  PolicyHistoryEntry,
  PolicyList,
  PolicyListVersion,
  PolicySlug,
  PolicyStatus,
  PolicyVersion,
} from '@/schemas/policies'

/**
 * 약관·처리방침 버전 관리 목 (계약 정본은 ARCH-FDH-289 §5 · 동작은 SPEC-FDH-289-admin-be §2·§3).
 *
 * **목이 서버와 같은 규칙으로 돈다.** 작성본(`yris_admin`)과 시행본(`yris_core`)을 따로 들고, 목록·
 * 상태·기록·오류 슬러그를 admin-be 와 같은 순서로 정한다. 그래서 「다른 어드민이 먼저 시행했다」
 * 같은 경쟁도 아래 `policyMock` 으로 상태만 바꿔 두면 화면이 실제 오류 응답을 받는다.
 *
 * - 상태: 작성 중 = 닫히지 않은 작성본, 시행 중 = 시행 시각이 지난 버전 중 번호 최대, 그 밖은 지난 버전.
 * - 기록: 만들기·저장·시행만 남기고 삭제는 남기지 않는다(SD-9). 응답은 시간순이다.
 * - 목록: 번호 내림차순, 같은 번호면 작성 중 행이 앞이다(잔해 두 행).
 */

interface CoreVersion {
  version: number
  publishedAt: string
  bodyKo: string
  bodyEn: string
}

type DraftClose = 'PUBLISHED' | 'DELETED'

interface Draft {
  id: number
  slug: PolicySlug
  version: number
  bodyKo: string | null
  bodyEn: string | null
  closed: DraftClose | null
}

interface AuditRow {
  draftId: number
  action: PolicyHistoryAction
  actorName: string
  at: string
}

interface PolicyMockState {
  core: Record<PolicySlug, CoreVersion[]>
  drafts: Draft[]
  audit: AuditRow[]
  nextDraftId: number
}

/** 브라우저 로컬 시각으로 ISO 값을 만든다 — 어느 시간대에서 돌려도 화면 표기가 시안과 같다. */
function localIso(
  year: number,
  month: number,
  day: number,
  hour: number,
  minute: number,
): string {
  return new Date(year, month - 1, day, hour, minute).toISOString()
}

const PRIVACY_V1_KO = [
  'YRIS 개인정보처리방침',
  '',
  '시행일: 2026년 9월 1일',
  '',
  'YRIS 운영팀(이하 "운영팀")은 이용자의 개인정보를 소중히 다루며 「개인정보 보호법」 등 관련 법령을 준수합니다.',
  '',
  '1. 수집하는 개인정보 항목',
  '- 이름',
  '- 이메일 주소',
].join('\n')

const PRIVACY_V1_EN = [
  'YRIS Privacy Policy',
  '',
  'Effective date: September 1, 2026',
  '',
  'The YRIS team values your personal information and complies with applicable laws.',
  '',
  '1. Personal information we collect',
  '- Name',
  '- Email address',
].join('\n')

const TERMS_V1_KO = [
  'YRIS 이용약관',
  '',
  '시행일: 2026년 9월 1일',
  '',
  '제1조 (목적)',
  '이 약관은 YRIS가 제공하는 서비스의 이용 조건을 정합니다.',
].join('\n')

const TERMS_V1_EN = [
  'YRIS Terms of Service',
  '',
  'Effective date: September 1, 2026',
  '',
  'Article 1 (Purpose)',
  'These terms set out the conditions for using YRIS.',
].join('\n')

/**
 * 초기 상태 — 시안 289.1A 그대로다.
 *
 * - 처리방침: v1은 SQL로 넣은 시행 중(기록 없음), v2는 작성 중(만들기·저장·저장).
 * - 이용약관: v1 시행 중 하나(SQL).
 */
function createState(): PolicyMockState {
  const septemberFirst = localIso(2026, 9, 1, 10, 0)
  return {
    core: {
      'privacy-policy': [
        {
          version: 1,
          publishedAt: septemberFirst,
          bodyKo: PRIVACY_V1_KO,
          bodyEn: PRIVACY_V1_EN,
        },
      ],
      terms: [
        {
          version: 1,
          publishedAt: septemberFirst,
          bodyKo: TERMS_V1_KO,
          bodyEn: TERMS_V1_EN,
        },
      ],
    },
    drafts: [
      {
        id: 1,
        slug: 'privacy-policy',
        version: 2,
        bodyKo: PRIVACY_V1_KO.replace(
          '시행일: 2026년 9월 1일',
          '시행일: 2026년 10월 7일',
        ),
        bodyEn: PRIVACY_V1_EN.replace(
          'Effective date: September 1, 2026',
          'Effective date: October 7, 2026',
        ),
        closed: null,
      },
    ],
    audit: [
      {
        draftId: 1,
        action: 'CREATE',
        actorName: 'admin-example',
        at: localIso(2026, 10, 7, 21, 5),
      },
      {
        draftId: 1,
        action: 'SAVE',
        actorName: 'admin-sej',
        at: localIso(2026, 10, 7, 22, 10),
      },
      {
        draftId: 1,
        action: 'SAVE',
        actorName: 'admin-example',
        at: localIso(2026, 10, 7, 22, 40),
      },
    ],
    nextDraftId: 2,
  }
}

let state = createState()

/** 서버의 `Clock` 빈 자리 — 테스트가 저장·시행 시각을 정해 둘 수 있게 바꿔 끼운다. */
let now: () => Date = () => new Date()

/** 테스트 간 격리 — 쓰기가 목 상태를 실제로 고치므로 테스트마다 초기 상태에서 시작한다. */
export function resetPolicyMocks(): void {
  state = createState()
  now = () => new Date()
}

/** 목의 시계를 고정한다 — 저장·시행 시각과 상태 판정이 이 값을 쓴다. */
export function setPolicyMockClock(at: Date): void {
  now = () => at
}

function actor(): string {
  return currentMockAccountId() ?? 'admin-example'
}

function openDraftOf(slug: PolicySlug): Draft | undefined {
  return state.drafts.find(
    (draft) => draft.slug === slug && draft.closed === null,
  )
}

function publishedDraftOf(slug: PolicySlug, version: number) {
  return state.drafts.find(
    (draft) =>
      draft.slug === slug &&
      draft.version === version &&
      draft.closed === 'PUBLISHED',
  )
}

function coreVersionOf(slug: PolicySlug, version: number) {
  return state.core[slug].find((row) => row.version === version)
}

/** 시행 중 = 시행 시각이 지난 버전 중 번호 최대(FDH-28 질의). */
function activeVersionOf(slug: PolicySlug): CoreVersion | undefined {
  const at = now().getTime()
  return state.core[slug]
    .filter((row) => new Date(row.publishedAt).getTime() <= at)
    .reduce<CoreVersion | undefined>(
      (best, row) =>
        best === undefined || row.version > best.version ? row : best,
      undefined,
    )
}

function coreStatusOf(slug: PolicySlug, version: number): PolicyStatus {
  return activeVersionOf(slug)?.version === version ? 'ACTIVE' : 'SUPERSEDED'
}

function historyOf(draft: Draft | undefined): PolicyHistoryEntry[] {
  if (draft === undefined) return []
  return state.audit
    .filter((row) => row.draftId === draft.id)
    .sort((a, b) => a.at.localeCompare(b.at))
    .map(({ action, actorName, at }) => ({ action, actorName, at }))
}

function lastOf(draft: Draft | undefined, action: PolicyHistoryAction) {
  return historyOf(draft)
    .filter((entry) => entry.action === action)
    .at(-1)
}

function listRow(
  draft: Draft | undefined,
  base: Pick<PolicyListVersion, 'version' | 'status' | 'publishedAt'>,
): PolicyListVersion {
  const published = lastOf(draft, 'PUBLISH')
  const saved = lastOf(draft, 'SAVE')
  return {
    ...base,
    publishedBy: published?.actorName ?? null,
    lastSavedBy: saved?.actorName ?? null,
    lastSavedAt: saved?.at ?? null,
  }
}

function listOf(slug: PolicySlug) {
  const rows: PolicyListVersion[] = state.core[slug].map((row) =>
    listRow(publishedDraftOf(slug, row.version), {
      version: row.version,
      status: coreStatusOf(slug, row.version),
      publishedAt: row.publishedAt,
    }),
  )
  const draft = openDraftOf(slug)
  if (draft !== undefined) {
    rows.push(
      listRow(draft, {
        version: draft.version,
        status: 'DRAFT',
        publishedAt: null,
      }),
    )
  }
  // 번호 내림차순, 같은 번호면 작성 중이 앞(admin-be §2 목록).
  return rows.sort(
    (a, b) =>
      b.version - a.version ||
      Number(b.status === 'DRAFT') - Number(a.status === 'DRAFT'),
  )
}

function draftResponse(draft: Draft): PolicyVersion {
  return {
    slug: draft.slug,
    version: draft.version,
    status: 'DRAFT',
    publishedAt: null,
    bodyKo: draft.bodyKo,
    bodyEn: draft.bodyEn,
    history: historyOf(draft),
  }
}

function coreResponse(slug: PolicySlug, row: CoreVersion): PolicyVersion {
  return {
    slug,
    version: row.version,
    status: coreStatusOf(slug, row.version),
    publishedAt: row.publishedAt,
    bodyKo: row.bodyKo,
    bodyEn: row.bodyEn,
    history: historyOf(publishedDraftOf(slug, row.version)),
  }
}

function record(draft: Draft, action: PolicyHistoryAction, actorName: string) {
  state.audit.push({
    draftId: draft.id,
    action,
    actorName,
    at: now().toISOString(),
  })
}

/** 작성 중 만들기 — 번호는 core 전체 최대 + 1, 본문은 시행 중 본문 복사(admin-be §2 새 버전). */
function createDraft(slug: PolicySlug, actorName: string): Draft {
  const maxVersion = Math.max(0, ...state.core[slug].map((row) => row.version))
  const active = activeVersionOf(slug)
  const draft: Draft = {
    id: state.nextDraftId++,
    slug,
    version: maxVersion + 1,
    bodyKo: active?.bodyKo ?? null,
    bodyEn: active?.bodyEn ?? null,
    closed: null,
  }
  state.drafts.push(draft)
  record(draft, 'CREATE', actorName)
  return draft
}

/** 빈 문자열만 null로 바꾸고 나머지는 공백까지 그대로 둔다(admin-be §2 저장). */
function normalizeBody(value: unknown): string | null {
  return typeof value === 'string' && value !== '' ? value : null
}

function publishDraft(draft: Draft, actorName: string): CoreVersion {
  const row: CoreVersion = {
    version: draft.version,
    publishedAt: now().toISOString(),
    bodyKo: draft.bodyKo ?? '',
    bodyEn: draft.bodyEn ?? '',
  }
  state.core[draft.slug].push(row)
  draft.closed = 'PUBLISHED'
  draft.bodyKo = null
  draft.bodyEn = null
  record(draft, 'PUBLISH', actorName)
  return row
}

/**
 * 다른 어드민·운영 SQL이 한 일을 목 상태에 바로 반영한다 — 경쟁 케이스와 dev 손 확인용이다.
 * 화면은 이 변화를 모른 채로 있다가 다음 요청에서 서버와 같은 오류를 받는다.
 */
export const policyMock = {
  /** 그 정책의 버전·작성본을 모두 지운다(「아직 버전이 없어요」). */
  clear(slug: PolicySlug): void {
    state.core[slug] = []
    state.drafts = state.drafts.filter((draft) => draft.slug !== slug)
  },
  /** 다른 어드민이 「새 버전」을 눌렀다. */
  createDraft(slug: PolicySlug, actorName = 'admin-example2'): number {
    return createDraft(slug, actorName).version
  },
  /** 다른 어드민이 작성 중을 저장했다. */
  saveDraft(
    slug: PolicySlug,
    bodies: { bodyKo: string | null; bodyEn: string | null },
    actorName = 'admin-example2',
  ): void {
    const draft = openDraftOf(slug)
    if (draft === undefined) throw new Error(`${slug}에 작성 중이 없다`)
    draft.bodyKo = bodies.bodyKo
    draft.bodyEn = bodies.bodyEn
    record(draft, 'SAVE', actorName)
  },
  /** 다른 어드민이 작성 중을 시행했다. */
  publishDraft(slug: PolicySlug, actorName = 'admin-example2'): void {
    const draft = openDraftOf(slug)
    if (draft === undefined) throw new Error(`${slug}에 작성 중이 없다`)
    publishDraft(draft, actorName)
  },
  /** 다른 어드민이 작성 중을 지웠다. */
  deleteDraft(slug: PolicySlug): void {
    const draft = openDraftOf(slug)
    if (draft === undefined) throw new Error(`${slug}에 작성 중이 없다`)
    draft.closed = 'DELETED'
  },
  /**
   * 운영 SQL이 core에 버전을 넣었다 — 기록이 없는 버전이다. 같은 번호의 작성 중이 열려 있으면
   * 잔해(두 행)나 번호 충돌이 된다.
   */
  insertSqlVersion(
    slug: PolicySlug,
    row: {
      version: number
      publishedAt: string
      bodyKo: string
      bodyEn: string
    },
  ): void {
    state.core[slug].push({ ...row })
  },
  /** 열린 작성 중의 지금 본문 — 잔해(같은 본문) 상황을 만들 때 쓴다. */
  openDraftBodies(slug: PolicySlug) {
    const draft = openDraftOf(slug)
    return draft === undefined
      ? undefined
      : { version: draft.version, bodyKo: draft.bodyKo, bodyEn: draft.bodyEn }
  },
}

function problem(status: number, type: string, detail: string) {
  // `detail`은 진단용 영문이다 — 화면은 슬러그로만 가른다(admin-be §3.1).
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

function invalidRequest(detail: string) {
  return problem(400, 'invalid-request', detail)
}

function notFound() {
  return problem(
    404,
    'policy-version-not-found',
    'no draft or published version with that number',
  )
}

function alreadyPublished() {
  return problem(
    409,
    'policy-version-published',
    'that version number is already published',
  )
}

/** 경로 값 검사 — 모르는 `slug`와 양의 정수가 아닌 번호는 400이다(admin-be §3.1). */
function parsePath(params: Record<string, unknown>) {
  const slug = String(params.slug)
  const version = Number(params.version)
  if (!isPolicySlug(slug)) return null
  if (
    params.version !== undefined &&
    !(Number.isInteger(version) && version > 0)
  ) {
    return null
  }
  return { slug, version }
}

export const policyHandlers: RequestHandler[] = [
  http.get('*/v1/policies', () => {
    const body: PolicyList = {
      policies: (['privacy-policy', 'terms'] as const).map((slug) => ({
        slug,
        versions: listOf(slug),
      })),
    }
    return HttpResponse.json(body)
  }),

  http.get('*/v1/policies/:slug/versions/:version', ({ params }) => {
    const path = parsePath(params)
    if (path === null) return invalidRequest('unknown slug or bad version')
    const draft = openDraftOf(path.slug)
    if (draft !== undefined && draft.version === path.version) {
      return HttpResponse.json(draftResponse(draft))
    }
    const row = coreVersionOf(path.slug, path.version)
    if (row === undefined) return notFound()
    return HttpResponse.json(coreResponse(path.slug, row))
  }),

  http.post('*/v1/policies/:slug/versions', ({ params }) => {
    const path = parsePath(params)
    if (path === null) return invalidRequest('unknown slug')
    if (openDraftOf(path.slug) !== undefined) {
      return problem(409, 'policy-draft-exists', 'an open draft already exists')
    }
    return HttpResponse.json(draftResponse(createDraft(path.slug, actor())))
  }),

  http.put(
    '*/v1/policies/:slug/versions/:version',
    async ({ params, request }) => {
      const path = parsePath(params)
      if (path === null) return invalidRequest('unknown slug or bad version')
      if (coreVersionOf(path.slug, path.version) !== undefined) {
        return alreadyPublished()
      }
      const draft = openDraftOf(path.slug)
      if (draft === undefined || draft.version !== path.version) {
        return notFound()
      }
      const body = (await request.json()) as {
        bodyKo?: unknown
        bodyEn?: unknown
      } | null
      draft.bodyKo = normalizeBody(body?.bodyKo)
      draft.bodyEn = normalizeBody(body?.bodyEn)
      record(draft, 'SAVE', actor())
      return HttpResponse.json(draftResponse(draft))
    },
  ),

  http.delete('*/v1/policies/:slug/versions/:version', ({ params }) => {
    const path = parsePath(params)
    if (path === null) return invalidRequest('unknown slug or bad version')
    if (coreVersionOf(path.slug, path.version) !== undefined) {
      return alreadyPublished()
    }
    const draft = openDraftOf(path.slug)
    if (draft === undefined || draft.version !== path.version) {
      return notFound()
    }
    // 본문은 남기고 닫기만 한다. 삭제에는 기록을 남기지 않는다(SD-9).
    draft.closed = 'DELETED'
    return new HttpResponse(null, { status: 200 })
  }),

  http.post('*/v1/policies/:slug/versions/:version/publish', ({ params }) => {
    const path = parsePath(params)
    if (path === null) return invalidRequest('unknown slug or bad version')
    const draft = openDraftOf(path.slug)
    const sameDraft =
      draft !== undefined && draft.version === path.version ? draft : undefined
    const existing = coreVersionOf(path.slug, path.version)

    if (existing !== undefined) {
      // 번호가 이미 있다 — 작성본이 없거나 본문이 같으면 닫고 published, 다르면 conflict(LD-2).
      if (
        sameDraft === undefined ||
        (sameDraft.bodyKo === existing.bodyKo &&
          sameDraft.bodyEn === existing.bodyEn)
      ) {
        if (sameDraft !== undefined) {
          sameDraft.closed = 'PUBLISHED'
          sameDraft.bodyKo = null
          sameDraft.bodyEn = null
        }
        return alreadyPublished()
      }
      return problem(
        409,
        'policy-version-conflict',
        'core already has that number with a different body',
      )
    }
    if (sameDraft === undefined) return notFound()
    if (sameDraft.bodyKo === null || sameDraft.bodyEn === null) {
      return problem(
        409,
        'policy-body-missing',
        'both ko and en bodies are required',
      )
    }
    const row = publishDraft(sameDraft, actor())
    return HttpResponse.json(coreResponse(path.slug, row))
  }),
]
