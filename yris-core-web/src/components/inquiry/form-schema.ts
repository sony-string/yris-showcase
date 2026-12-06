import { z } from 'zod'
import type { Language } from '@/lib/i18n'
import type { InquiryFormField } from '@/schemas/inquiry'

/**
 * 폼 정의 → 검증 스키마 + 제출 본문.
 *
 * 폼의 모양은 서버가 정하고 FE는 종류별 렌더러와 규칙만 안다. 그래서 **아는 종류의 목록이 곧
 * 결합면**이다 — 이 배열 밖의 종류가 정의에 들어오면 화면은 그 폼을 포기한다(과소 렌더). 모르는
 * 입력을 짐작해 그리면 사용자는 채웠는데 서버가 거절하는 폼이 된다.
 *
 * 스키마의 출력이 곧 **전송 본문**인 것이 요점이다. 검증과 본문 조립이 갈라지면 "정의에 없는
 * 키를 싣지 않는다"는 규칙을 두 곳에서 지켜야 하고, 한쪽만 고치는 실수가 400으로만 드러난다.
 */

export const INQUIRY_FIELD_KINDS = [
  'text',
  'textarea',
  'email',
  'select',
  'episode',
  'display-language',
  'hidden',
] as const

export type InquiryFieldKind = (typeof INQUIRY_FIELD_KINDS)[number]

export function isKnownFieldKind(kind: string): kind is InquiryFieldKind {
  return (INQUIRY_FIELD_KINDS as readonly string[]).includes(kind)
}

/**
 * 검증 안내 문구의 키. 메시지 자리에 **번역된 문장이 아니라 키**를 넣는다 — 스키마는 표시 언어를
 * 모르고, 언어 전환에도 입력과 안내가 함께 살아 있어야 한다. 번역은 그리는 쪽이 한다.
 */
export const VALIDATION_MESSAGES = {
  required: 'support.validation.required',
  tooLong: 'support.validation.tooLong',
  email: 'support.validation.email',
  episode: 'support.validation.episode',
} as const

/** 회차 한 칸이 들고 있는 세 값. 와이어에서는 세 키로 펴진다. */
export interface EpisodeValue {
  animeId: number | null
  seasonNumber: number | null
  episodeNumber: number | null
}

export type InquiryFieldValue = string | null | EpisodeValue

export type InquiryFormValues = Record<string, InquiryFieldValue>

export function isEpisodeValue(
  value: InquiryFieldValue,
): value is EpisodeValue {
  return typeof value === 'object' && value !== null
}

export const EMPTY_EPISODE: EpisodeValue = {
  animeId: null,
  seasonNumber: null,
  episodeNumber: null,
}

/**
 * 첫 입력 값.
 *
 * 선택 사항인 셀렉트가 `null`로 시작하는 것은 화면의 「모르겠음」과 같은 값이다 — 필수 셀렉트는
 * 빈 문자열로 시작해 미선택 안내 행이 선택된 상태가 된다.
 */
export function initialFormValues(
  fields: InquiryFormField[],
  initial: Record<string, unknown> = {},
): InquiryFormValues {
  const values: InquiryFormValues = {}
  for (const field of fields) {
    const given = initial[field.name]
    switch (field.kind) {
      case 'display-language':
        break
      case 'episode':
        values[field.name] = isEpisodeValue(given as InquiryFieldValue)
          ? (given as EpisodeValue)
          : EMPTY_EPISODE
        break
      case 'select':
        values[field.name] =
          typeof given === 'string' ? given : field.required ? '' : null
        break
      default:
        values[field.name] = typeof given === 'string' ? given : ''
    }
  }
  return values
}

function textSchema(field: InquiryFormField) {
  let schema = z.string().trim()
  if (field.required) {
    schema = schema.min(1, VALIDATION_MESSAGES.required)
  }
  if (field.maxLength !== null) {
    schema = schema.max(field.maxLength, VALIDATION_MESSAGES.tooLong)
  }
  return schema
}

/**
 * 이메일 칸. 빈 값의 뜻이 필수 여부에 따라 갈린다 — 필수면 미입력이고, 선택이면 "회신을 원하지
 * 않는다"는 정상 답이다. 그래서 선택인 빈 값은 형식 검사를 거치지 않고 본문에서도 빠진다.
 */
function emailSchema(field: InquiryFormField) {
  return z
    .string()
    .trim()
    .superRefine((value, ctx) => {
      if (value === '') {
        if (field.required) {
          ctx.addIssue({
            code: 'custom',
            message: VALIDATION_MESSAGES.required,
          })
        }
        return
      }
      if (field.maxLength !== null && value.length > field.maxLength) {
        ctx.addIssue({ code: 'custom', message: VALIDATION_MESSAGES.tooLong })
        return
      }
      if (!z.email().safeParse(value).success) {
        ctx.addIssue({ code: 'custom', message: VALIDATION_MESSAGES.email })
      }
    })
}

