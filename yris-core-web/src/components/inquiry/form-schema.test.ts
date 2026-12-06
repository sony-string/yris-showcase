import { describe, expect, it } from 'vitest'
import {
  initialFormValues,
  isKnownFieldKind,
  validateSubmission,
  VALIDATION_MESSAGES,
} from '@/components/inquiry/form-schema'
import type { InquiryFormField } from '@/schemas/inquiry'

/**
 * 폼 정의 → 검증 스키마 → 전송 본문.
 *
 * 입력을 손으로 적는 것이 요점이다. 이 조립기는 **서버가 앞으로 내릴 정의**에도 서야 하므로,
 * 지금 시드된 네 종류가 아니라 정의의 모양 자체를 놓고 본다.
 */

function field(
  name: string,
  kind: string,
  required: boolean,
  maxLength: number | null = null,
  options: string[] | null = null,
): InquiryFormField {
  return { name, kind, required, maxLength, options }
}

const REPORT_TYPES = [
  'fact-error',
  'spoiler',
  'omission',
  'expression-translation',
  'other',
]

/** 신고 폼 — 일곱 종류 중 다섯이 한 정의에 모여 있는 유일한 폼이다. */
const reportFields: InquiryFormField[] = [
  field('episode', 'episode', true),
  field('reportType', 'select', true, null, REPORT_TYPES),
  field('blockType', 'select', false, null, ['episode-summary', 'clue-board']),
  field('lang', 'display-language', false),
  field('content', 'textarea', true, 2000),
  field('extra', 'hidden', false),
]

