import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { currentMockAccountId } from '@/mocks/session-state'
import { NICKNAME_AI_QUESTIONS } from '@/schemas/nickname-ai-thresholds'
import type {
  NicknameAiQuestion,
  NicknameAiThresholds,
} from '@/schemas/nickname-ai-thresholds'

/**
 * 닉네임 AI 판정 기준값 목 (서버 admin-api와 맞춘 계약 그대로).
 *
 * **목이 곧 계약 예시다.** 서버처럼 질문마다 따로 정한 값만 메모리에 들고, 없으면 기본값으로 답한다
 * (`configured: false`). 처음은 셋 다 기본값이고 바꾼 적이 없다.
 *
 * 변경은 세 값을 한 번에 받아 셋 다 「설정됨」으로 저장한다 — 본문이 늘 세 값을 싣기 때문이다(바꾸지
 * 않은 값도 저장된다는 것은 목의 가정이다). 값 위반은 400 `invalid-request`이고 `detail`은 admin-api
 * 문장 그대로다(`"<칸> must be a number from 0 to 1 with at most 2 decimal places"`). 질문 순서로 검사해
 * 첫 위반 하나만 낸다. 화면은 `detail`을 그리지 않는다.
 *
 * 503(설정 저장소 장애)은 목이 스스로 내지 않는다 — 테스트가 `server.use`로 덮는다.
 */

const DEFAULT_VALUE = 0 // [비공개] 운영 값은 공개 저장소에서 제외

interface MockThresholdState {
  values: Partial<Record<NicknameAiQuestion, number>>
  updatedAt: string | null
  updatedBy: string | null
}

function initialState(): MockThresholdState {
  return { values: {}, updatedAt: null, updatedBy: null }
}

let state = initialState()

/** 테스트 간 격리 — 변경이 목 상태를 실제로 고치므로 테스트마다 처음 상태에서 시작한다. */
export function resetNicknameAiThresholdMocks(): void {
  state = initialState()
}

/** 이미 누가 바꿔 둔 상태로 시작한다 — 「설정됨」 칩과 마지막 변경 줄을 볼 때 쓴다. */
export function seedNicknameAiThresholds(
  values: Partial<Record<NicknameAiQuestion, number>>,
  changed: { at: string; by: string },
): void {
  state = {
    values: { ...values },
    updatedAt: changed.at,
    updatedBy: changed.by,
  }
}

function responseBody(): NicknameAiThresholds {
  function threshold(question: NicknameAiQuestion) {
    const value = state.values[question]
    return value === undefined
      ? { value: DEFAULT_VALUE, configured: false }
      : { value, configured: true }
  }
  return {
    inappropriate: threshold('inappropriate'),
    political: threshold('political'),
    impersonation: threshold('impersonation'),
    defaultValue: DEFAULT_VALUE,
    updatedAt: state.updatedAt,
    updatedBy: state.updatedBy,
  }
}

function invalidRequest(detail: string) {
  // `detail`은 진단용 영문이다 — 화면은 이것을 그리지 않는다.
  return HttpResponse.json(
    {
      type: 'invalid-request',
      title: 'invalid-request',
      status: 400,
      detail,
    },
    { status: 400 },
  )
}

/** admin-api 기준값 칸 위반 문장. */
function thresholdViolation(question: NicknameAiQuestion) {
  return invalidRequest(
    `${question} must be a number from 0 to 1 with at most 2 decimal places`,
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

/** 0 이상 1 이하, 소수 둘째 자리까지. */
function isThreshold(value: unknown): value is number {
  return (
    typeof value === 'number' &&
    Number.isFinite(value) &&
    value >= 0 &&
    value <= 1 &&
    Math.round(value * 100) / 100 === value
  )
}

export const nicknameAiThresholdHandlers: RequestHandler[] = [
  http.get('*/v1/nickname-ai/thresholds', () =>
    HttpResponse.json(responseBody()),
  ),

  http.put('*/v1/nickname-ai/thresholds', async ({ request }) => {
    const body = await readJson(request)
    // 깨진 JSON·객체 아닌 본문은 Spring 기본 문장이다(목의 가정).
    if (!isRecord(body)) return invalidRequest('Failed to read request')
    for (const question of NICKNAME_AI_QUESTIONS) {
      if (!isThreshold(body[question])) return thresholdViolation(question)
    }

    const values = body as Record<NicknameAiQuestion, number>
    state = {
      values: {
        inappropriate: values.inappropriate,
        political: values.political,
        impersonation: values.impersonation,
      },
      updatedAt: new Date().toISOString(),
      // 바꾼 사람은 세션 계정이다 — 본문에 같은 이름 키가 와도 무시한다.
      updatedBy: currentMockAccountId() ?? 'admin-example',
    }
    return HttpResponse.json(responseBody())
  }),
]
