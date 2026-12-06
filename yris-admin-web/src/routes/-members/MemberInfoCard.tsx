import type { ReactNode } from 'react'
import { Badge } from '@astryxdesign/core'
import { formatDate } from '@/lib/format-timestamp'
import type { MemberDetail } from '@/schemas/members'
import { MEMBER_MESSAGES, codeText, providerLabel } from './messages'
import { CARD } from './ui'

/**
 * 회원 정보 카드 — US-2.1 표 「보임」 여섯 항목만(SD-3 · SC-3).
 *
 * 응답 스키마가 strict라 그 밖의 항목은 여기까지 오지 못한다. 이 카드도 받은 값을 통째로 펼치지
 * 않고 여섯 칸을 손으로 고른다 — 두 겹이어야 한쪽이 느슨해져도 화면에 새지 않는다.
 */
export function MemberInfoCard({ detail }: { detail: MemberDetail }) {
  return (
    <section
      aria-label={MEMBER_MESSAGES.infoCard}
      className={`${CARD} gap-3 px-6 py-5`}
    >
      <h2 className="text-primary text-[15px] font-bold">
        {MEMBER_MESSAGES.infoCard}
      </h2>
      <dl className="flex flex-col">
        <Row label={MEMBER_MESSAGES.infoUid}>{detail.uid}</Row>
        <Row label={MEMBER_MESSAGES.infoNickname}>{detail.nickname}</Row>
        <Row label={MEMBER_MESSAGES.infoCode}>
          {codeText(detail.nicknameCode)}
        </Row>
        <Row label={MEMBER_MESSAGES.infoJoinedAt}>
          {formatDate(detail.joinedAt)}
        </Row>
        <Row label={MEMBER_MESSAGES.infoProvider}>
          {providerLabel(detail.provider)}
        </Row>
        <Row label={MEMBER_MESSAGES.infoEmail}>
          <span className="flex flex-wrap items-center gap-2">
            <span>{detail.email}</span>
            <Badge
              variant={detail.emailVerified ? 'success' : 'neutral'}
              label={
                detail.emailVerified
                  ? MEMBER_MESSAGES.verified
                  : MEMBER_MESSAGES.unverified
              }
            />
          </span>
        </Row>
      </dl>
    </section>
  )
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="border-border flex items-center gap-3 border-t py-2.5 text-[12px] first:border-t-0">
      <dt className="text-secondary w-[96px] shrink-0 text-[11px]">{label}</dt>
      <dd className="text-primary min-w-0 flex-1 break-all">{children}</dd>
    </div>
  )
}
