import { z } from 'zod'

/** 원천 사실 명령이 가리키는 사실 — 원천 사실 명령에만 있다. 범위·동작은 계약이 늘릴 수 있는 값이다. */
const commandSourceFactSchema = z.object({
  blockType: z.string(),
  foldKey: z.string(),
  episodeOrdinal: z.number().int().nullable(),
  factPath: z.string().nullable(),
  itemDigest: z.string().nullable(),
  action: z.string(),
  scope: z.string(),
})

/** 소화 실패 기록 — 잡이 이 명령을 소화하다 거절한 마지막 사유. 사유 이름은 열린 어휘다. */
const commandDigestFailureSchema = z.object({
  kind: z.string(),
  failedAt: z.string().nullable(),
})

/**
 * 대기 명령 행의 보조 필드 — 작품 개요와 블록 뷰의 명령 목록이 같은 표면이라 한 벌을 같이 쓴다.
 * 서버가 아직 싣지 않는 응답도 그려지게 셋 다 null 기본값을 둔다.
 */
export const commandRowExtraFields = {
  actorName: z.string().nullable().default(null),
  sourceFact: commandSourceFactSchema.nullable().default(null),
  digestFailure: commandDigestFailureSchema.nullable().default(null),
}

/**
 * 적재됐으나 아직 잡이 소화하지 않은 검수 명령 한 건.
 *
 * `commandType`을 닫힌 열거로 받지 않는 이유는 결손 사유와 같다 — 계약에 명령 종류가 하나
 * 더해지면 목록 전체가 무너진다. 화면은 아는 종류만 이름으로 바꾸고 나머지는 원문을 보인다.
 */
export const pendingCommandSchema = z.object({
  commandId: z.string().min(1),
  commandType: z.string().min(1),
  /** 서버가 조립한 대상 라벨. 화면이 이름 사전을 따로 읽지 않는다. */
  targetLabel: z.string(),
  createdAt: z.string().min(1),
  ...commandRowExtraFields,
})

/**
 * 명령 목록 응답. `hasActiveJob`은 개요 탭의 원클릭 트리거가 쓰는 값이라 발주 폼은 읽지
 * 않는다 — 이 화면의 잠금 판정은 자기 선택 목록의 행 값이다.
 */
export const pendingCommandListSchema = z.object({
  items: z.array(pendingCommandSchema),
  hasActiveJob: z.boolean(),
})

export type PendingCommand = z.infer<typeof pendingCommandSchema>
export type CommandSourceFact = z.infer<typeof commandSourceFactSchema>
export type CommandDigestFailure = z.infer<typeof commandDigestFailureSchema>
export type PendingCommandList = z.infer<typeof pendingCommandListSchema>
