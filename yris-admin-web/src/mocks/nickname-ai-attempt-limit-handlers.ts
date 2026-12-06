import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { currentMockAccountId } from '@/mocks/session-state'
import { NICKNAME_AI_ATTEMPT_LIMIT_FIELDS } from '@/schemas/nickname-ai-attempt-limit'
import type {
  NicknameAiAttemptLimit,
  NicknameAiAttemptLimitField,
} from '@/schemas/nickname-ai-attempt-limit'

/**
 * 닉네임 거절 시도 한도 목 (서버 admin-api와 맞춘 계약 그대로).
 *
 * **목이 곧 계약 예시다.** 서버처럼 따로 정한 칸만 메모리에 들고, 없으면 기본값으로 답한다
 * (`configured: false`). 처음은 둘 다 기본값이고 바꾼 적이 없다.
 *
 * 변경은 두 칸을 한 번에 받아 둘 다 「설정됨」으로 저장한다. 칸은 JSON 정수만 받는다 — 문자열·null·
 * 소수(`5.5`)는 위반이다. 검사 순서는 `maxRejections` → `windowMinutes`이고 첫 위반 하나만 400
 * `invalid-request`로 낸다. `detail`은 admin-api 문장 그대로다. `5.0`처럼 소수점만 붙은 정수 표기는
 * 서버가 거부하지만 `JSON.parse` 뒤에는 5와 같아 목은 가르지 않는다(목의 한계).
 *
 * 503(설정 저장소 장애)은 목이 스스로 내지 않는다 — 테스트가 `server.use`로 덮는다.
 */

// [비공개] 운영 값은 공개 저장소에서 제외
const DEFAULT_VALUE: Record<NicknameAiAttemptLimitField, number> = {
  maxRejections: 0,
  windowMinutes: 0,
}

/** 칸마다 허용 범위 — admin-api 검사기와 같다. */
const RANGES: Record<
  NicknameAiAttemptLimitField,
  { min: number; max: number }
> = {
  maxRejections: { min: 1, max: 100 },
  windowMinutes: { min: 1, max: 1440 },
}

interface MockAttemptLimitState {
  values: Partial<Record<NicknameAiAttemptLimitField, number>>
  updatedAt: string | null
  updatedBy: string | null
}

function initialState(): MockAttemptLimitState {
  return { values: {}, updatedAt: null, updatedBy: null }
}

let state = initialState()

/** 테스트 간 격리 — 변경이 목 상태를 실제로 고치므로 테스트마다 처음 상태에서 시작한다. */
export function resetNicknameAiAttemptLimitMocks(): void {
  state = initialState()
}

/** 이미 누가 바꿔 둔 상태로 시작한다 — 「설정됨」 칩과 마지막 변경 줄을 볼 때 쓴다. */
export function seedNicknameAiAttemptLimit(
  values: Partial<Record<NicknameAiAttemptLimitField, number>>,
  changed: { at: string; by: string },
): void {
  state = {
    values: { ...values },
    updatedAt: changed.at,
    updatedBy: changed.by,
  }
}

function responseBody(): NicknameAiAttemptLimit {
  function field(name: NicknameAiAttemptLimitField) {
    const value = state.values[name]
    return value === undefined
      ? { value: DEFAULT_VALUE[name], configured: false }
      : { value, configured: true }
  }
  return {
    maxRejections: field('maxRejections'),
    windowMinutes: field('windowMinutes'),
    defaultValue: { ...DEFAULT_VALUE },
    updatedAt: state.updatedAt,
    updatedBy: state.updatedBy,
  }
}

function problem(status: number, detail: string) {
  // `detail`은 진단용 영문이다 — 화면은 이것을 그리지 않는다.
  return HttpResponse.json(
    { type: 'invalid-request', title: 'invalid-request', status, detail },
    { status },
  )
}

/** admin-api 칸 위반 문장. */
function violation(field: NicknameAiAttemptLimitField) {
  const { min, max } = RANGES[field]
  return problem(400, `${field} must be an integer from ${min} to ${max}`)
}

function isJsonRequest(request: Request) {
  return (
    request.headers
      .get('content-type')
      ?.toLowerCase()
      .startsWith('application/json') ?? false
  )
}

async function readJson(request: Request): Promise<unknown> {
  try {
    return await request.json()
  } catch {
    return undefined
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isInRange(field: NicknameAiAttemptLimitField, value: unknown) {
  const { min, max } = RANGES[field]
  return (
    typeof value === 'number' &&
    Number.isInteger(value) &&
    value >= min &&
    value <= max
  )
}

export const nicknameAiAttemptLimitHandlers: RequestHandler[] = [
  http.get('*/v1/nickname-ai/attempt-limit', () =>
    HttpResponse.json(responseBody()),
  ),

  http.put('*/v1/nickname-ai/attempt-limit', async ({ request }) => {
    // JSON 본문만 받는다 — 서버 `consumes = application/json`.
    if (!isJsonRequest(request)) {
      return problem(415, 'Content-Type is not supported.')
    }
    const body = await readJson(request)
    // 깨진 JSON·객체 아닌 본문은 Spring 기본 문장이다(목의 가정).
    if (!isRecord(body)) return problem(400, 'Failed to read request')
    for (const field of NICKNAME_AI_ATTEMPT_LIMIT_FIELDS) {
      if (!isInRange(field, body[field])) return violation(field)
    }

    state = {
      values: {
        maxRejections: body.maxRejections as number,
        windowMinutes: body.windowMinutes as number,
      },
      updatedAt: new Date().toISOString(),
      // 바꾼 사람은 세션 계정이다 — 본문에 같은 이름 키가 와도 무시한다.
      updatedBy: currentMockAccountId() ?? 'admin-example',
    }
    return HttpResponse.json(responseBody())
  }),
]
