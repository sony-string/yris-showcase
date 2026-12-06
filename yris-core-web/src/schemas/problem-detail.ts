import { z } from 'zod'
import { policySlugSchema } from '@/schemas/policies'

/**
 * 오류 봉투 — 전 엔드포인트 공통이라 어느 `api/` 짝에도 속하지 않는다. 소비처는 `lib/api-client.ts`.
 *
 * FE 분기는 **`type` 슬러그만** 본다(§3.4) — `detail` 메시지는 화면에 표시하지 않는다.
 * 표시 문구는 §9의 i18n 값이고, 서버 메시지를 그대로 띄우면 표시 언어를 못 따라간다.
 */

/** 오류 응답의 미달 정책 하나 — 필드명이 요청 본문(`{policySlug, version}`)과 **다르다**(§3.6). */
export const pendingPolicySchema = z.strictObject({
  slug: policySlugSchema,
  latestVersion: z.number().int().positive(),
})

export type PendingPolicy = z.infer<typeof pendingPolicySchema>

/**
 * RFC 9457 ProblemDetail — `type`은 URI가 아니라 카탈로그 슬러그 문자열이다(ARCH §5).
 *
 * **여기만 strict가 아니다.** 오류 봉투는 확장 멤버를 갖도록 설계된 형식이고(`pendingPolicies`가
 * 그 확장이다) 서버는 RFC 표준 멤버 `instance`도 항상 싣는다. 봉투에 strict를 걸면 확장이 하나
 * 늘 때마다 파싱이 깨지고, 그러면 **원래 오류의 `type`을 잃어 §3.4 분기가 전부 '일시 오류'로
 * 뭉개진다** — 2026-07-22 실서버 통합에서 실제로 관측한 실패다(`instance` 누락).
 * 계약 드리프트를 잡는 strict는 성공 응답 쪽에 건다(NFR-2).
 */
export const problemDetailSchema = z.object({
  type: z.string(),
  title: z.string().optional(),
  status: z.number().int(),
  detail: z.string().optional(),
  instance: z.string().optional(),
  pendingPolicies: z.array(pendingPolicySchema).optional(),
  /** 회차 추론 한도 소진 429의 충전 시각 확장 필드(SPEC-FDH-112-web §3.2 · ARCH-FDH-112 §5). */
  resetsAt: z.iso.datetime().optional(),
  /** 같이보기 비번방 시도 초과(429)가 싣는 재시도까지 남은 밀리초. 스키마에 없으면 파싱 뒤 사라진다. */
  retryAfterMs: z.number().int().nonnegative().optional(),
  /** 가이드 챗봇 예산 소진(429 `quota-exhausted`)이 싣는 쿼터 만료 시각(ISO-8601 UTC). */
  resetAt: z.string().optional(),
  /**
   * 닉네임 변경 쿨다운(429 `nickname-change-cooldown`)이 싣는, 다시 바꿀 수 있는 시각(ISO-8601 UTC).
   *
   * 형식이 깨진 값은 **버리고 봉투는 살린다**(`.catch`). 이 필드 하나 때문에 파싱이 실패하면
   * `type`까지 잃어 닉네임 칸 안내가 '일시 오류'로 뭉개진다 — 위에 적은 strict 사고와 같은 꼴이다.
   * 시각이 없으면 화면은 시각 없는 문구로 안내한다.
   */
  nextChangeAt: z.iso.datetime().optional().catch(undefined),
  /**
   * 닉네임 거절 시도 한도(429 `nickname-attempts-exceeded`)가 싣는, 다시 시도할 수 있는 시각
   * (ISO-8601 UTC, 초 단위 `Z`). 깨진 값을 버리고 봉투를 살리는 이유는 `nextChangeAt`과 같다.
   * 오프셋이 붙은 값도 깨진 값으로 본다 — 서버는 `Z`로만 보낸다.
   */
  nextAttemptAt: z.iso.datetime().optional().catch(undefined),
})

export type ProblemDetail = z.infer<typeof problemDetailSchema>

