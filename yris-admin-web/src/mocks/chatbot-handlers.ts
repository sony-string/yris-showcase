import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { TURN_RESULTS } from '@/schemas/chatbot'
import type {
  ChatbotConversationRow,
  ChatbotOwner,
  ChatbotTurnDetail,
  ChatbotTurnRow,
  TurnResult,
} from '@/schemas/chatbot'

/**
 * 챗봇 기록 조회 목 (계약 정본은 ARCH-FDH-356 §5 · 칸·규칙 정본은 SPEC-FDH-356-admin-api §2·§3).
 *
 * **목이 곧 계약 예시다.** 서버와 같은 규칙으로 돈다: 턴은 id 내림차순 · 커서는 마지막 턴 id ·
 * 기간은 `[from, to)` · 대화는 (마지막 턴 시각, id) 내림차순이고 기간과 겹치는 대화(`created_at <= to`
 * · `last_turn_at >= from`)만 · 50개씩 · `ownerId`는 회원 식별번호와 방문자 번호 양쪽을 찾는다 ·
 * 형식 위반 400 `invalid-query` · 없는 대상 404 `not-found`.
 *
 * 시각은 **처음 요청을 받은 순간의 분**을 기준으로 거꾸로 센다 — 개발 서버를 언제 띄워도 「7일」에
 * 턴 120개가 들어온다. 테스트가 시계를 고정하면 `resetChatbotMocks()`로 그 시계에서 다시 만든다.
 *
 * 시나리오 스위치 — 사용자 칸에 아래 식별번호를 넣으면 사용자 필터 대신 그 상황을 낸다.
 * - `...000000000503`: 목록 요청이 늘 503 `chatbot-unavailable`. 개발 모드는 StrictMode가 첫 요청을
 *   한 번 버리고 다시 보내 「첫 요청만」 같은 횟수 스위치가 맞지 않는다 — 다시 시도 뒤 200은 vitest가 본다.
 * - `...000000000500`: 첫 묶음은 전체 목록, 「더 보기」는 늘 500.
 */

export const CHATBOT_MOCK_UNAVAILABLE_OWNER =
  '00000000-0000-4000-8000-000000000503'
export const CHATBOT_MOCK_NEXT_PAGE_FAIL_OWNER =
  '00000000-0000-4000-8000-000000000500'

/**
 * 챗봇 기록에만 나오는 작품 — 대시보드 목 작품 목록에 넣으면 타일·큐레이션 수가 바뀌어, 작품 검색
 * 목(`handlers.ts`)만 이 목록을 더 훑는다(SPEC 케이스 3 「리제」 → 「리제로」 #21).
 */
export const CHATBOT_ONLY_ANIME = [
  { animeId: 21, displayTitle: '리제로', isOpened: true, searchAxes: [] },
  { animeId: 22, displayTitle: '리제로 2기', isOpened: true, searchAxes: [] },
  { animeId: 63, displayTitle: '최애의 아이', isOpened: true, searchAxes: [] },
  { animeId: 70, displayTitle: '스틸 볼 런', isOpened: true, searchAxes: [] },
  { animeId: 71, displayTitle: '츠가이', isOpened: true, searchAxes: [] },
  {
    animeId: 72,
    displayTitle: '죠죠의 기묘한 모험',
    isOpened: true,
    searchAxes: [],
  },
]

const TITLE_OF = new Map(
  CHATBOT_ONLY_ANIME.map((anime) => [anime.animeId, anime.displayTitle]),
)

