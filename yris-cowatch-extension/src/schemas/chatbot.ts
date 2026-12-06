import { z } from 'zod'

/**
 * 가이드 챗봇 응답·스트림 스키마 — 짝: `lib/chatbot/api.ts` (ARCH-FDH-12 §5.1 · SPEC-FDH-12-chatbot-api §3.3).
 *
 * core-web `schemas/chat.ts`를 옮긴 것이다(ARCH-ext-chatbot LD-2). 그 아래에 챗봇 화면이 함께 쓰는
 * 회차 목록(`schemas/episodes.ts`) · 진행도 · 오류 봉투(`schemas/problem-detail.ts`)의 쓰는 만큼과,
 * 익스텐션만 쓰는 판정 입력(방 스냅샷 · 같이보기 작품 조회)을 둔다.
 *
 * `z.object`(비엄격)다 — 챗봇 서버가 필드를 더해도 패널이 깨지지 않아야 하고, 화면이 쓰는 필드만
 * 검증한다. id 형식: `conversationId`는 UUID 문자열, `turnId`는 정수다.
 */

export const chatEpisodeRefSchema = z.object({
  season: z.number().int().positive(),
  episode: z.number().int().positive(),
})

export type ChatEpisodeRef = z.infer<typeof chatEpisodeRefSchema>

/**
 * 근거 항목 — 화면은 층 · 회차 · 블록만 본다(SD-10: 칩은 지금 보는 회차의 층 1뿐).
 *
 * 회차와 블록이 null일 수 있다 — 서버가 회차 축에서 못 찾은 통산 번호나 블록을 못 가린 조각을 그대로
 * 싣는다. 그런 항목은 칩이 되지 않을 뿐 응답 전체를 오류로 만들 일이 아니다.
 */
export const chatEvidenceItemSchema = z.object({
  layer: z.number().int(),
  season: z.number().int().nullish(),
  episode: z.number().int().nullish(),
  blockType: z.string().nullish(),
})

export type ChatEvidenceItem = z.infer<typeof chatEvidenceItemSchema>

/** 남은 비율과 쿼터 만료 시각 — 쿼터가 없으면 `1` · `null`이다. 달러 값은 오지 않는다(SD-4). */
export const chatUsageSchema = z.object({
  remainingRatio: z.number(),
  resetAt: z.string().nullable(),
})

export type ChatUsage = z.infer<typeof chatUsageSchema>

/**
 * 비로그인(방문자) 사용량 — 입력 가능 여부 하나다(남은 횟수 · 시각 없음). 게이지도 `answerBasis` 갱신도
 * 없다. 확장에서는 비회원이 방문자로 묻는다 — 비회원 토큰 없이 방문자 번호로 판정받는다.
 */
export const chatVisitorUsageSchema = z.object({ canAsk: z.boolean() })

export type ChatVisitorUsage = z.infer<typeof chatVisitorUsageSchema>

export const chatConversationSchema = z.object({
  conversationId: z.string().min(1),
  animeId: z.number().int().positive(),
  title: z.string(),
  /** 그 대화의 답변 기준 회차 — 턴이 없으면 null이다. */
  answerBasis: chatEpisodeRefSchema.nullable(),
  /** 형식을 여기서 검증한다 — 파싱되지 않는 값이 목록 줄의 시각 표시까지 가면 렌더가 던진다. */
  lastTurnAt: z.iso.datetime({ offset: true }),
})

export type ChatConversation = z.infer<typeof chatConversationSchema>

/** 대화 목록 — 최근순. 커서는 마지막 `conversationId` 그대로다. */
export const chatConversationListSchema = z.object({
  conversations: z.array(chatConversationSchema),
  nextCursor: z.string().nullable(),
  /** 방문자 요청에만 온다 — 대화가 없는 첫 방문에도 입력 가능 여부를 안다. */
  usage: chatVisitorUsageSchema.optional(),
})

export type ChatConversationList = z.infer<typeof chatConversationListSchema>

export const chatTurnSchema = z.object({
  turnId: z.number().int(),
  question: z.string(),
  /** 턴이 끝날 때 한 번 쓰인다 — 진행 중이면 빈 문자열, `aborted`면 내보낸 문장까지다. */
  answer: z.string(),
  evidence: z.array(chatEvidenceItemSchema),
  /** answered · absent · refused_scope · refused_budget · aborted — 진행 중이면 null. 열거를 닫지 않는다. */
  result: z.string().nullable(),
  /** streaming · done · aborted. `streaming`은 마지막 1개뿐이다. */
  status: z.string(),
  /** 그 턴의 실효 기준 — 기준이 오른 대화를 다시 열어도 턴마다 그때의 기준을 그린다. */
  answerBasis: chatEpisodeRefSchema.nullable(),
  createdAt: z.string(),
})