describe('validateSubmission', () => {
  it('상한을 넘긴 글자 수는 길이 안내로 막는다', () => {
    const fields = [field('title', 'text', true, 200)]

    const result = validateSubmission(fields, { title: 'ㄱ'.repeat(201) }, 'ko')

    expect(result).toEqual({
      ok: false,
      errors: { title: VALIDATION_MESSAGES.tooLong },
    })
  })

  // 공백만 남긴 입력은 "쓴 것"이 아니다 — 앞뒤 공백을 걷고 재기 때문에 필수 위반이 된다.
  it('공백만 채운 필수 칸은 미입력으로 본다', () => {
    const fields = [field('content', 'textarea', true, 2000)]

    const result = validateSubmission(fields, { content: '   ' }, 'ko')

    expect(result).toEqual({
      ok: false,
      errors: { content: VALIDATION_MESSAGES.required },
    })
  })

  it('앞뒤 공백을 걷어 보낸다', () => {
    const fields = [field('content', 'textarea', true, 2000)]

    const result = validateSubmission(fields, { content: '  버그예요  ' }, 'ko')

    expect(result).toEqual({ ok: true, body: { content: '버그예요' } })
  })

  // 회차 한 칸이 세 키로 펴지고, 화면 없는 표시 언어가 제출 시점 언어로 채워진다.
  it('신고 폼은 회차를 세 키로 펴고 표시 언어를 자동으로 싣는다', () => {
    const result = validateSubmission(
      reportFields,
      {
        episode: { animeId: 2, seasonNumber: 1, episodeNumber: 5 },
        reportType: 'spoiler',
        blockType: null,
        content: '5화 이후 사건이 보여요',
        extra: '',
      },
      'ko',
    )

    expect(result).toEqual({
      ok: true,
      body: {
        animeId: 2,
        seasonNumber: 1,
        episodeNumber: 5,
        reportType: 'spoiler',
        blockType: null,
        lang: 'ko',
        content: '5화 이후 사건이 보여요',
        extra: '',
      },
    })
  })

  // 다섯 값이 다 통과해야 한다 — 하나만 확인하면 목록을 잘못 옮겨 적은 것을 못 잡는다.
  it('신고 유형 다섯 값이 모두 통과한다', () => {
    for (const reportType of REPORT_TYPES) {
      const result = validateSubmission(
        reportFields,
        {
          episode: { animeId: 2, seasonNumber: 1, episodeNumber: 5 },
          reportType,
          blockType: null,
          content: '내용',
          extra: '',
        },
        'ko',
      )

      expect(result.ok, reportType).toBe(true)
    }
  })

  it('신고 유형은 서버가 준 선택지 밖의 값을 받지 않는다', () => {
    const result = validateSubmission(
      reportFields,
      {
        episode: { animeId: 2, seasonNumber: 1, episodeNumber: 5 },
        reportType: 'made-up',
        blockType: null,
        content: '내용',
        extra: '',
      },
      'ko',
    )

    expect(result).toEqual({
      ok: false,
      errors: { reportType: VALIDATION_MESSAGES.required },
    })
  })

  // 작품만 고른 상태는 고르다 만 것이다 — 세 값이 다 서야 회차가 정해진다.
  it('작품만 고르고 회차를 비우면 회차 안내로 막는다', () => {
    const result = validateSubmission(
      reportFields,
      {
        episode: { animeId: 2, seasonNumber: null, episodeNumber: null },
        reportType: 'spoiler',
        blockType: null,
        content: '내용',
        extra: '',
      },
      'ko',
    )

    expect(result).toEqual({
      ok: false,
      errors: { episode: VALIDATION_MESSAGES.episode },
    })
  })

  it('비운 선택 이메일은 키 자체를 싣지 않는다', () => {
    const fields = [
      field('content', 'textarea', true, 2000),
      field('replyEmail', 'email', false, 254),
    ]

    const result = validateSubmission(
      fields,
      { content: '안녕하세요', replyEmail: '' },
      'ko',
    )

    expect(result).toEqual({ ok: true, body: { content: '안녕하세요' } })
  })

  it('필수 이메일을 비우면 형식이 아니라 필수 안내다', () => {
    const fields = [field('replyEmail', 'email', true, 254)]

    const result = validateSubmission(fields, { replyEmail: '' }, 'ko')

    expect(result).toEqual({
      ok: false,
      errors: { replyEmail: VALIDATION_MESSAGES.required },
    })
  })

  it('형식이 아닌 이메일은 형식 안내다', () => {
    const fields = [field('replyEmail', 'email', true, 254)]

    const result = validateSubmission(fields, { replyEmail: 'partner@' }, 'ko')

    expect(result).toEqual({
      ok: false,
      errors: { replyEmail: VALIDATION_MESSAGES.email },
    })
  })

  // 허니팟은 FE가 판정하지 않는다 — 값이 있으면 그대로 실어 서버가 봇으로 처리한다.
  it('허니팟 값은 검증 없이 그대로 실린다', () => {
    const fields = [
      field('content', 'textarea', true, 2000),
      field('extra', 'hidden', false),
    ]

    const result = validateSubmission(
      fields,
      { content: '내용', extra: '봇이 채움' },
      'ko',
    )

    expect(result).toEqual({
      ok: true,
      body: { content: '내용', extra: '봇이 채움' },
    })
  })

  it('정의에 없는 키는 본문에 실리지 않는다', () => {
    const fields = [field('content', 'textarea', true, 2000)]

    const result = validateSubmission(
      fields,
      { content: '내용', replyEmail: 'a@b.co' },
      'ko',
    )

    expect(result).toEqual({ ok: true, body: { content: '내용' } })
  })
})

describe('initialFormValues', () => {
  // 선택 셀렉트의 첫 값이 `null`인 것은 화면의 「모르겠음」과 같은 값이다.
  it('선택 셀렉트는 미선택, 필수 셀렉트는 빈 값으로 시작한다', () => {
    expect(initialFormValues(reportFields)).toEqual({
      episode: { animeId: null, seasonNumber: null, episodeNumber: null },
      reportType: '',
      blockType: null,
      content: '',
      extra: '',
    })
  })

  it('진입 맥락으로 받은 값이 첫 값이 된다', () => {
    const fields = [field('requestedAnimeTitle', 'text', true, 200)]

    expect(
      initialFormValues(fields, { requestedAnimeTitle: '원피스' }),
    ).toEqual({ requestedAnimeTitle: '원피스' })
  })
})

describe('isKnownFieldKind', () => {
  it('정의가 모르는 종류를 실어 오면 아는 종류가 아니다', () => {
    expect(isKnownFieldKind('rating')).toBe(false)
    expect(isKnownFieldKind('episode')).toBe(true)
  })
})