/** 회원 A — 리제로 대화(턴 2)와 츠가이 대화(턴 1), 모두 턴 3개(SPEC 케이스 4). */
export const CHATBOT_MOCK_MEMBER_A: ChatbotOwner = {
  kind: 'member',
  id: '7c1e2a90-5b3d-4c1e-9f2a-6d8e0b1c4a77',
}
const VISITOR_V: ChatbotOwner = {
  kind: 'visitor',
  id: '0a7d3e61-2c4f-4b8a-9e1d-5f3a7c9b2e10',
}
/** 회원 B — 최애의 아이 대화(턴 3)의 주인(SPEC 케이스 14). */
export const CHATBOT_MOCK_MEMBER_B: ChatbotOwner = {
  kind: 'member',
  id: '3f9a0c55-1e2b-4d7a-8c66-b20e9f417a03',
}
const MEMBER_C: ChatbotOwner = {
  kind: 'member',
  id: 'e04b7d12-8a6c-4f3e-b2d1-9c7e5a3f1b64',
}
const VISITOR_W: ChatbotOwner = {
  kind: 'visitor',
  id: '91c4e7a2-3d5b-4e8f-a1c6-7b2d9e4f0a35',
}
const FILLER_OWNERS: ChatbotOwner[] = [
  MEMBER_C,
  { kind: 'member', id: 'b6e2f9d4-7a1c-4d3e-8f5b-2c9a6e1d7b03' },
  { kind: 'visitor', id: '2d8a5c13-9f4e-4b7a-b6c2-e1f3a8d5c947' },
  CHATBOT_MOCK_MEMBER_B,
  { kind: 'member', id: '58f1b3e7-4c2a-4e9d-a7f6-3b1e8c5d2a90' },
  VISITOR_W,
]

/** 단가 — SPEC-FDH-356-admin-api 케이스 8의 값(백만 토큰당 마이크로달러). */
const PRICE = {
  input: 2_000_000,
  cachedInput: 500_000,
  output: 8_000_000,
  embedding: 130_000,
}

/** 이 기능 전에 저장된 턴 — 응답 시간·추적 ID가 없다(PRD US-2-3). 기준보다 3일 넘게 지난 턴이다. */
const LEGACY_BEFORE_MINUTES = 3 * 24 * 60

interface TurnSeed {
  /** 기준 분에서 몇 분 전인가. */
  minutesAgo: number
  question: string
  result: TurnResult | null
  answer: string | null
  tokens?: ChatbotTurnDetail['tokens']
  traceId?: string
  firstSentenceMs?: number
  durationMs?: number
  evidence?: unknown[]
}

interface ConversationSeed {
  animeId: number
  owner: ChatbotOwner
  episodeCut: number
  turns: TurnSeed[]
}