export type ChatTurn = z.infer<typeof chatTurnSchema>

/** 대화 로딩 — 턴은 오래된 → 최신 순이고, 커서는 응답 중 가장 오래된 `turnId`다. */
export const chatConversationPageSchema = z.object({
  conversation: chatConversationSchema,
  turns: z.array(chatTurnSchema),
  nextCursor: z.number().int().nullable(),
  /** 회원은 남은 비율 · 만료 시각, 방문자는 `{canAsk}`다. */
  usage: z.union([chatUsageSchema, chatVisitorUsageSchema]),
})

export type ChatConversationPage = z.infer<typeof chatConversationPageSchema>

/**
 * 스트림 이벤트(NDJSON 한 줄) — `event` 값으로 가른다. `start` · `progress`를 뺀 모든 이벤트에 `seq`가
 * 붙는다.
 *
 * `progress`는 보낼 이벤트가 없는 동안 서버가 끼워 넣는 진행 신호다 — `state`가 `queued`면 순서를
 * 기다리는 중이다(ARCH-FDH-12 LD-11 · LD-24).
 * `usage`는 실패한 턴에도 오고(차감 뒤 1회), 그때 `answerBasis`는 접수 때의 실효 기준이다.
 * 방문자 턴의 `usage`는 `canAsk` 하나만 싣는다 — 한 이벤트에 두 모양이 있어 칸을 모두 선택으로 받고,
 * `canAsk`가 있으면 방문자 것으로 읽는다(`applyEvent`).
 */
export const chatStreamEventSchema = z.discriminatedUnion('event', [
  z.object({
    event: z.literal('start'),
    conversationId: z.string().min(1),
    turnId: z.number().int(),
  }),
  z.object({
    event: z.literal('progress'),
    // 값이 늘어도 줄을 버리지 않게 문자열로 받는다 — 아는 값은 `queued` · `running`이다.
    state: z.string(),
  }),
  z.object({
    event: z.literal('delta'),
    seq: z.number().int(),
    text: z.string(),
  }),
  z.object({
    event: z.literal('evidence'),
    seq: z.number().int(),
    items: z.array(chatEvidenceItemSchema),
  }),
  z.object({
    event: z.literal('usage'),
    seq: z.number().int(),
    remainingRatio: z.number().optional(),
    resetAt: z.string().nullish(),
    answerBasis: chatEpisodeRefSchema.nullish(),
    canAsk: z.boolean().optional(),
  }),
  z.object({
    event: z.literal('done'),
    seq: z.number().int(),
    result: z.string(),
  }),
  z.object({
    event: z.literal('error'),
    seq: z.number().int(),
    type: z.string(),
  }),
])

export type ChatStreamEvent = z.infer<typeof chatStreamEventSchema>

const KNOWN_EVENTS: ReadonlySet<unknown> = new Set(
  chatStreamEventSchema.options.map((option) => option.shape.event.value),
)

/**
 * 스트림 한 줄을 이벤트로 읽는다. 버릴 줄이면 null이다.
 *
 * - 모르는 `event` → 조용히 버린다(서버가 이벤트를 더해도 패널이 멈추지 않는다).
 * - 아는 `event`인데 모양이 다름 → 버리고 `onMismatch`로 알린다(관측 이벤트 — SPEC §8).
 */
export function parseChatStreamEvent(
  line: unknown,
  onMismatch?: () => void,
): ChatStreamEvent | null {
  const parsed = chatStreamEventSchema.safeParse(line)
  if (parsed.success) return parsed.data
  const name =
    typeof line === 'object' && line !== null && 'event' in line
      ? line.event
      : undefined
  if (name === undefined || KNOWN_EVENTS.has(name)) onMismatch?.()
  return null
}

// ── 회차 목록 · 진행도 · 오류 봉투(core-web에서 쓰는 만큼만 옮김) ──

/**
 * 회차 목록 응답(core-api `GET /v1/anime/{animeId}/episodes` — core-web `schemas/episodes.ts`).
 * 노출된 시즌 · 회차만 온다. 챗봇 화면은 번호만 쓰고, 판정(`lib/chatbot/watching.ts`)이 `episodeId`와
 * `publishedCeiling`을 쓴다.
 */
