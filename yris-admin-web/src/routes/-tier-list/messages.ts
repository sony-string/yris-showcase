import { ApiError } from '@/lib/fetch-client'
import type {
  TierChatReportResolution,
  TierReportReason,
} from '@/schemas/tier-list'
import { withObjectParticle } from '../-cowatch-bots/display'

/** 티어리스트 설정 화면 문구 — 정본은 시안 AdminTier·AdminItemModal·AdminComments·AdminReports. */
export const TIER_MESSAGES = {
  title: '티어리스트 설정',
  itemsDescription:
    '모든 티어표가 같은 작품 풀을 씁니다. 순서는 티어표의 미선정 칸 순서예요.',
  boardsDescription:
    '모든 티어표를 최신순으로 봅니다. 바꾼 제목은 티어표를 다시 열 때 보이고, 주인은 그 뒤에도 다시 고칠 수 있어요.',
  commentsDescription: '모든 티어표의 댓글을 최신순으로 봅니다.',
  reportsDescription:
    '신고는 댓글별로 묶어 보여요. 처리하면 그 댓글의 신고가 모두 처리 끝으로 넘어가요.',
  chatReportsDescription:
    '채팅 신고는 메시지별로 묶어 보여요. 채팅 원문은 남지 않아 신고 때 복사한 내용만 볼 수 있고, 지울 메시지는 없어요.',
  archiveNote:
    '새 티어표와 모든 티어표의 미선정 칸에서 빠져요. 이미 줄에 올린 티어표에서는 남아요.',
  deleteNote: '모든 티어표에서 사라져요. 티어표를 다시 열 때 반영돼요.',
  addItem: '작품 추가',
  defaultTitle: '멋진 티어표로 바꾸기',
  inputTitle: '직접 입력',
  loading: '불러오는 중',
  itemsEmpty: '아직 작품이 없어요. 「작품 추가」로 첫 작품을 넣어 주세요.',
  itemsNoMatch: '조건에 맞는 작품이 없어요.',
  boardsEmpty: '조건에 맞는 티어표가 없어요.',
  commentsEmpty: '조건에 맞는 댓글이 없어요.',
  pendingEmpty: '처리할 신고가 없어요.',
  resolvedEmpty: '처리한 신고가 없어요.',
  noLink: '연결 없음',
  unnamed: '이름 없음',
  deletedComment: '삭제된 댓글입니다',
  deleted: '삭제됨',
  reply: '답글',
  loadMore: '더 보기',
  orderFailed: '순서를 저장하지 못했어요. 저장된 순서로 되돌렸어요.',
  orderMismatch:
    '그사이 작품 풀이 바뀌어 순서를 저장하지 못했어요. 새 목록에서 다시 옮겨 주세요.',
  commandFailed: '처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.',
  guideNote:
    '가져온 제목·포스터는 복사본이에요. 가이드 작품이 바뀌어도 따라가지 않아요.',
} as const

export const REASON_LABELS: Record<TierReportReason, string> = {
  ABUSE: '욕설·분쟁',
  SPOILER: '스포일러',
  ADVERTISING: '광고',
  FLOOD: '도배',
  OTHER: '기타',
}

export const CHAT_RESOLUTION_LABELS: Record<TierChatReportResolution, string> =
  {
    DISMISSED: '문제 없음',
    CONFIRMED: '위반 확인',
  }

export function deleteItemConfirm(title: string) {
  return {
    title: `${withObjectParticle(title)} 삭제할까요?`,
    description: `${TIER_MESSAGES.deleteNote} 되돌릴 수 없어요.`,
    confirmLabel: '삭제',
    destructive: true,
  }
}

export const DELETE_COMMENT_CONFIRM = {
  title: '이 댓글을 삭제할까요?',
  description:
    '티어표를 다시 불러올 때 「삭제된 댓글입니다」로 바뀌고, 처리 대기 신고가 있으면 함께 처리 끝으로 넘어가요. 되돌릴 수 없어요.',
  confirmLabel: '삭제',
  destructive: true,
}

export function defaultTitleConfirm(title: string) {
  return {
    title: '이 티어표 제목을 바꿀까요?',
    description: `「${title}」 제목이 「멋진 티어표」 뒤에 번호를 붙인 제목으로 바뀌어요. 보고 있는 화면에는 다시 열 때 반영되고, 주인은 그 뒤에도 다시 고칠 수 있어요.`,
    confirmLabel: '바꾸기',
  }
}

export function deleteBoardConfirm(title: string) {
  return {
    title: '이 티어표를 삭제할까요?',
    description: `「${title}」 티어표가 목록과 링크에서 사라져요. 보고 있는 화면에는 다시 열 때 반영되고, 댓글과 신고는 어드민 탭에 남아요. 되돌릴 수 없어요.`,
    confirmLabel: '삭제',
    destructive: true,
  }
}

export function boardDeletedText(title: string) {
  return `「${title}」 티어표를 삭제했어요.`
}

/** 제목을 바꾼 뒤 화면 배너 — 새 제목 뒤에 조사를 붙이지 않는다(번호·영문으로 끝나는 제목이 많다). */
export function renamedText(from: string, to: string) {
  return `「${from}」 티어표를 「${to}」 제목으로 바꿨어요.`
}

export const DELETE_REPORTED_CONFIRM = {
  title: '이 댓글을 삭제할까요?',
  description:
    '이 댓글의 처리 대기 신고가 모두 처리 끝으로 넘어가요. 되돌릴 수 없어요.',
  confirmLabel: '댓글 삭제',
  destructive: true,
}

export function orderFailureText(error: unknown) {
  return error instanceof ApiError && error.type === 'order-mismatch'
    ? TIER_MESSAGES.orderMismatch
    : TIER_MESSAGES.orderFailed
}

/** 작품을 만들었는데 포스터만 못 올렸다 — 창은 닫혔다. 다시 만들면 같은 작품이 둘이 된다. */
export function posterFailedText(title: string) {
  return `「${title}」 작품은 추가했지만 포스터를 올리지 못했어요. 「수정」에서 다시 골라 주세요.`
}

/**
 * 창 안 실패 — 사라진 가이드 작품·티어표만 따로 말한다. 제목은 화면이 먼저 거르므로 `invalid-request`는
 * 다른 형식 위반이다(서버가 Spring 4xx도 이 슬러그로 낸다).
 */
export function saveFailureText(error: unknown) {
  const type = error instanceof ApiError ? error.type : null
  if (type === 'invalid-request') return '입력값을 확인해 주세요.'
  if (type === 'anime-not-found') {
    return '가져온 가이드 작품을 찾지 못했어요. 연결을 해제하고 다시 추가해 주세요.'
  }
  if (type === 'tier-board-not-found') {
    return '티어표를 찾지 못했어요. 창을 닫고 목록을 다시 확인해 주세요.'
  }
  return '저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.'
}