/** 화면 시안(F1~F6)의 대화들 — 값은 시안과 SPEC 케이스에서 왔다. */
const SHOWCASE: ConversationSeed[] = [
  {
    animeId: 21,
    owner: CHATBOT_MOCK_MEMBER_A,
    episodeCut: 3,
    turns: [
      {
        minutesAgo: 18,
        question: '엘자가 처음에 왜 장물 창고에 있던 사람들을 죽인 거야?',
        result: 'answered',
        answer:
          '엘자는 휘장 거래를 의뢰받은 청부업자였고, 거래 현장에 있던 사람을 모두 없애는 것도 의뢰에 들어 있었어요. 3화까지의 내용으로는 의뢰인이 누구인지 아직 나오지 않아요.',
      },
      {
        // SPEC 케이스 9·10 — 토큰·비용·응답 시간·추적 ID.
        minutesAgo: 16,
        question: '그럼 스바루가 죽고 나서 다시 돌아오는 건 엘자랑 관련 있어?',
        result: 'answered',
        answer:
          '엘자와 직접 관련은 없어요. 스바루가 죽으면 정해진 시점으로 돌아가는데, 3화까지는 그 힘이 어디서 왔는지 나오지 않아요.',
        tokens: {
          prompt: 6120,
          cached: 3840,
          completion: 312,
          reasoning: 640,
          embedding: 48,
        },
        traceId: 'be258cf369d037ae148be259cf369d04',
        firstSentenceMs: 1800,
        durationMs: 6400,
        evidence: [
          {
            layer: 2,
            episode: 3,
            source: 'subtitle',
            sourceKey: 's1e3-0412',
          },
          { layer: 1, episode: 2, blockType: 'clue-board' },
        ],
      },
    ],
  },
  {
    animeId: 70,
    owner: VISITOR_V,
    episodeCut: 6,
    turns: [
      {
        minutesAgo: 30,
        question: '자이로가 쓰는 철구 회전은 어떤 원리야?',
        result: 'answered',
        answer:
          '체펠리 가문에 전해지는 기술로, 철구를 회전시켜 그 진동을 상대에게 전해요. 6화까지는 「황금 회전」이라는 이름만 나와요.',
      },
    ],
  },
  {
    animeId: 63,
    owner: CHATBOT_MOCK_MEMBER_B,
    episodeCut: 4,
    turns: [
      {
        minutesAgo: 62,
        question: '아이 엔딩 어떻게 돼?',
        result: 'refused_scope',
        answer:
          '아직 보지 않은 회차의 내용이라 알려 드릴 수 없어요. 지금 보신 회차까지의 이야기라면 물어봐 주세요.',
      },
      {
        minutesAgo: 61,
        question: '그럼 아쿠아가 연예계에 들어가려는 이유는?',
        result: 'answered',
        answer:
          '어머니 아이를 죽게 만든 사람을 찾으려는 거예요. 4화에서 아쿠아는 범인이 연예계 관계자라고 보고, 그쪽으로 다가가려 배우 일을 시작해요.',
        traceId: '9c036ad147be158cf269c037ad147be2',
        firstSentenceMs: 1700,
        durationMs: 5500,
        evidence: [
          {
            layer: 2,
            episode: 4,
            source: 'subtitle',
            sourceKey: 's1e4-0233',
          },
        ],
      },
      {
        minutesAgo: 57,
        question: '루비는 이걸 알아?',
        result: 'aborted',
        answer: null,
      },
    ],
  },
  {
    // 진행 중 턴(SPEC 케이스 12) — 결과도 답도 아직 없다.
    animeId: 22,
    owner: VISITOR_W,
    episodeCut: 5,
    turns: [
      {
        minutesAgo: 95,
        question: '가필은 왜 성역을 지키는 거야?',
        result: null,
        answer: null,
        evidence: [],
      },
    ],
  },
  {
    animeId: 71,
    owner: CHATBOT_MOCK_MEMBER_A,
    episodeCut: 2,
    turns: [
      {
        minutesAgo: 528,
        question: '츠가이랑 계약하면 뭐가 바뀌어?',
        result: 'answered',
        answer:
          '츠가이와 계약한 사람은 그 츠가이의 힘을 빌려 쓸 수 있어요. 2화까지는 유루와 아사가 계약한 두 츠가이만 나와요.',
      },
    ],
  },
  {
    animeId: 72,
    owner: MEMBER_C,
    episodeCut: 12,
    turns: [
      {
        minutesAgo: 1700,
        question: '스타 플래티나 시간 멈추는 거 언제 나와?',
        result: 'refused_scope',
        answer:
          '아직 보지 않은 회차의 내용이라 알려 드릴 수 없어요. 지금 보신 회차까지의 이야기라면 물어봐 주세요.',
      },
      {
        minutesAgo: 1699,
        question: '지금까지 나온 스탠드 정리해 줘',
        result: 'answered',
        answer:
          '12화까지 나온 스탠드는 스타 플래티나, 매지션즈 레드, 하이에로펀트 그린, 실버 채리엇 등이에요.',
        // 모양이 다른 근거 항목 — 화면은 JSON 한 줄로 보인다.
        evidence: [
          { layer: 1, episode: 12, blockType: 'character-list' },
          { kind: 'legacy-note', text: '예전 근거 모양' },
        ],
      },
    ],
  },
  {
    // 예전 턴(SPEC 케이스 11) — 3일보다 오래돼 응답 시간·추적 ID가 없다.
    animeId: 21,
    owner: CHATBOT_MOCK_MEMBER_B,
    episodeCut: 9,
    turns: [
      {
        minutesAgo: 7615,
        question: '로즈월 정체가 뭐야?',
        result: 'refused_budget',
        answer:
          '오늘 쓸 수 있는 질문을 모두 쓰셨어요. 내일 다시 물어봐 주세요.',
        tokens: {
          prompt: 0,
          cached: 0,
          completion: 0,
          reasoning: 0,
          embedding: 0,
        },
        evidence: [],
      },
    ],
  },
]

