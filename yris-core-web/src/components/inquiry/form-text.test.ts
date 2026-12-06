import { beforeEach, describe, expect, it } from 'vitest'
import { i18n } from '@/lib/i18n'
import { VALIDATION_MESSAGES } from '@/components/inquiry/form-schema'
import {
  canAssembleForm,
  fieldLabelKey,
  fieldPlaceholderKey,
  optionLabelKey,
  renderableOptions,
  submitLabelKey,
} from '@/components/inquiry/form-text'
import type { InquiryFormField } from '@/schemas/inquiry'

/**
 * 폼 문구 조회와 조립 가능 판정.
 *
 * 같은 이름의 칸이 카테고리에 따라 다른 이름으로 불리는 것이 이 파일의 주제다 — 작품 추가
 * 요청의 「덧붙일 내용」과 버그 리포트의 「내용」이 같은 `content` 칸이다.
 */

function field(
  name: string,
  kind: string,
  required = true,
  options: string[] | null = null,
): InquiryFormField {
  return { name, kind, required, maxLength: null, options }
}

beforeEach(async () => {
  // 문구 정본은 한국어다 — 감지 결과에 따라 영어로 시작하면 값 단언이 흔들린다.
  await i18n.changeLanguage('ko')
})

describe('fieldLabelKey', () => {
  it('카테고리 전용 문구가 있으면 그것을, 없으면 공통 문구를 쓴다', () => {
    expect(fieldLabelKey('anime-request', 'content')).toBe(
      'support.field.anime-request.content',
    )
    expect(fieldLabelKey('bug-report', 'content')).toBe('support.field.content')
    expect(i18n.t('support.field.anime-request.content')).toBe('덧붙일 내용')
    expect(i18n.t('support.field.content')).toBe('내용')
  })

  it('두 키가 다 없으면 이름을 지어내지 않는다', () => {
    expect(fieldLabelKey('bug-report', 'phone')).toBeNull()
  })
})

describe('fieldPlaceholderKey', () => {
  it('카테고리별 입력 안내를 먼저 찾는다', () => {
    expect(fieldPlaceholderKey('partnership', 'title')).toBe(
      'support.placeholder.partnership.title',
    )
    expect(fieldPlaceholderKey('bug-report', 'reportType')).toBe(
      'support.placeholder.reportType',
    )
  })

  // 입력 안내는 없어도 폼이 성립한다 — 라벨과 달리 결손이 조립을 막지 않는다.
  it('입력 안내가 없으면 비워 둔다', () => {
    expect(fieldPlaceholderKey('bug-report', 'content')).toBe(
      'support.placeholder.bug-report.content',
    )
    expect(fieldPlaceholderKey('other', 'title')).toBeNull()
  })
})

describe('optionLabelKey', () => {
  // 목차는 가이드 화면에서 쓰는 이름을 그대로 쓴다 — 방금 읽던 자리를 다른 이름으로 부르면
  // 사용자가 그 블록을 짚지 못한다.
  it('목차만 가이드 블록 이름을 재사용한다', () => {
    expect(optionLabelKey('blockType', 'episode-summary')).toBe(
      'guide.block.episode-summary',
    )
    expect(optionLabelKey('reportType', 'spoiler')).toBe(
      'support.option.reportType.spoiler',
    )
  })

  it('번들에 이름이 없는 선택지는 그리지 않는다', () => {
    expect(renderableOptions('reportType', ['spoiler', 'made-up'])).toEqual([
      'spoiler',
    ])
  })
})

describe('canAssembleForm', () => {
  it('모르는 입력 종류가 있으면 폼을 그리지 않는다', () => {
    expect(
      canAssembleForm('bug-report', [
        field('content', 'textarea'),
        field('score', 'rating'),
      ]),
    ).toBe(false)
  })

  it('라벨 문구가 없는 칸이 있으면 폼을 그리지 않는다', () => {
    expect(canAssembleForm('bug-report', [field('phone', 'text')])).toBe(false)
  })

  // 이름을 쓰지 않는 칸들 — 회차는 칸마다 라벨이 따로고, 표시 언어·허니팟은 보이지 않는다.
  it('자기 라벨이 없는 종류는 조립을 막지 않는다', () => {
    expect(
      canAssembleForm('guide-error-report', [
        field('episode', 'episode'),
        field('lang', 'display-language', false),
        field('extra', 'hidden', false),
        field('content', 'textarea'),
      ]),
    ).toBe(true)
  })
})

describe('검증 안내 문면', () => {
  // 스키마는 키만 들고 있다 — 사용자가 읽는 문장은 그 키에 상한을 끼운 결과다.
  it('길이 안내는 그 칸의 상한을 문장에 끼운다', () => {
    expect(i18n.t(VALIDATION_MESSAGES.tooLong, { max: 200 })).toBe(
      '200자 이내로 입력해 주세요',
    )
  })
})

describe('submitLabelKey', () => {
  // 카테고리마다 보내는 것의 이름이 다르다 — 없는 카테고리는 공통 문구로 떨어진다.
  it('여섯 카테고리의 제출 문구', () => {
    const labels = [
      'anime-request',
      'guide-error-report',
      'bug-report',
      'feature-request',
      'partnership',
      'other',
    ].map((slug) => i18n.t(submitLabelKey(slug)))

    expect(labels).toEqual([
      '요청 보내기',
      '신고 보내기',
      '제보 보내기',
      '의견 보내기',
      '문의 보내기',
      '문의 보내기',
    ])
  })
})
