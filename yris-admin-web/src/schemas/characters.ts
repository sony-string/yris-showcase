import { z } from 'zod'

/**
 * 등장인물 탭의 조회·쓰기 스키마 (계약 정본은 SPEC-FDH-355-identity-api §3.1~§3.3 · 나누기는
 * SPEC-FDH-355-split §3.3).
 *
 * 짝 종류·이름 분류·명령 종류·묶은 쪽·소화 실패처럼 **계약이 값을 늘릴 수 있는 자리는 `z.string()`으로
 * 받는다** — 모르는 값이 와도 목록이 죽지 않고 받은 글자를 그린다. 요청 쪽은 화면이 보내는 값이라
 * 타입으로 좁힌다.
 */

const countSchema = z.number().int().nonnegative()
/** 회차 — 이름·초상이 드러나기 시작하는 회차다. */
const episodeSchema = z.number().int().nonnegative()

/** 무리 구성원의 이름 하나. `maskOf`가 있으면 그 이름은 그 본명을 숨기는 가면이다. */
const characterNameSchema = z.object({
  surface: z.string(),
  revealEpisode: episodeSchema.nullable(),
  isRealName: z.boolean(),
  maskOf: z.string().nullable(),
})

/** 무리 구성원 — 대표가 맨 앞이다. 대표인지는 `rootEntityId`와 같은가로 가른다. */
const characterMemberSchema = z.object({
  entityId: z.string().min(1),
  names: z.array(characterNameSchema),
  displayKo: z.string().nullable(),
  /** 묶은 쪽 — `admin`이면 어드민, 그 밖의 값은 정합이다. 대표는 null이다. */
  mergeOrigin: z.string().nullable(),
  mergeLocked: z.boolean(),
  factCount: countSchema,
  /** 나누기 규칙 — 이 엔티티의 이름이 `fromEpisode`화부터 `intoEntityId`(새 인물)로 간다. 없으면 null이다. */
  split: z
    .object({ fromEpisode: episodeSchema, intoEntityId: z.string().min(1) })
    .nullable(),
})

/**
 * 반영 대기 결정 — 소화도 취소도 안 된 등장인물 결정 명령 한 건.
 *
 * 엔티티 대상이면 `targetEntityId`, 초상 대상이면 `castId`가 선다. `correction`의 키는 유형마다
 * 다르다(`into` · `cast_id` · `reveal_from` · `hidden` · `from_episode`).
 */
export const pendingDecisionSchema = z.object({
  commandId: z.string().min(1),
  commandType: z.string().min(1),
  targetEntityId: z.string().nullable(),
  castId: z.string().nullable(),
  correction: z.record(z.string(), z.unknown()).nullable(),
  reason: z.string().nullable(),
  actorName: z.string(),
  createdAt: z.string().min(1),
  /** 마지막 소화 거절 종류 — 실패가 없으면 null이다. */
  lastDigestFailure: z.string().nullable(),
})

/** 인물 한 행 = 대표 엔티티 하나와 그 무리. 신호·짝·후보·초상은 대표의 값이다. */
export const characterRowSchema = z.object({
  rootEntityId: z.string().min(1),
  confident: z.boolean(),
  nameClass: z.string().nullable(),
  displayKo: z.string().nullable(),
  factCount: countSchema,
  members: z.array(characterMemberSchema),
  /** 사람이 정한 출연 목록 짝 — AniList id이거나 `none`(해당 없음)이다. */
  castDesignation: z.string().nullable(),
  /** 지금 짝 — 종류는 `real` · `alias` · `admin`. */
  castMatch: z.object({ castId: z.string(), kind: z.string() }).nullable(),
  castCandidates: z.array(z.string()),
  signals: z.object({
    castUnmatched: z.boolean(),
    castDropped: z.boolean(),
    portraitGap: z.boolean(),
    suspicionReasons: z.array(z.string()),
  }),
  /**
   * 붙은 초상 — `revealEpisode`는 마지막 반영 실행이 계산한 회차, `overridden`은 사람 값이 있는가다.
   * `url`은 출연 행이 없거나 서버가 주소를 못 만들면 null이다 — 그 한 행 때문에 목록이 죽지 않게 받는다.
   */
  portrait: z
    .object({
      castId: z.string(),
      url: z.string().nullable(),
      revealEpisode: episodeSchema.nullable(),
      overridden: z.boolean(),
      hidden: z.boolean(),
    })
    .nullable(),
  pending: z.array(pendingDecisionSchema),
  /** 이 무리에 나누기로 생긴 새 인물이 있으면 그 출처 — 나눈 엔티티와 기준 회차. 없으면 null이다. */
  splitSource: z
    .object({ entityId: z.string().min(1), fromEpisode: episodeSchema })
    .nullable(),
})

/**
 * 출연 목록 한 행. `castId`가 숫자가 아닌 행(`r0` — AniList id 결측)도 실려 온다. `revealFrom`·`hidden`은
 * 사람이 정한 초상 공개 값이고, `pending`은 이 AniList id를 대상으로 한 초상 결정이다.
 */
export const castRowSchema = z.object({
  castId: z.string().min(1),
  nameFull: z.string(),
  nameNative: z.string().nullable(),
  role: z.string().nullable(),
  altNames: z.array(z.string()),
  altSpoilerNames: z.array(z.string()),
  portraitUrl: z.string().nullable(),
  portraitEnabled: z.boolean(),
  identitySuspect: z.boolean(),
  revealFrom: episodeSchema.nullable(),
  hidden: z.boolean(),
  pending: z.array(pendingDecisionSchema),
})

/** 인물 목록 — 서버가 무리 사실 수 내림차순으로 정렬해 내린 순서 그대로 그린다. */
export const characterListSchema = z.object({
  castAvailable: z.boolean(),
  /** 신호 기준 시각 — 반영 실행 전인 작품은 null이고 신호는 전부 거짓이다. */
  observedAt: z.string().nullable(),
  characters: z.array(characterRowSchema),
  cast: z.array(castRowSchema),
})

export const decisionCreatedSchema = z.object({
  commandId: z.string().min(1),
})

/**
 * 결정 적재 요청 — 유형마다 필수 필드가 다르고 표에 없는 필드는 서버가 거부한다(identity-api §3.2 표 ·
 * split §3.3의 나누기 두 행). 사유는 보낼 때 붙인다.
 */
export type CharacterDecision =
  | { commandType: 'entity_merge'; entityId: string; into: string }
  | { commandType: 'entity_unmerge'; entityId: string }
  | { commandType: 'cast_designate'; entityId: string; castId: string }
  | { commandType: 'cast_designate_clear'; entityId: string }
  | { commandType: 'portrait_reveal'; castId: string; revealFrom: number }
  | { commandType: 'portrait_reveal'; castId: string; hidden: true }
  | { commandType: 'portrait_reveal_clear'; castId: string }
  | { commandType: 'entity_split'; entityId: string; fromEpisode: number }
  | { commandType: 'entity_split_clear'; entityId: string }

export type PendingDecision = z.infer<typeof pendingDecisionSchema>
export type CharacterRow = z.infer<typeof characterRowSchema>
export type CharacterMember = CharacterRow['members'][number]
export type CastRow = z.infer<typeof castRowSchema>
export type CharacterList = z.infer<typeof characterListSchema>