const FILLER_QUESTIONS: Record<number, string[]> = {
  21: ['렘은 왜 스바루를 의심해?', '베아트리스는 누구야?', '마녀 냄새가 뭐야?'],
  22: ['성역의 결계는 누가 만들었어?', '에키드나는 왜 차를 줘?'],
  63: ['미야코는 어떻게 쌍둥이를 키우게 됐어?', '카나는 어떤 배우야?'],
  70: ['자이로는 왜 레이스에 나왔어?', '조니는 왜 걸을 수 없어?'],
  71: ['좌우님은 어떤 츠가이야?', '유루는 왜 섬을 떠나?'],
  72: ['DIO는 왜 죠스타 가문을 노려?', '압둘은 어떤 스탠드를 써?'],
}
const FILLER_ANIME = [21, 63, 70, 72, 22, 71]
const FILLER_RESULTS: TurnResult[] = [
  'answered',
  'answered',
  'absent',
  'answered',
  'aborted',
  'answered',
  'refused_scope',
]
const CONVERSATION_SIZES = [3, 1, 2, 4, 2]
const BASES = ['view', 'progress', 'manual'] as const

/** 턴 120개를 채우는 뒤쪽 대화들 — 기준 10시간 전부터 58분 간격으로 거슬러 올라간다. */
function fillerConversations(count: number): ConversationSeed[] {
  const seeds: ConversationSeed[] = []
  let made = 0
  for (let index = 0; made < count; index += 1) {
    const size = Math.min(
      CONVERSATION_SIZES[index % CONVERSATION_SIZES.length],
      count - made,
    )
    const animeId = FILLER_ANIME[index % FILLER_ANIME.length]
    const questions = FILLER_QUESTIONS[animeId]
    seeds.push({
      animeId,
      owner: FILLER_OWNERS[index % FILLER_OWNERS.length],
      episodeCut: 3 + (index % 9),
      // 한 대화 안에서는 오래된 턴이 앞이다 — 첫 턴이 가장 멀다.
      turns: Array.from({ length: size }, (_, turnIndex) => {
        const order = made + size - 1 - turnIndex
        const result = FILLER_RESULTS[order % FILLER_RESULTS.length]
        return {
          minutesAgo: 600 + order * 58,
          question: questions[(order + turnIndex) % questions.length],
          result,
          answer:
            result === 'aborted'
              ? null
              : `${questions[(order + turnIndex) % questions.length].replace(/\?$/, '')} — 목 답 ${order + 1}`,
        }
      }),
    })
    made += size
  }
  return seeds
}

interface Fixtures {
  turns: ChatbotTurnDetail[]
  conversations: ChatbotConversationRow[]
}

const TOTAL_TURNS = 120
const NEWEST_TURN_ID = 9821
const MINUTE_MS = 60_000

function hex(value: number, width: number) {
  return (value >>> 0).toString(16).padStart(width, '0').slice(-width)
}

function costOf(tokens: ChatbotTurnDetail['tokens']) {
  return Math.floor(
    ((tokens.prompt - tokens.cached) * PRICE.input +
      tokens.cached * PRICE.cachedInput +
      (tokens.completion + tokens.reasoning) * PRICE.output +
      tokens.embedding * PRICE.embedding) /
      1_000_000,
  )
}

function fillerTokens(seed: number): ChatbotTurnDetail['tokens'] {
  const prompt = 4000 + ((seed * 397) % 3000)
  return {
    prompt,
    cached: (seed * 211) % 2000,
    completion: 150 + ((seed * 53) % 400),
    reasoning: (seed * 97) % 700,
    embedding: 40 + (seed % 20),
  }
}

