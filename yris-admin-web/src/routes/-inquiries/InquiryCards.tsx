import { blockLabel } from '@/lib/block-labels'
import { Link } from '@tanstack/react-router'
import type { InquiryDetail } from '@/schemas/inquiries'
import {
  displayTitleOf,
  mailtoHref,
  replyEmailOf,
  reportTypeLabel,
  submitterEmailLine,
  submitterKind,
  submitterRetentionLine,
} from './display'
import { INQUIRY_MESSAGES } from './messages'

/**
 * 상세의 읽는 카드 셋 — 내용·신고 맥락·제출자.
 *
 * 세 카드가 답하는 질문이 다르다: 무엇을 말했는가, 어느 화면의 어느 자리인가, 누구에게 어떻게
 * 답하는가. 처리(전환) 조작은 여기 없다 — 읽는 자리와 바꾸는 자리를 섞지 않는다.
 */

/**
 * 사용자 웹 주소. 빌드 때 인라인되고, 비어 있으면 가이드 링크만 사라진다.
 *
 * 모듈 상수가 아니라 부를 때 읽는다 — 상수로 굳히면 「설정됨」과 「비어 있음」 두 갈래를 한
 * 실행 안에서 볼 수 없고, 그 두 갈래가 이 화면의 케이스다.
 */
function webBaseUrl(): string {
  return import.meta.env.VITE_WEB_BASE_URL ?? ''
}

function Card({
  title,
  children,
}: {
  title: string
  children: React.ReactNode
}) {
  return (
    <section
      aria-label={title}
      className="border-border bg-surface flex flex-col gap-3 rounded-2xl border p-5"
    >
      <h2 className="text-primary text-[15px] font-bold">{title}</h2>
      {children}
    </section>
  )
}

function Row({
  label,
  children,
}: {
  label: string
  children: React.ReactNode
}) {
  return (
    <div className="flex gap-3 text-[13px]">
      <span className="text-secondary w-[92px] shrink-0">{label}</span>
      <span className="text-primary min-w-0 flex-1">{children}</span>
    </div>
  )
}

export function ContentCard({ detail }: { detail: InquiryDetail }) {
  return (
    <Card title="내용">
      {detail.title !== null && <Row label="제목">{detail.title}</Row>}
      {detail.requestedAnimeTitle !== null && (
        <Row label="요청 작품">{detail.requestedAnimeTitle}</Row>
      )}
      {/* 줄바꿈을 보존한다 — 사용자가 문단을 나눠 쓴 그대로가 읽는 단위다. */}
      <p className="text-primary text-[13px] whitespace-pre-wrap">
        {detail.content ?? INQUIRY_MESSAGES.emptyContent}
      </p>
    </Card>
  )
}

/**
 * 신고 맥락 — 어느 작품의 어느 회차, 어느 목차인가.
 *
 * 이름과 계약값을 함께 보여 준다. 어드민이 읽는 것은 이름이지만, 파이프라인·DB 를 짚을 때 쓰는
 * 것은 계약값이라 한쪽만 두면 다른 창을 열어 옮겨야 한다.
 */
export function ReportCard({ detail }: { detail: InquiryDetail }) {
  const report = detail.report
  if (report === null) return null

  const baseUrl = webBaseUrl()
  const guideHref =
    baseUrl === ''
      ? null
      : `${baseUrl}/anime/${report.animeId}/guide/${report.seasonNumber}/${report.episodeNumber}`

  return (
    <Card title="신고 맥락">
      <Row label="작품">{animeLine(report)}</Row>
      <Row label="시즌 · 회차">
        {`시즌 ${report.seasonNumber} · ${report.episodeNumber}화`}
      </Row>
      <Row label="목차">
        {report.blockType === null
          ? '모르겠음'
          : `${blockLabel(report.blockType)} (${report.blockType})`}
      </Row>
      <Row label="신고 유형">
        {`${reportTypeLabel(report.reportType)} (${report.reportType})`}
      </Row>
      <Row label="표시 언어">{report.lang ?? '—'}</Row>
      {guideHref !== null && (
        <a
          href={guideHref}
          target="_blank"
          rel="noopener noreferrer"
          className="text-accent self-start text-[13px] underline underline-offset-4"
        >
          가이드 페이지 열기 ↗
        </a>
      )}
    </Card>
  )
}

/** 작품 줄 — 이름과 식별자를 함께 보인다. 둘 다 없으면 없다고 말한다. */
function animeLine(report: NonNullable<InquiryDetail['report']>): string {
  return report.animeTitle === null
    ? `작품 #${report.animeId}`
    : `${report.animeTitle} (animeId ${report.animeId})`
}

/**
 * 제출자 — 누구에게 어떻게 답하는가.
 *
 * 회신은 어드민의 메일 클라이언트로 한다(서비스가 메일을 보내지 않는다). 그래서 이 카드의 핵심은
 * 주소와 그 주소의 상태다: 지금 들고 있는지, 파기했는지, 애초에 없었는지.
 */
export function SubmitterCard({
  detail,
  inquiryCount,
}: {
  detail: InquiryDetail
  /** 그 회원의 문의 건수. 조회가 실패했으면 `null`이고 링크만 남는다. */
  inquiryCount: number | null
}) {
  const email = replyEmailOf(detail.submitter)
  const retention = submitterRetentionLine(detail.submitter, detail.createdAt)
  const uid = detail.submitter.uid

  return (
    <Card title="제출자">
      <Row label="구분">{submitterKind(detail.submitter)}</Row>
      <Row label="이메일">
        {submitterEmailLine(detail.submitter)}
        {email !== null && (
          <a
            href={mailtoHref(email, displayTitleOf(detail))}
            className="text-accent ml-2 underline underline-offset-4"
          >
            메일 클라이언트로 회신
          </a>
        )}
      </Row>
      {retention !== null && <Row label="보관">{retention}</Row>}
      {uid !== null && (
        <Row label="문의 이력">
          <Link
            to="/inquiries"
            search={{ submitterUid: uid, page: 1 }}
            className="text-accent underline underline-offset-4"
          >
            {inquiryCount === null
              ? '이 사용자의 문의 보기'
              : `이 사용자의 문의 ${inquiryCount}건`}
          </Link>
        </Row>
      )}
    </Card>
  )
}
