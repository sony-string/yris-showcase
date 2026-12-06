import { z } from 'zod'

/**
 * 원천 사실 목록 조회·쓰기의 스키마.
 *
 * 종류·갈래·기원·위험 상태·쓰임·범위·동작·실패 사유·값 종류·근거 종류·상태처럼 **계약이 값을
 * 늘릴 수 있는 자리는 `z.string()`으로 받는다** — 모르는 값이 와도 화면이 죽지 않고 받은
 * 글자를 그대로 그린다. 요청 쪽 단위만 닫힌 열거다(화면이 보내는 값이라서).
 */

const positiveInt = z.number().int().positive()
const nonNegativeInt = z.number().int().nonnegative()

/** 사실에 걸린 대기 원천 사실 명령 한 건. 대상 전체 명령은 그 대상의 사실마다 실려 온다. */
export const factPendingCommandSchema = z.object({
  commandId: z.string().min(1),
  scope: z.string(),
  action: z.string(),
  factPath: z.string().nullable(),
  correctedFields: z.record(z.string(), z.unknown()).nullable(),
  actorName: z.string().nullable(),
  createdAt: z.string(),
  digestFailure: z
    .object({ kind: z.string(), failedAt: z.string().nullable() })
    .nullable(),
})

export const factSchema = z.object({
  episode: positiveInt,
  foldKey: z.string().min(1),
  ordinal: positiveInt,
  sameKeyCount: positiveInt,
  kind: z.string(),
  lane: z.string(),
  fillerArcId: z.union([z.string(), z.number()]).nullable(),
  payload: z.record(z.string(), z.unknown()),
  /** 항목 경로 → 지문. 루트(`""`)는 없다. */
  itemDigests: z.record(z.string(), z.string()),
  origin: z.object({
    kind: z.string(),
    version: z.number().int().nullable(),
    extractedAt: z.string().nullable(),
  }),
  risk: z.object({
    state: z.string(),
    forwardBleed: z.boolean(),
    hallucination: z.boolean(),
    hallucinationClaims: z.array(z.unknown()),
  }),
  /** 서버 깃발 — 화면이 같은 키 수로 다시 계산하지 않는다. */
  editable: z.boolean(),
  removable: z.object({
    item: z.boolean(),
    fact: z.boolean(),
    subject: z.boolean(),
  }),
  nonRemovableItemPaths: z.array(z.string()).default([]),
  usage: z.object({
    viewCount: nonNegativeInt,
    firstBoundary: positiveInt.nullable(),
    useKinds: z.array(z.string()),
    unknownViewCount: nonNegativeInt,
  }),
  pendingCommands: z.array(factPendingCommandSchema).default([]),
})

export const factSubjectSchema = z.object({
  block: z.string(),
  subjectKey: z.string().min(1),
  labelEn: z.string(),
  labelKo: z.string().nullable(),
  foldKeys: z.array(z.string()),
  hasRisk: z.boolean(),
  firstEpisode: positiveInt,
  facts: z.array(factSchema),
})

export const factPageSchema = z.object({
  subjects: z.array(factSubjectSchema),
  entityNames: z.record(
    z.string(),
    z.object({ en: z.string(), ko: z.string().nullable() }),
  ),
  /** `"{회차}:{블록}"` → 필수 블록의 활성 사실 수와 그중 삭제가 대기 중인 수. */
  requiredBlockFacts: z.record(
    z.string(),
    z.object({ active: nonNegativeInt, pendingRemoval: nonNegativeInt }),
  ),
  summary: z.object({
    pendingSourceCommandCount: nonNegativeInt,
    failedSourceCommandCount: nonNegativeInt,
    readOnlyHiddenCount: nonNegativeInt,
  }),
  nextCursor: z.string().nullable(),
})

export const factUsageSchema = z.object({
  items: z.array(
    z.object({
      viewKey: z.string(),
      boundary: positiveInt,
      lang: z.string(),
      blockType: z.string(),
      status: z.string(),
      adminEdited: z.boolean(),
      useKinds: z.array(z.string()),
      factPaths: z.array(z.string()),
    }),
  ),
  unknownViews: z.array(z.object({ viewKey: z.string(), status: z.string() })),
})

export const factEvidenceSchema = z.object({
  episode: positiveInt,
  block: z.string(),
  foldKey: z.string(),
  ordinal: positiveInt,
  evidenceKind: z.string(),
  plotBasis: z.string().nullable(),
  state: z.string(),
  preCorrection: z.boolean(),
  lines: z
    .array(z.object({ line: z.number().int(), text: z.string() }))
    .nullable(),
  wiki: z
    .object({
      pageTitle: z.string(),
      revisionRecorded: z.string().nullable(),
      revisionCurrent: z.string().nullable(),
      recordedUrl: z.string().nullable(),
      currentUrl: z.string().nullable(),
    })
    .nullable(),
  enrichment: z
    .object({
      candidateContent: z.string(),
      refFacts: z.array(z.unknown()),
    })
    .nullable(),
})

