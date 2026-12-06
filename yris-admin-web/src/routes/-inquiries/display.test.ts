import { describe, expect, it } from 'vitest'
import {
  displayTitleOf,
  mailtoHref,
  purgeDueDate,
  replyEmailOf,
  reportSummary,
  submitterCell,
  submitterEmailLine,
  submitterKind,
  submitterRetentionLine,
} from './display'
import type { InquirySubmitter } from '@/schemas/inquiries'

/**
 * 표시 규칙 — 값이 비는 자리가 많은 도메인이라 **빈 자리마다** 문면이 정해져 있다.
 *
 * 화면에서 이 분기를 확인하려면 다섯 가지 제출자와 두 가지 신고 맥락을 각각 띄워야 한다.
 * 순수 함수로 내려 두면 한 파일에서 다 본다 — 목록과 상세가 같은 규칙을 쓰는 것도 여기서 지켜진다.
 */

function member(overrides: Partial<InquirySubmitter> = {}): InquirySubmitter {
  return {
    type: 'member',
    uid: '3f1d2c4e-8a90-4b71-9c22-5d6e7f801234',
    name: '김민우',
    email: 'minwoo@example.com',
    emailVerified: true,
    emailStatus: null,
    ...overrides,
  }
}

function visitor(
  emailStatus: InquirySubmitter['emailStatus'],
  email: string | null,
): InquirySubmitter {
  return {
    type: 'visitor',
    uid: null,
    name: null,
    email,
    emailVerified: null,
    emailStatus,
  }
}

describe('reportSummary', () => {
  it('작품·회차·목차·유형을 한 줄로 잇는다', () => {
    expect(
      reportSummary({
        animeId: 501,
        seasonNumber: 1,
        episodeNumber: 5,
        animeTitle: '진격의 거인',
        blockType: 'timeline',
        reportType: 'spoiler',
        lang: 'ko',
      }),
    ).toBe('진격의 거인 · S1 E5 · 최근 타임라인 · 스포일러')
  })

  // 작품이 지워져도 신고는 남는다. 목차 없음은 「모르겠음」으로 접수된 정상 상태라 그 조각만 뺀다.
  it('작품 이름이 없으면 식별자로 대신하고, 목차가 없으면 그 조각을 뺀다', () => {
    expect(
      reportSummary({
        animeId: 501,
        seasonNumber: 1,
        episodeNumber: 5,
        animeTitle: null,
        blockType: null,
        reportType: 'spoiler',
        lang: 'ko',
      }),
    ).toBe('작품 #501 · S1 E5 · 스포일러')
  })

  it('신고가 아닌 문의는 맥락 자리가 비어 있다', () => {
    expect(reportSummary(null)).toBe('—')
  })

  // 특별편은 0번으로 매기는 작품이 있다 — 표시용 숫자에 양수 제약을 걸면 이 행 하나가 쪽 전체를
  // 죽인다.
  it('0번 회차도 그대로 잇는다', () => {
    expect(
      reportSummary({
        animeId: 501,
        seasonNumber: 1,
        episodeNumber: 0,
        animeTitle: '진격의 거인',
        blockType: null,
        reportType: 'fact-error',
        lang: 'en',
      }),
    ).toBe('진격의 거인 · S1 E0 · 사실 오류')
  })

  it('어휘 밖 신고 유형은 계약값을 그대로 보여 준다', () => {
    expect(
      reportSummary({
        animeId: 1,
        seasonNumber: 1,
        episodeNumber: 1,
        animeTitle: '작품',
        blockType: null,
        reportType: 'made-up',
        lang: null,
      }),
    ).toBe('작품 · S1 E1 · made-up')
  })
})

describe('submitterCell', () => {
  it('다섯 경우의 목록 칸', () => {
    expect(submitterCell(member())).toBe('회원 · 김민우')
    expect(submitterCell(member({ emailVerified: false }))).toBe(
      '회원 · 김민우 (미인증)',
    )
    expect(submitterCell(member({ uid: null, name: null, email: null }))).toBe(
      '탈퇴한 회원',
    )
    expect(submitterCell(visitor('present', 'a@b.co'))).toBe('비회원 · a@b.co')
    expect(submitterCell(visitor('purged', null))).toBe('비회원 · 파기됨')
    expect(submitterCell(visitor('not-provided', null))).toBe(
      '비회원 · 이메일 없음',
    )
  })
})