/**
 * 셀렉트. 선택 사항이면 `null`(「모르겠음」)이 정상 답이고, 값이 있다면 서버가 준 선택지 안에
 * 있어야 한다 — 밖의 값은 사용자가 만들 수 없으므로 미선택과 같은 취급이다.
 */
function selectSchema(field: InquiryFormField) {
  const options = field.options ?? []
  return z
    .union([z.string(), z.null()])
    .superRefine((value, ctx) => {
      if (value === null || value === '') {
        if (field.required) {
          ctx.addIssue({
            code: 'custom',
            message: VALIDATION_MESSAGES.required,
          })
        }
        return
      }
      if (!options.includes(value)) {
        ctx.addIssue({ code: 'custom', message: VALIDATION_MESSAGES.required })
      }
    })
    .transform((value) => (value === '' ? null : value))
}

/** 회차 한 칸 — 세 값이 다 서야 성립한다. 작품만 고른 상태는 미선택과 같은 안내다. */
function episodeSchema() {
  return z
    .object({
      animeId: z.number().int().positive().nullable(),
      seasonNumber: z.number().int().positive().nullable(),
      episodeNumber: z.number().int().positive().nullable(),
    })
    .superRefine((value, ctx) => {
      if (
        value.animeId === null ||
        value.seasonNumber === null ||
        value.episodeNumber === null
      ) {
        ctx.addIssue({ code: 'custom', message: VALIDATION_MESSAGES.episode })
      }
    })
}

function fieldSchema(field: InquiryFormField) {
  switch (field.kind as InquiryFieldKind) {
    case 'email':
      return emailSchema(field)
    case 'select':
      return selectSchema(field)
    case 'episode':
      return episodeSchema()
    // 검증하지 않는다 — 사람에게는 늘 빈 문자열이고, 값이 있으면 그대로 실어 서버가 판정한다.
    // 화면이 먼저 막으면 그 판정에 쓰일 신호가 서버에 닿지 않는다.
    case 'hidden':
      return z.string()
    default:
      return textSchema(field)
  }
}

/**
 * 폼 정의로 만든 검증 스키마. 출력이 곧 전송 본문이다.
 *
 * 본문 키는 필드 이름이지만 예외가 둘이다: 회차 한 칸은 세 키로 펴지고, 화면 없는 표시 언어는
 * 제출 시점의 언어로 채워진다. 정의에 없는 키는 어느 경우에도 실리지 않는다 — 서버가 모르는
 * 속성을 400으로 거절한다.
 */
export function buildSubmissionSchema(
  fields: InquiryFormField[],
  lang: Language,
) {
  const shape: Record<string, z.ZodType> = {}
  for (const field of fields) {
    if (field.kind === 'display-language') continue
    shape[field.name] = fieldSchema(field)
  }

  return z.object(shape).transform((values) => {
    const body: Record<string, unknown> = {}
    for (const field of fields) {
      const value = values[field.name]
      switch (field.kind as InquiryFieldKind) {
        case 'display-language':
          body[field.name] = lang
          break
        case 'episode': {
          const episode = value as EpisodeValue
          body.animeId = episode.animeId
          body.seasonNumber = episode.seasonNumber
          body.episodeNumber = episode.episodeNumber
          break
        }
        case 'email':
          // 비운 선택 이메일은 키 자체를 싣지 않는다 — 빈 문자열을 보내면 "회신을 원하지 않음"과
          // "빈 값을 보냄"이 서버에서 같은 모양이 되고, 그 구분이 화면 계약이다.
          if (value !== '') body[field.name] = value
          break
        default:
          body[field.name] = value
      }
    }
    return body
  })
}

export type SubmissionResult =
  | { ok: true; body: Record<string, unknown> }
  | { ok: false; errors: Record<string, string> }

/**
 * 제출 직전 검증. 실패하면 필드별 안내 키를 돌려준다 — 첫 오류 필드로 초점을 옮기는 쪽이
 * 순서를 알아야 하므로, 키 순서는 정의 순서를 따른다.
 */
export function validateSubmission(
  fields: InquiryFormField[],
  values: InquiryFormValues,
  lang: Language,
): SubmissionResult {
  const parsed = buildSubmissionSchema(fields, lang).safeParse(values)
  if (parsed.success) return { ok: true, body: parsed.data }

  const errors: Record<string, string> = {}
  for (const issue of parsed.error.issues) {
    const name = String(issue.path[0] ?? '')
    if (name !== '' && !(name in errors)) errors[name] = issue.message
  }
  return { ok: false, errors }
}