export const factFieldRuleSchema = z.object({
  itemPath: z.string(),
  field: z.string(),
  valueKind: z.string(),
  editable: z.boolean(),
  allowedValues: z
    .array(z.object({ value: z.string(), labelKo: z.string().nullable() }))
    .nullish()
    .transform((values) => values ?? []),
  allowEmpty: z.boolean().nullable().default(null),
  minItems: nonNegativeInt.nullable().default(null),
  maxItems: nonNegativeInt.nullable().default(null),
  topic: z.boolean().default(false),
  labelKo: z.string().nullable().default(null),
})

export const factFieldRulesSchema = z.object({
  blocks: z.array(
    z.object({ blockType: z.string(), fields: z.array(factFieldRuleSchema) }),
  ),
})

export const rebuildPendingSchema = z.object({
  total: nonNegativeInt,
  approved: nonNegativeInt,
  published: nonNegativeInt,
  hidden: nonNegativeInt,
  other: nonNegativeInt,
  adminEdited: nonNegativeInt,
  latestRecordedAt: z.string().nullable(),
})

/** 쓰기 대상 사실의 좌표 — (회차, 블록, 저장 키, 순번). */
const factCoordinateSchema = z.object({
  episode: positiveInt,
  block: z.string().trim().min(1),
  foldKey: z.string().trim().min(1),
  ordinal: positiveInt,
})

const DIGEST_PATTERN = /^[0-9a-f]{64}$/
const REASON_MAX_LENGTH = 1_000
/** 명령 본문의 계약 키 — 화면이 고칠 값으로 실어 보내면 서버가 거절한다. */
const CONTRACT_KEYS = [
  'fold_key',
  'remove',
  'corrected_fields',
  'episode_ordinal',
  'fact_path',
  'item_digest',
]

const correctionItemSchema = z
  .object({
    path: z.string(),
    digest: z.string().regex(DIGEST_PATTERN).optional(),
    fields: z
      .record(z.string(), z.unknown())
      .refine((fields) => Object.keys(fields).length > 0)
      .refine((fields) =>
        Object.keys(fields).every((key) => !CONTRACT_KEYS.includes(key)),
      ),
  })
  .refine((item) => (item.path === '') === (item.digest === undefined))

export const factCorrectionRequestSchema = z.object({
  fact: factCoordinateSchema,
  items: z
    .array(correctionItemSchema)
    .min(1)
    .refine(
      (items) => new Set(items.map((item) => item.path)).size === items.length,
    ),
  reason: z.string().max(REASON_MAX_LENGTH).optional(),
})

export const FACT_REMOVAL_UNITS = ['item', 'fact', 'subject'] as const

export const factRemovalRequestSchema = z
  .object({
    unit: z.enum(FACT_REMOVAL_UNITS),
    fact: factCoordinateSchema.refine((fact) => !fact.foldKey.includes('#')),
    itemPath: z.string().min(1).optional(),
    itemDigest: z.string().regex(DIGEST_PATTERN).optional(),
    reason: z.string().trim().min(1).max(REASON_MAX_LENGTH),
  })
  .refine(
    (request) =>
      (request.unit === 'item') ===
      (request.itemPath !== undefined && request.itemDigest !== undefined),
  )

export const factCommandResponseSchema = z.object({
  commandIds: z.array(z.string()),
  replaced: z.array(
    z.object({
      commandId: z.string(),
      actorName: z.string().nullable(),
      createdAt: z.string(),
      mine: z.boolean(),
      label: z.string(),
    }),
  ),
})

export type FactPendingCommand = z.infer<typeof factPendingCommandSchema>
export type Fact = z.infer<typeof factSchema>
export type FactSubject = z.infer<typeof factSubjectSchema>
export type FactPage = z.infer<typeof factPageSchema>
export type FactUsage = z.infer<typeof factUsageSchema>
export type FactEvidence = z.infer<typeof factEvidenceSchema>
export type FactFieldRule = z.infer<typeof factFieldRuleSchema>
export type FactFieldRules = z.infer<typeof factFieldRulesSchema>
export type RebuildPending = z.infer<typeof rebuildPendingSchema>
export type FactCorrectionRequest = z.infer<typeof factCorrectionRequestSchema>
export type FactRemovalRequest = z.infer<typeof factRemovalRequestSchema>
export type FactRemovalUnit = (typeof FACT_REMOVAL_UNITS)[number]
export type FactCommandResponse = z.infer<typeof factCommandResponseSchema>
export type EntityNames = FactPage['entityNames']