function buildFixtures(nowMs: number): Fixtures {
  const baseMs = Math.floor(nowMs / MINUTE_MS) * MINUTE_MS
  const showcaseTurnCount = SHOWCASE.reduce(
    (sum, seed) => sum + seed.turns.length,
    0,
  )
  const seeds = [
    ...SHOWCASE,
    ...fillerConversations(TOTAL_TURNS - showcaseTurnCount),
  ]

  // 턴 id는 접수 순서다 — 시각순으로 늘어놓고 가장 최근 턴이 9821이 되게 번호를 매긴다(ARCH §4 불변식).
  const flat = seeds.flatMap((seed, conversationIndex) =>
    seed.turns.map((turn) => ({ seed, turn, conversationIndex })),
  )
  flat.sort((a, b) => b.turn.minutesAgo - a.turn.minutesAgo)

  const conversationIds = seeds.map(
    (_, index) =>
      `${hex(0x5e1a0000 + index * 7919, 8)}-${hex(index, 4)}-4a00-8000-${hex(index * 104729, 12)}`,
  )
  const turns: ChatbotTurnDetail[] = flat.map(
    ({ seed, turn, conversationIndex }, i) => {
      const turnId = NEWEST_TURN_ID - TOTAL_TURNS + 1 + i
      const createdAtMs = baseMs - turn.minutesAgo * MINUTE_MS
      const isLegacy = turn.minutesAgo > LEGACY_BEFORE_MINUTES
      const tokens = turn.tokens ?? fillerTokens(turnId)
      const isStreaming = turn.result === null
      return {
        turnId,
        createdAt: new Date(createdAtMs).toISOString(),
        animeId: seed.animeId,
        animeTitle: TITLE_OF.get(seed.animeId) ?? null,
        episodeCut: seed.episodeCut,
        question: turn.question,
        result: turn.result,
        owner: seed.owner,
        conversationId: conversationIds[conversationIndex],
        totalTokens:
          tokens.prompt +
          tokens.completion +
          tokens.reasoning +
          tokens.embedding,
        answer: turn.answer,
        evidence: turn.evidence ?? [
          {
            layer: 2,
            episode: seed.episodeCut,
            source: 'subtitle',
            sourceKey: `s1e${seed.episodeCut}-0${(turnId % 900) + 100}`,
          },
          ...(seed.animeId === 22
            ? [{ layer: 1, season: 2, episode: 3, blockType: 'relation-map' }]
            : []),
        ],
        episodeCutBasis: BASES[turnId % BASES.length],
        tokens,
        costUsdMicro: costOf(tokens),
        firstSentenceMs: isLegacy
          ? null
          : (turn.firstSentenceMs ?? 900 + ((turnId * 37) % 1500)),
        durationMs:
          isLegacy || isStreaming
            ? null
            : (turn.durationMs ?? 3000 + ((turnId * 131) % 5000)),
        traceId: isLegacy
          ? null
          : (turn.traceId ??
            `${hex(turnId * 2654435761, 8)}${hex(turnId * 40503, 8)}${hex(turnId * 69069, 8)}${hex(turnId * 1103515245, 8)}`),
        model: 'chatbot-default',
        promptVersion: 'v1.4.2',
      }
    },
  )

  const conversations = seeds.map((seed, index): ChatbotConversationRow => {
    const own = turns.filter(
      (turn) => turn.conversationId === conversationIds[index],
    )
    const first = own[0]
    const last = own[own.length - 1]
    return {
      conversationId: conversationIds[index],
      title: first.question,
      animeId: seed.animeId,
      animeTitle: TITLE_OF.get(seed.animeId) ?? null,
      createdAt: first.createdAt,
      lastTurnAt: last.createdAt,
      lastQuestion: last.question,
      turnCount: own.length,
      owner: seed.owner,
    }
  })

  return { turns, conversations }
}

let fixtures: Fixtures | null = null

function data() {
  fixtures ??= buildFixtures(Date.now())
  return fixtures
}

/** 지금 시계로 다시 만든다 — 시계를 고정한 테스트가 그 시계 기준의 턴을 받게. */
export function resetChatbotMocks() {
  fixtures = null
}

/** 턴 하나 — 화면 테스트가 기대값을 목에서 꺼낸다. */
export function chatbotMockTurn(turnId: number) {
  return data().turns.find((turn) => turn.turnId === turnId)
}

