import { blockLabel } from '@/lib/block-labels'
import { formatDate } from '@/lib/format-timestamp'
import { REPORT_TYPE_LABELS } from '@/schemas/inquiries'
import type { InquiryReport, InquirySubmitter } from '@/schemas/inquiries'

/**
 * 문의 한 줄을 사람이 읽는 문면으로 옮긴다.
 *
 * 값이 비는 자리가 많은 것이 이 도메인의 성질이다 — 신고가 아닌 문의에는 맥락이 없고, 탈퇴한
 * 회원에게는 이름이 없고, 파기된 비회원에게는 주소가 없다. 화면이 그 빈 자리마다 분기하면
 * 같은 규칙이 목록과 상세에 두 벌로 생기므로, 판정을 여기 모은다.
 */

/** 값이 없음을 그리는 자리. */
const ABSENT = '—'

/**
 * 비회원 회신 이메일의 보관 기간.
 *
 * **서버 보관 설정(`P3Y`)과 같은 값**이다. 화면이 그리는 것은 예정일이고 실제 파기는 서버 잡이
 * 하므로, 두 값이 갈리면 화면이 거짓 날짜를 말하게 된다.
 */
export const VISITOR_EMAIL_RETENTION_YEARS = 3

/**
 * 신고 맥락 한 줄 — 「작품 · S{시즌} E{회차} · 목차 · 유형」.
 *
 * 작품 이름이 없으면 식별자로 대신한다(번역 행이 아직 없는 작품이다). 목차가 없는 것은
 * 「모르겠음」으로 접수된 정상 상태라 그 조각만 빼고 잇는다 — 빈 자리를 남기면 화면에 뜻 없는
 * 구분점이 생긴다.
 */
export function reportSummary(report: InquiryReport | null): string {
  if (report === null) return ABSENT
  const parts: string[] = [
    report.animeTitle ?? `작품 #${report.animeId}`,
    `S${report.seasonNumber} E${report.episodeNumber}`,
  ]
  if (report.blockType !== null) parts.push(blockLabel(report.blockType))
  parts.push(reportTypeLabel(report.reportType))
  return parts.join(' · ')
}

/**
 * 화면에 그릴 제목.
 *
 * 서버의 표시 제목은 제목·요청 작품명·내용 첫 줄에서 만들어지는데, 그 셋이 모두 비면 빈
 * 문자열이 된다. 그대로 그리면 **이름 없는 링크**가 되어 누를 수도, 읽어 줄 수도 없다.
 */
export function displayTitleOf(inquiry: {
  id: number
  displayTitle: string
}): string {
  return inquiry.displayTitle.trim() === ''
    ? `#${inquiry.id}`
    : inquiry.displayTitle
}

/** 어휘 밖 값은 계약값을 그대로 보여 준다 — 서버가 유형을 늘려도 행이 죽지 않는다. */
export function reportTypeLabel(reportType: string): string {
  return REPORT_TYPE_LABELS[reportType] ?? reportType
}

/**
 * 목록의 제출자 칸.
 *
 * 회원인지 비회원인지를 먼저 말하는 것은 어드민이 그 구분으로 회신 경로를 정하기 때문이다 —
 * 회원은 계정 이메일, 비회원은 입력한 주소이고, 둘 다 없는 경우가 있다.
 */
export function submitterCell(submitter: InquirySubmitter): string {
  if (submitter.type === 'member') {
    if (submitter.uid === null) return '탈퇴한 회원'
    const name = submitter.name ?? ABSENT
    return submitter.emailVerified === false
      ? `회원 · ${name} (미인증)`
      : `회원 · ${name}`
  }
  switch (submitter.emailStatus) {
    case 'present':
      return `비회원 · ${submitter.email ?? ABSENT}`
    case 'purged':
      return '비회원 · 파기됨'
    default:
      return '비회원 · 이메일 없음'
  }
}

/** 상세의 구분 줄 — 회원이면 uid 까지 밝힌다(제출자 필터에 그대로 쓰는 값이다). */
export function submitterKind(submitter: InquirySubmitter): string {
  if (submitter.type !== 'member') return '비회원'
  if (submitter.uid === null) return '탈퇴한 회원'
  return `회원 · ${submitter.name ?? ABSENT} · uid ${submitter.uid}`
}

/** 상세의 이메일 줄 — 값과 그 값의 상태를 함께 말한다. */
export function submitterEmailLine(submitter: InquirySubmitter): string {
  if (submitter.type === 'member') {
    if (submitter.email === null) return ABSENT
    return submitter.emailVerified === true
      ? `${submitter.email} · 인증됨`
      : `${submitter.email} · 미인증`
  }
  switch (submitter.emailStatus) {
    case 'present':
      return submitter.email ?? ABSENT
    case 'purged':
      return '파기됨'
    default:
      return '미입력'
  }
}

/**
 * 상세의 보관 줄 — 이 주소를 언제까지 들고 있는가.
 *
 * 회원 이메일에는 파기 예정일이 없다. 계정이 살아 있는 동안 계속 두고, 계정이 파기되면 함께
 * 사라지기 때문이다 — 문의가 정하는 수명이 아니다.
 */
export function submitterRetentionLine(
  submitter: InquirySubmitter,
  createdAt: string,
): string | null {
  if (submitter.type === 'member') {
    return submitter.uid === null
      ? null
      : '탈퇴 후 계정이 파기되면 이메일도 함께 파기'
  }
  switch (submitter.emailStatus) {
    case 'present':
      return `접수일로부터 ${VISITOR_EMAIL_RETENTION_YEARS}년 뒤 파기 · 파기 예정 ${purgeDueDate(createdAt)}`
    case 'purged':
      return `접수일로부터 ${VISITOR_EMAIL_RETENTION_YEARS}년이 지나 파기됨`
    default:
      return null
  }
}

/**
 * 파기 예정일 — 접수일 + 보관 기간.
 *
 * 브라우저 로컬 날짜로 그린다. 서버 잡은 UTC 시각 기준이라 하루 경계에서 표시와 실제 삭제가
 * 몇 시간 어긋날 수 있는데, 예정일 표시라 그 정도는 수용한다.
 */
export function purgeDueDate(createdAt: string): string {
  const at = new Date(createdAt)
  if (Number.isNaN(at.getTime())) return createdAt
  const due = new Date(at)
  due.setFullYear(due.getFullYear() + VISITOR_EMAIL_RETENTION_YEARS)
  return formatDate(due.toISOString())
}

/**
 * 회신용 메일 링크.
 *
 * 어드민은 자기 메일 클라이언트로 답한다 — 서비스가 메일을 보내지 않는다. 제목에 표시 제목을
 * 넣어 두면 답장 스레드가 어느 문의인지 사람이 바로 안다.
 */
export function mailtoHref(email: string, displayTitle: string): string {
  const subject = encodeURIComponent(`[YRIS] ${displayTitle}`)
  return `mailto:${email}?subject=${subject}`
}

/** 화면에 그릴 이메일 — 없으면 `null`이라 mailto 링크도 그리지 않는다. */
export function replyEmailOf(submitter: InquirySubmitter): string | null {
  if (submitter.type === 'member') return submitter.email
  return submitter.emailStatus === 'present' ? submitter.email : null
}
