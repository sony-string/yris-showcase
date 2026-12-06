import { z } from 'zod'
import { SUPPORTED_LANGUAGES } from '@/lib/i18n'

/**
 * 정책 문서 계약 (SPEC-FDH-28-auth-fe §3.6 · 짝: `api/policies.ts`).
 *
 * 표시 언어 열거는 `lib/i18n`의 `SUPPORTED_LANGUAGES`를 그대로 재사용한다 — 여기에 `['ko','en']`을
 * 다시 적으면 지원 언어가 늘 때 한쪽만 늘어나고, 그 어긋남은 **런타임 parse 실패**로만 드러난다.
 */

/** 1차 필수 정책 2종 고정 — 등록·개정은 서버 SQL 수동이다(ARCH §6 D-3). */
export const POLICY_SLUGS = ['privacy-policy', 'terms'] as const

export const policySlugSchema = z.enum(POLICY_SLUGS)

export type PolicySlug = z.infer<typeof policySlugSchema>

/** `GET /v1/policies/{slug}?lang=` 200 (SPEC-FDH-28-auth-be §3). */
export const policyDocumentSchema = z.strictObject({
  slug: policySlugSchema,
  // 버전은 동의 제출 본문에 그대로 실린다 — 조회 응답이 곧 제출값의 원천이다(§2 가입 동의).
  version: z.number().int().positive(),
  publishedAt: z.iso.datetime(),
  lang: z.enum(SUPPORTED_LANGUAGES),
  // 1차 본문은 Stub이라 빈 문자열이 올 수 있다 — 길이 하한을 걸면 정상 운영이 막힌다.
  body: z.string(),
})

export type PolicyDocument = z.infer<typeof policyDocumentSchema>

/**
 * 콜백 착지 URL의 `policies` param — 콤마 조인 슬러그(§3.1).
 *
 * 모르는 값은 **조용히 버린다**: 이 param은 주소창에서 사람이 고칠 수 있어 위조 입력이 정상
 * 경로다. throw 하면 위조 하나로 재동의 모달 자체가 안 뜬다.
 */
export function parsePolicySlugs(value: string | undefined): PolicySlug[] {
  if (!value) return []
  const parsed = value
    .split(',')
    .map((slug) => policySlugSchema.safeParse(slug.trim()))
    .filter((result) => result.success)
    .map((result) => result.data)
  return [...new Set(parsed)]
}