/** 그 턴이 든 대화와 대화의 턴들(시간순). */
export function chatbotMockConversationOf(turnId: number) {
  const turn = chatbotMockTurn(turnId)
  const conversation = data().conversations.find(
    (row) => row.conversationId === turn?.conversationId,
  )
  return (
    conversation && {
      ...conversation,
      turns: turnsOf(conversation.conversationId),
    }
  )
}

const PAGE_SIZE = 50
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

function problem(status: number, type: string, detail: string) {
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

interface ListQuery {
  animeId: number | null
  ownerId: string | null
  result: string | null
  fromMs: number | null
  toMs: number | null
  cursor: string | null
  size: number
}

type Parsed = { query: ListQuery } | { error: Response }

function parseListQuery(request: Request): Parsed {
  const params = new URL(request.url).searchParams
  const animeId = params.get('animeId')
  const ownerId = params.get('ownerId')
  const result = params.get('result')
  const from = params.get('from')
  const to = params.get('to')
  const size = params.get('size')
  const invalid = (detail: string) => ({
    error: problem(400, 'invalid-query', detail),
  })

  if (animeId !== null && !/^[1-9]\d*$/.test(animeId)) {
    return invalid('animeId must be a positive integer')
  }
  if (ownerId !== null && !UUID.test(ownerId)) {
    return invalid('ownerId must be a full UUID')
  }
  if (
    result !== null &&
    !(TURN_RESULTS as readonly string[]).includes(result)
  ) {
    return invalid('result is invalid')
  }
  const fromMs = from === null ? null : Date.parse(from)
  const toMs = to === null ? null : Date.parse(to)
  if (Number.isNaN(fromMs) || Number.isNaN(toMs)) {
    return invalid('from/to must be ISO-8601 with an offset')
  }
  if (fromMs !== null && toMs !== null && fromMs > toMs) {
    return invalid('from must not be after to')
  }
  const sizeValue = size === null ? PAGE_SIZE : Number(size)
  if (!Number.isInteger(sizeValue) || sizeValue < 1 || sizeValue > 50) {
    return invalid('size must be 1..50')
  }
  return {
    query: {
      animeId: animeId === null ? null : Number(animeId),
      ownerId,
      result,
      fromMs,
      toMs,
      cursor: params.get('cursor'),
      size: sizeValue,
    },
  }
}

/** 스위치 식별번호는 사용자 필터가 아니다 — 응답을 고르는 데만 쓰고 걸러 내지는 않는다. */
function ownerFilterOf(ownerId: string | null) {
  return ownerId === CHATBOT_MOCK_UNAVAILABLE_OWNER ||
    ownerId === CHATBOT_MOCK_NEXT_PAGE_FAIL_OWNER
    ? null
    : ownerId
}

/** 시나리오 스위치 응답 — 해당 없으면 `null`. */
function switchResponse(query: ListQuery) {
  if (query.ownerId === CHATBOT_MOCK_UNAVAILABLE_OWNER) {
    return problem(503, 'chatbot-unavailable', 'chatbot database unavailable')
  }
  if (
    query.ownerId === CHATBOT_MOCK_NEXT_PAGE_FAIL_OWNER &&
    query.cursor !== null
  ) {
    return HttpResponse.json(
      { timestamp: new Date().toISOString(), status: 500, error: 'Error' },
      { status: 500 },
    )
  }
  return null
}

function rowOf(turn: ChatbotTurnDetail): ChatbotTurnRow {
  return {
    turnId: turn.turnId,
    createdAt: turn.createdAt,
    animeId: turn.animeId,
    animeTitle: turn.animeTitle,
    episodeCut: turn.episodeCut,
    question: turn.question,
    result: turn.result,
    owner: turn.owner,
    conversationId: turn.conversationId,
    totalTokens: turn.totalTokens,
  }
}

function conversationCursorOf(conversation: ChatbotConversationRow) {
  return `${Date.parse(conversation.lastTurnAt) * 1000}_${conversation.conversationId}`
}

/** 대화의 턴 — 시간순(id 오름차순). */
function turnsOf(conversationId: string) {
  return data()
    .turns.filter((turn) => turn.conversationId === conversationId)
    .sort((a, b) => a.turnId - b.turnId)
}

export const chatbotHandlers: RequestHandler[] = [
  http.get('*/v1/chatbot/turns', ({ request }) => {
    const parsed = parseListQuery(request)
    if ('error' in parsed) return parsed.error
    const { query } = parsed
    const switched = switchResponse(query)
    if (switched) return switched
    if (query.cursor !== null && !/^[1-9]\d*$/.test(query.cursor)) {
      return problem(400, 'invalid-query', 'cursor is invalid')
    }

    const ownerId = ownerFilterOf(query.ownerId)
    const matched = data()
      .turns.filter(
        (turn) =>
          (query.animeId === null || turn.animeId === query.animeId) &&
          (ownerId === null || turn.owner.id === ownerId) &&
          (query.result === null || turn.result === query.result) &&
          (query.fromMs === null ||
            Date.parse(turn.createdAt) >= query.fromMs) &&
          (query.toMs === null || Date.parse(turn.createdAt) < query.toMs) &&
          (query.cursor === null || turn.turnId < Number(query.cursor)),
      )
      .sort((a, b) => b.turnId - a.turnId)

    const page = matched.slice(0, query.size)
    return HttpResponse.json({
      items: page.map(rowOf),
      nextCursor:
        matched.length > query.size
          ? String(page[page.length - 1].turnId)
          : null,
    })
  }),

  http.get('*/v1/chatbot/turns/:turnId', ({ params }) => {
    const turn = chatbotMockTurn(Number(params.turnId))
    if (!turn) return problem(404, 'not-found', 'turn not found')
    return HttpResponse.json(turn)
  }),

  http.get('*/v1/chatbot/conversations', ({ request }) => {
    const parsed = parseListQuery(request)
    if ('error' in parsed) return parsed.error
    const { query } = parsed
    const switched = switchResponse(query)
    if (switched) return switched

    const ownerId = ownerFilterOf(query.ownerId)
    const ordered = data()
      .conversations.filter(
        (conversation) =>
          (query.animeId === null || conversation.animeId === query.animeId) &&
          (ownerId === null || conversation.owner.id === ownerId) &&
          // 대화가 이어진 시간이 기간과 겹치면 보인다(ARCH §6 D-3 · PRD US-3-3).
          (query.toMs === null ||
            Date.parse(conversation.createdAt) <= query.toMs) &&
          (query.fromMs === null ||
            Date.parse(conversation.lastTurnAt) >= query.fromMs),
      )
      .sort(
        (a, b) =>
          Date.parse(b.lastTurnAt) - Date.parse(a.lastTurnAt) ||
          b.conversationId.localeCompare(a.conversationId),
      )

    const start =
      query.cursor === null
        ? 0
        : ordered.findIndex(
            (conversation) =>
              conversationCursorOf(conversation) === query.cursor,
          ) + 1
    if (start === 0 && query.cursor !== null) {
      return problem(400, 'invalid-query', 'cursor is invalid')
    }
    const page = ordered.slice(start, start + query.size)
    return HttpResponse.json({
      items: page,
      nextCursor:
        ordered.length > start + query.size
          ? conversationCursorOf(page[page.length - 1])
          : null,
    })
  }),

  http.get('*/v1/chatbot/conversations/:conversationId', ({ params }) => {
    const conversation = data().conversations.find(
      (row) => row.conversationId === params.conversationId,
    )
    if (!conversation) {
      return problem(404, 'not-found', 'conversation not found')
    }
    const turns = turnsOf(conversation.conversationId)
    return HttpResponse.json({
      ...conversation,
      totalTokens: turns.reduce((sum, turn) => sum + turn.totalTokens, 0),
      costUsdMicro: turns.reduce((sum, turn) => sum + turn.costUsdMicro, 0),
      turns: turns.map((turn) => ({ ...rowOf(turn), answer: turn.answer })),
    })
  }),
]