export const episodeListSchema = z.object({
  /**
   * 게시 상한 — 가이드가 게시된 마지막 회차다. 목록에는 그 뒤 회차(웹에서 「준비 중」)도 실려 온다.
   * null이면 게시된 가이드가 없거나 서버가 상한을 읽지 못한 것이고, 옛 응답에는 필드가 없다.
   */
  publishedCeiling: z
    .object({
      seasonNumber: z.number().int().positive(),
      episodeNumber: z.number().int().positive(),
    })
    .nullish(),
  seasons: z.array(
    z.object({
      seasonNumber: z.number().int().positive(),
      episodes: z.array(
        z.object({
          episodeNumber: z.number().int().positive(),
          title: z.string().nullable(),
          /** 가이드 회차 ID — 옛 core-api 응답에는 없다(그때는 판정이 회차를 찾지 못해 탭이 잠긴다). */
          episodeId: z.number().int().optional(),
          /**
           * 사용자에게 적는 회차 번호(ARCH-FDH-371 §5) — 시즌이 0화부터면 0이다. 문구에만 쓰고 값 · 비교는
           * `episodeNumber`다. 옛 응답에는 없다(그때는 `episodeNumber`로 적는다).
           */
          displayEpisodeNumber: z.number().int().nonnegative().optional(),
        }),
      ),
    }),
  ),
})

export type EpisodeList = z.infer<typeof episodeListSchema>

/** 읽음 이력(`GET /v1/users/me/reading-history`)에서 「내가 본 곳까지」가 읽는 칸만. */
export const readingHistorySchema = z.object({
  items: z.array(
    z.object({
      animeId: z.number().int().positive(),
      progress: chatEpisodeRefSchema.nullable(),
    }),
  ),
})

/** 오류 봉투에서 챗봇 화면이 보는 칸 — `resetAt`은 429 `quota-exhausted`가 싣는 쿼터 만료 시각이다. */
export const chatProblemSchema = z.object({
  type: z.string(),
  resetAt: z.string().nullish(),
})

export type ChatProblem = z.infer<typeof chatProblemSchema>

/** 챗봇 화면이 갈래를 고르는 오류 슬러그(ARCH-FDH-12 §5.1). */
export const ERROR_TYPES = {
  conversationNotFound: 'conversation-not-found',
  conversationBusy: 'conversation-busy',
  quotaExhausted: 'quota-exhausted',
  serverBusy: 'server-busy',
  /** 429 — 비로그인 한도를 다 썼다. */
  visitorLimitReached: 'visitor-limit-reached',
  /** 400 — AT도 방문자 번호도 없다. 401이 아니라 토큰 갱신을 돌리지 않는다. */
  visitorUnidentified: 'visitor-unidentified',
} as const

// ── 지금 보는 가이드 회차 판정의 입력(ARCH-ext-chatbot §5.2) ──

/**
 * 같이보기 작품 조회(계약 6-1 `GET /v1/cowatch/titles/{cowatchTitleId}`)에서 판정이 쓰는 칸.
 * `episodeId`는 운영자가 이은 가이드 회차 ID이고 잇지 않았으면 null이다. 싱크 엔진의 같은 조회
 * 스키마(`sync/engine/schemas.ts`)와 따로 둔다 — 챗봇 코드는 싱크 코드를 부르지 않는다.
 */
export const cowatchTitleEpisodesSchema = z.looseObject({
  seasons: z.array(
    z.looseObject({
      number: z.number().int(),
      episodes: z.array(
        z.looseObject({
          cowatchEpisodeId: z.number().int(),
          number: z.number().int(),
          episodeId: z.number().int().nullish(),
        }),
      ),
    }),
  ),
})

export type CowatchTitleEpisodes = z.infer<typeof cowatchTitleEpisodesSchema>

/** 방 스냅샷(계약 4-1)에서 판정과 챗봇 화면이 읽는 칸 — 작품과, 싱크 화면 모델이 오기 전의 방 회차. */
export const chatbotRoomSnapshotSchema = z.looseObject({
  anime: z.looseObject({
    cowatchTitleId: z.number().int(),
    animeId: z.number().int().positive().nullable(),
    title: z.looseObject({
      ko: z.string().nullish(),
      en: z.string().nullish(),
    }),
  }),
  sync: z
    .looseObject({
      episode: z.looseObject({ cowatchEpisodeId: z.number().int() }),
    })
    .nullish(),
})
