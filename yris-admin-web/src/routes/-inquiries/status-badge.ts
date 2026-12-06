import type { BadgeVariant } from '@astryxdesign/core'
import { INQUIRY_STATUS_LABELS, type InquiryStatus } from '@/schemas/inquiries'

/**
 * 상태 필의 색.
 *
 * 처리 흐름의 단계를 색으로 읽게 한다: 아직 손대지 않은 접수와 누가 잡고 있는 처리중이 같은
 * 계열의 옅고 진한 톤이고, 끝난 둘은 답을 보낸 완료(초록)와 보내지 않기로 한 답변 불필요(회색)로
 * 갈린다 — 목록에서 눈으로 세어야 하는 것은 「남은 일」이다.
 */
export const INQUIRY_STATUS_BADGES: Record<
  InquiryStatus,
  { label: string; variant: BadgeVariant }
> = {
  received: { label: INQUIRY_STATUS_LABELS.received, variant: 'cyan' },
  'in-progress': {
    label: INQUIRY_STATUS_LABELS['in-progress'],
    variant: 'blue',
  },
  completed: { label: INQUIRY_STATUS_LABELS.completed, variant: 'green' },
  'no-reply-needed': {
    label: INQUIRY_STATUS_LABELS['no-reply-needed'],
    variant: 'neutral',
  },
}
