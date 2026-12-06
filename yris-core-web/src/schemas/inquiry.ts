import { z } from 'zod'

/**
 * 고객센터 문의 계약 (짝: `api/inquiry.ts`).
 *
 * 카테고리 항목과 폼 필드에 `strictObject`를 거는 이유는 다른 성공 응답과 같다 — 서버가 필드를
 * 얹기 시작하면 화면 깊은 곳이 아니라 이 parse에서 즉시 터진다.
 */

/** 인증 경로. 회원·비회원이 서로 다른 엔드포인트라 조회 키에도 이 값이 실린다. */
export type InquiryScope = 'member' | 'visitor'

/** 카테고리 한 줄 — 창구는 전부 두 경로에 열려 있어 개방 여부를 싣지 않는다. */
export const inquiryCategorySchema = z.strictObject({
  slug: z.string().min(1),
  label: z.string().min(1),
  description: z.string().nullable(),
  displayOrder: z.number().int(),
})

export const inquiryCategoryListSchema = z.object({
  categories: z.array(inquiryCategorySchema),
})

/**
 * 폼 필드 하나.
 *
 * **`kind`를 좁은 열거가 아니라 문자열로 받는다.** 서버가 새 입력 종류를 내리기 시작했을 때
 * parse를 깨면 그 카테고리 하나가 아니라 폼 전체가 사라진다. 아는 종류인지의 판정은 조립기가
 * 지고, 모르는 종류는 "업데이트 뒤 이용할 수 있어요"로 끝난다.
 */
export const inquiryFormFieldSchema = z.strictObject({
  name: z.string().min(1),
  kind: z.string().min(1),
  required: z.boolean(),
  maxLength: z.number().int().positive().nullable(),
  options: z.array(z.string()).nullable(),
})

export const inquiryFormSchema = z.object({
  slug: z.string().min(1),
  fields: z.array(inquiryFormFieldSchema),
})

export type InquiryCategory = z.infer<typeof inquiryCategorySchema>
export type InquiryFormField = z.infer<typeof inquiryFormFieldSchema>
export type InquiryFormDefinition = z.infer<typeof inquiryFormSchema>