describe('상세의 제출자 줄', () => {
  it('회원은 uid 까지 밝힌다 — 제출자 필터에 그대로 쓰는 값이다', () => {
    expect(submitterKind(member())).toBe(
      '회원 · 김민우 · uid 3f1d2c4e-8a90-4b71-9c22-5d6e7f801234',
    )
    expect(submitterKind(member({ uid: null }))).toBe('탈퇴한 회원')
    expect(submitterKind(visitor('present', 'a@b.co'))).toBe('비회원')
  })

  it('이메일 줄은 값과 그 값의 상태를 함께 말한다', () => {
    expect(submitterEmailLine(member())).toBe('minwoo@example.com · 인증됨')
    expect(submitterEmailLine(member({ emailVerified: false }))).toBe(
      'minwoo@example.com · 미인증',
    )
    expect(submitterEmailLine(visitor('purged', null))).toBe('파기됨')
    expect(submitterEmailLine(visitor('not-provided', null))).toBe('미입력')
  })

  // 회원 이메일에는 파기 예정일이 없다 — 계정이 정하는 수명이지 문의가 정하는 수명이 아니다.
  it('보관 줄은 비회원에게만 예정일을 말한다', () => {
    expect(
      submitterRetentionLine(
        visitor('present', 'a@b.co'),
        '2026-09-03T12:00:00Z',
      ),
    ).toBe('접수일로부터 3년 뒤 파기 · 파기 예정 2029-09-03')
    expect(
      submitterRetentionLine(visitor('purged', null), '2023-09-03T12:00:00Z'),
    ).toBe('접수일로부터 3년이 지나 파기됨')
    expect(submitterRetentionLine(member(), '2026-09-03T12:00:00Z')).toBe(
      '탈퇴 후 계정이 파기되면 이메일도 함께 파기',
    )
    expect(
      submitterRetentionLine(
        visitor('not-provided', null),
        '2026-09-03T12:00:00Z',
      ),
    ).toBeNull()
  })
})

describe('displayTitleOf', () => {
  // 제목·요청 작품명·본문이 모두 비면 서버의 표시 제목이 빈 문자열이 된다. 그대로 그리면
  // 이름 없는 링크가 되어 누를 수도, 읽어 줄 수도 없다.
  it('표시 제목이 비면 식별자로 대신한다', () => {
    expect(displayTitleOf({ id: 1042, displayTitle: '   ' })).toBe('#1042')
    expect(displayTitleOf({ id: 1042, displayTitle: '광고 제휴 제안' })).toBe(
      '광고 제휴 제안',
    )
  })
})

describe('purgeDueDate', () => {
  it('접수일에 보관 기간을 더한 날짜다', () => {
    expect(purgeDueDate('2026-09-03T12:00:00Z')).toBe('2029-09-03')
  })

  it('읽을 수 없는 값은 그대로 남긴다 — 계약이 형식을 바꿔도 행이 죽지 않는다', () => {
    expect(purgeDueDate('언젠가')).toBe('언젠가')
  })
})

describe('mailtoHref · replyEmailOf', () => {
  it('제목에 표시 제목을 끼워 인코딩한다', () => {
    expect(mailtoHref('a@b.co', '광고 제휴 제안')).toBe(
      `mailto:a@b.co?subject=${encodeURIComponent('[YRIS] 광고 제휴 제안')}`,
    )
  })

  // 링크를 그릴지 말지의 판정은 한 곳이다 — 파기됐거나 없는 주소로는 회신할 수 없다.
  it('회신할 주소가 없으면 없다고 말한다', () => {
    expect(replyEmailOf(member())).toBe('minwoo@example.com')
    expect(replyEmailOf(visitor('present', 'a@b.co'))).toBe('a@b.co')
    expect(replyEmailOf(visitor('purged', null))).toBeNull()
    expect(replyEmailOf(visitor('not-provided', null))).toBeNull()
    expect(replyEmailOf(member({ email: null }))).toBeNull()
  })
})