/** 오류 카탈로그 슬러그(§3.4) — 문자열 리터럴을 코드 여기저기 흩지 않기 위한 단일 정의. */
export const ERROR_TYPES = {
  invalidRequest: 'invalid-request',
  unauthenticated: 'unauthenticated',
  onboardingTicketInvalid: 'onboarding-ticket-invalid',
  refreshRejected: 'refresh-rejected',
  /** 400 — 비회원 쿠키가 없는데 「만 14세 이상이에요」 확인 없이 비회원 토큰을 달라고 했다. */
  ageConfirmationRequired: 'age-confirmation-required',
  /** 403 — 같이보기 회원 전용(방 만들기·차단)을 비회원 토큰으로 불렀다. */
  memberRequired: 'member-required',
  reconsentRequired: 'reconsent-required',
  policyNotFound: 'policy-not-found',
  alreadyRegistered: 'already-registered',
  consentIncomplete: 'consent-incomplete',
  /** 422 — 만 14세 미만. 화면이 먼저 막지만 서버 판정이 최종이다(ARCH §6 D-2 · §3.4). */
  underage: 'underage',
  /**
   * 422 — 닉네임 금칙어. 어떤 낱말에 걸렸는지는 응답에 없다(FR-15 · §3.4). AI 검사에 걸린 이름도
   * 이 슬러그로 온다 — 화면은 둘을 가르지 않는다.
   */
  nicknameRejected: 'nickname-rejected',
  /** 429 — 닉네임을 바꾼 지 12시간이 안 됐다. 다시 바꿀 수 있는 시각을 `nextChangeAt`에 싣는다. */
  nicknameChangeCooldown: 'nickname-change-cooldown',
  /**
   * 429 — 닉네임 저장이 짧은 시간에 여러 번 거절됐다. 다시 시도할 수 있는 시각을 `nextAttemptAt`에
   * 싣는다. 같이보기의 `join-attempts-exceeded`와 다른 슬러그다.
   */
  nicknameAttemptsExceeded: 'nickname-attempts-exceeded',
  /** 503 — 서버가 닉네임 AI 검사를 하지 못해 저장을 막았다. 잠시 뒤 다시 보내면 될 수 있다. */
  nicknameCheckUnavailable: 'nickname-check-unavailable',
  inquiryCategoryNotFound: 'inquiry-category-not-found',
  rateLimited: 'rate-limited',
  // 같이보기 방 도메인 — 방 조회·입장·생성의 거절. 화면은 이 슬러그만 보고 갈래를 고른다.
  roomNotFound: 'room-not-found',
  roomEnded: 'room-ended',
  kicked: 'kicked',
  joinConditionFailed: 'join-condition-failed',
  /** 429 — 비번방 코드를 짧은 시간에 너무 많이 틀렸다. core의 `rate-limited`와 다른 슬러그다. */
  joinAttemptsExceeded: 'join-attempts-exceeded',
  episodeRangeInvalid: 'episode-range-invalid',
  animeNotSupported: 'anime-not-supported',
  roomTitleRejected: 'room-title-rejected',
  hostRoomLimitReached: 'host-room-limit-reached',
  roomCreationInProgress: 'room-creation-in-progress',
  /** 404 — 같이보기 작품 목록에 없는(지원 목록에서 빠진) 작품의 상세. */
  cowatchTitleNotFound: 'cowatch-title-not-found',
  /** 409 — 차단 목록이 상한(300명)인데 목록에 없는 사람을 차단했다. */
  blockListFull: 'chat-block-list-full',
  // 같이보기 편성표 — 편성하기의 거절. 작품·회차 오류는 방 만들기 슬러그(`anime-not-supported`·
  // `episode-range-invalid`)를 같이 쓴다.
  /** 403 — 시스템 계정(봇) 토큰으로 편성하려 했다. */
  systemAccountForbidden: 'system-account-forbidden',
  /** 409 — 다른 편성과 1초라도 겹친다(끝 시각과 다음 시작 시각이 같으면 겹침 아님). */
  slotOverlap: 'slot-overlap',
  /** 409 — 이번 주(시작 시각의 주)에 이미 1개를 넣었다. */
  slotLimit: 'slot-limit',
  /** 422 — 시작 시각이 KST 30분 단위가 아니거나, 지났거나, 5분 안이거나, 이번 주 밖이다. */
  slotStartInvalid: 'slot-start-invalid',
  // 편성 취소(계약 v2)의 거절 — 401·시스템 계정 403은 편성하기와 같다.
  /** 404 — 그런 편성이 없거나 이미 취소됐다. */
  scheduleSlotNotFound: 'schedule-slot-not-found',
  /** 403 — 남의 편성이거나 운영 편성이다. */
  slotNotOwner: 'slot-not-owner',
  /** 409 — 이미 방이 이어졌거나(끝난 방 포함) 시작 1시간 안이다. */
  slotCancelClosed: 'slot-cancel-closed',
  // 가이드 챗봇(ARCH-FDH-12 §5.1) — 패널이 갈래를 고르는 슬러그만 둔다.
  conversationNotFound: 'conversation-not-found',
  conversationBusy: 'conversation-busy',
  quotaExhausted: 'quota-exhausted',
  serverBusy: 'server-busy',
  /** 429 — 비로그인 한도를 다 썼다(SPEC-FDH-12-visitor). */
  visitorLimitReached: 'visitor-limit-reached',
  /** 400 — AT도 방문자 번호도 없다. 401이 아니라 토큰 갱신을 돌리지 않는다. */
  visitorUnidentified: 'visitor-unidentified',
} as const
