import type { Provider } from '@/lib/cowatch-links'
import { ApiError } from '@/lib/fetch-client'
import { DEFAULT_PROVIDER, OTT_LABEL, linkName } from './ott'

/**
 * 봇 방 화면 문구 (SPEC-FDH-307-admin-fe §3.6 문구 표 · §3.7 오류 → 표시). 봇 추가 ① 계정 고르기·실행 창
 * 제목과 본문·계정 거절 글은 SPEC-FDH-336-admin-fe §3.6 문구 표·거절 표다.
 *
 * 화면 글의 정본은 SPEC 문구 표다(시안 글을 따르되 2026-10-21 택일로 바뀐 글을 더함). 화면 글에 문서
 * 키(`SD-n`)와 시안 프레임 번호를 넣지 않는다. 오류는 `type` 슬러그와 확장 칸으로만 가르고 서버
 * `detail`은 그리지 않는다.
 */
export const BOT_MESSAGES = {
  menuLabel: '봇 방',
  menuDescription: '로비 공개방 상시 운영',

  /* 목록 */
  listTitle: '봇 방',
  listDescription:
    '넷플릭스 없이 시계로 회차를 진행하는 방장 봇이 로비에 공개방을 열어 둡니다. 봇 하나가 봇 계정 하나로 방 하나를 맡아요.',
  refresh: '새로고침',
  addBot: '봇 추가',
  manage: '관리',
  run: '실행',
  stop: '중지',
  countNoticeTitle: '봇도 시청 인원 1명으로 세요',
  countNoticeBody:
    '로비의 시청 인원, 메인 「지금 가장 많이 보는 방」, Datadog·Slack 지표에 봇이 들어가요.',
  listFoot:
    '「실행」은 실행 창을, 「중지」는 확인 창을 거쳐요. 봇은 1회용이라 끝난 봇은 아무도 다시 띄우지 않고, 「실행」을 누르면 같은 계정과 남은 설정으로 다시 돌아요. 봇 설정·상태·기록은 모두 봇 서버가 메모리에 들고 있고, 화면이 20초마다 또는 「새로고침」으로 받아와요. DB에 적지 않아서 봇 서버가 다시 시작되면 목록이 통째로 비고, 봇 추가부터 다시 해요. 봇 이름이나 「관리」를 누르면 상세로 가요.',
  columns: {
    bot: '봇',
    title: '작품 · 회차 범위',
    roomTitle: '방 제목',
    status: '상태',
    position: '지금 회차 · 위치',
    viewers: '시청',
    lastReport: '마지막 보고',
    run: '실행',
    manage: '관리',
  },
  emptyTitle: '아직 봇이 없어요',
  emptyBody: [
    '봇이 공개방을 열고 방장으로 회차를 진행해요. 넷플릭스는 틀지 않고, 시계로 계산한 재생 위치를 보내요.',
    '로비에 열린 방이 없어 비어 보일 때 실행해 두세요.',
    '봇 서버가 다시 시작되면 목록이 비어요. 봇 추가로 다시 실행해 주세요.',
  ],
  emptyHint:
    '「봇 계정」에서 만든 계정이 하나 필요해요. 방 하나에 계정 하나예요.',
  noNickname: '닉네임 없음',
  opening: '새 방을 여는 중',

  /* 연결 실패·조회 실패·404 */
  unreachable: '봇 서버에 연결할 수 없어요',
  listLoadFailed: '봇 목록을 불러오지 못했어요',
  detailLoadFailed: '봇 정보를 불러오지 못했어요',
  eventsLoadFailed: '최근 기록을 불러오지 못했어요',
  retry: '다시 시도',
  refetchFailed: '최신 상태를 받지 못했어요. 마지막으로 받은 값이에요.',
  botNotFound: '봇을 찾을 수 없어요. 지웠거나 봇 서버가 다시 시작됐어요.',
  backToList: '봇 방 목록으로',
  loading: '불러오는 중…',

  /* 중지 확인 */
  stopConfirmBody:
    '방을 바로 닫는 기능은 없어요. 아무도 없으면 60초 뒤 닫히고, 시청자가 있으면 60초 뒤 방장이 그 사람에게 넘어가요. 중지한 봇은 끝나요. 다시 돌리려면 「실행」을 눌러요.',
  cancel: '취소',

  /* 실행 창(SPEC-FDH-336-admin-fe §3.6) */
  runDialogBody:
    '같은 봇 계정과 설정으로 시작 회차부터 새 방을 열어요. 토큰은 어드민 서버가 core에서 새로 받아 봇 서버에 넘겨요.',

  /* 봇 추가 */
  addTitle: '봇 추가',
  addDescription:
    '봇 계정을 고르고, 봇이 열 방을 정해요. 봇 하나가 계정 하나로 방 하나를 맡아요.',
  stepAccountName: '계정 고르기',
  stepAccountHint: '시스템 계정 선택',
  stepSettingsName: '방 설정',
  stepSettingsHint: '작품 · 회차 범위 · 방 제목',

  /* 봇 추가 ① 계정 고르기(SPEC-FDH-336-admin-fe §3.6) */
  pickerTitle: '계정 고르기',
  pickerBody:
    '「봇 계정」에서 만든 시스템 계정 중 하나를 골라요. 봇이 쓰는 계정은 그 봇이 꺼져 있어도 고를 수 없어요(계정 하나 = 봇 하나 = 방 하나).',
  pickerListLabel: '시스템 계정',
  pickedTag: '이 계정으로 방을 열어요',
  blockedTag: '다른 봇이 쓰는 중',
  pickerFoot:
    '「다음」을 누르면 방 설정으로 가요. 토큰은 「실행」 때 어드민 서버가 core에서 받아 봇 서버에 넘기고, 어디에도 보관하지 않아요.',
  next: '다음',
  pickerAsideTitle: '계정이 없으면 「봇 계정」에서 만들어요',
  pickerAsideBody:
    '닉네임만 넣으면 식별 코드가 자동으로 붙어요. 여기선 이미 만든 계정을 고르기만 해요. 봇이 쓰는 계정은 그 봇을 지워야 고를 수 있어요.',
  systemAccountTitle: '시스템 계정이란',
  systemAccountLines: [
    '「봇 계정」에서 닉네임만으로 만드는 비회원 계정이에요',
    '닉네임 #식별 코드가 로비에 방장 이름으로 보여요',
    '계정 하나 = 방 하나. 방을 더 열려면 계정을 더 만들어요',
    '회원이 아니라 약관 재동의로 끝나지 않아요',
  ],
  noAccountsTitle: '아직 봇 계정이 없어요',
  noAccountsBody: '「봇 계정」에서 닉네임만 넣어 먼저 만들어 주세요.',
  toBotAccounts: '봇 계정으로',
  noPickable:
    '고를 수 있는 계정이 없어요. 「봇 계정」에서 새로 만들거나 쓰지 않는 봇을 지워 주세요.',
  pickerUnreachable: '봇 서버에 연결할 수 없어 지금은 고를 수 없어요',
  accountsLoadFailed: '봇 계정을 불러오지 못했어요',
  accountReturnTitle: '이미 다른 봇이 쓰는 계정이에요',
  accountReturnBody:
    '계정 하나는 봇 하나만 쓸 수 있어요. 다른 계정을 골라 주세요.',
  systemAccountPill: '시스템 계정',
  deletedAccountPill: '지워진 계정',

  back: '이전',
  leaveAddTitle: '봇 추가를 그만둘까요?',
  leaveAddBody: '입력한 방 설정이 사라져요.',
  leaveAddLabel: '나가기',

  /* 방 설정 폼 */
  settingsCardTitle: '방 설정',
  accountLabel: '봇 계정',
  accountFixed: '봇 계정은 바꿀 수 없어요',
  titleLabel: '작품',
  titleSearchLabel: '같이보기 작품 검색',
  titleSearch: '검색',
  titleChange: '바꾸기',
  titleSelect: '선택',
  titleNoResult: '공개된 같이보기 작품이 없어요',
  rangeLabel: '회차 범위',
  startLabel: '시작 회차',
  endLabel: '끝 회차',
  unlinkedSuffix: ' (링크 없음)',
  roomTitleLabel: '방 제목',
  roomTitleHelpAdd:
    '로비에 보이는 방 제목이에요. 1~50자, 금칙어가 있으면 실행할 때 거절돼요.',
  roomTitleHelpEdit:
    '로비에 보이는 방 제목이에요. 1~50자, 금칙어가 있으면 저장할 때 거절돼요.',
  reopenLabel: '마지막 화가 끝나면 같은 설정으로 다시 열기',
  reopenHelp: '끄면 마지막 화가 끝난 뒤 봇이 끝나요',
  waitNoticeTitle: '대기 안내 채팅',
  waitLeadLabel: '몇 초 전에 보낼까요',
  waitLeadUnit: '초',
  waitLeadRange: '10~600초',
  nextNoticeLabel: '다음 화 안내',
  finalNoticeLabel: '마지막 화 안내',
  noticeEmptyHint: '비우면 보내지 않아요',
  endTrimLabel: '회차 끝 앞당기기(초)',

  /* 칸 오류 */
  pickTitleFirst: '작품을 먼저 골라 주세요.',
  rangeReversed: '끝 회차가 시작 회차보다 앞이에요.',
  roomTitleLength: '방 제목은 1~50자예요.',
  badChars: '줄 바꿈이나 보이지 않는 문자는 쓸 수 없어요.',
  endTrimInvalid: '0~180 사이 정수(초)로 넣어 주세요.',
  waitLeadInvalid: '10~600 사이 정수(초)로 넣어 주세요.',
  noticeTooLong: '안내 문구는 200자까지예요.',
  titleLoadFailed: '작품 회차를 불러오지 못했어요',

  /* 한 바퀴 요약 */
  summaryTitle: '한 바퀴 요약',
  summaryRows: {
    playable: '도는 회차',
    skipped: '링크 없어 건너뜀',
    length: '화당 길이',
    total: '한 바퀴',
    waitNotice: '대기 안내',
  },
  summaryNote2:
    '방장 1명당 방 1개라 이 봇은 이 방만 열어요. 「실행」을 누르면 바로 방을 열어요. 설정은 봇 서버에만 있어서 봇 서버가 다시 시작되면 봇 추가부터 다시 해요.',
  noticeNotSent: '보내지 않음',

  /* 상세 */
  reopenOnText: '마지막 화가 끝나면 같은 설정으로 다시 열기',
  reopenOffText: '마지막 화가 끝나면 봇 종료',
  changeSettings: '설정 바꾸기',
  pendingConfig:
    '바뀐 설정은 새 방부터 써요. 지금 방은 바꾸기 전 설정으로 끝까지 가요.',
  currentRoom: '지금 방',
  currentEpisode: '지금 회차',
  lobbyLink: '로비에서 보기 ↗',
  noRoom: '방 없음',
  noRoomOff: '꺼져 있어요. 「실행」하면 시작 회차부터 새 방을 열어요.',
  statusCard: '상태',
  statusRows: {
    viewers: '시청 인원',
    round: '한 바퀴 진행',
    login: '로그인',
    endReason: '종료 사유',
    connection: '연결',
  },
  includesBot: '봇 포함',
  loginOk: '정상',
  connected: '연결됨',
  reconnecting: '다시 붙는 중',
  ended: '끝남',
  noDisconnectToday: '오늘 끊김 없음',
  accountCard: '봇 계정',
  deleteBot: '봇 지우기',
  deleteHelpRunning:
    '지우기는 꺼진 봇만 할 수 있어요. 설정과 기록도 함께 지워져요.',
  deleteHelpOff: '지우면 설정과 기록이 함께 지워져요.',
  deleteConfirmBody:
    '봇 서버에서 이 봇의 설정과 최근 기록이 지워져요. 봇 계정은 그대로예요.',
  deleteConfirmLabel: '지우기',
  waitNoticeWhen: '보내는 때',
  waitNoticeNext: '다음 화',
  waitNoticeFinal: '마지막 화',
  eventsTitle: '최근 기록',
  eventsAside: '봇 서버 메모리 · 최신순 · 최근 200건',
  eventsEmpty: '기록이 없어요',
  eventColumns: { at: '시각', kind: '일', body: '내용' },

  /* 설정 바꾸기 */
  applyTitle: '적용 시점',
  applyNextRound: '지금 방이 끝난 뒤 다음 바퀴부터',
  applyRestartNow: '지금 방을 닫고 새로 열기',
  applyRestartNowLead: '방을 바로 닫는 기능이 없어 새 방은 60초쯤 뒤에 열려요.',
  applyRestartNowTail: '봇 프로세스는 그대로예요.',
  noOtherViewers:
    '지금 방에 다른 시청자가 없어요. 방은 아무도 없으면 60초 뒤 닫혀요.',
  changesTitle: '바뀌는 점',
  noChanges: '바뀐 것이 없어요',
  changed: '바뀜',
  titleChangeNote: '작품을 바꾸면 회차 범위를 다시 골라야 해요.',
  save: '저장',
  reopenChangeLabel: '다시 열기',
  endTrimChangeLabel: '앞당김',
  waitLeadChangeLabel: '대기 안내 시점',
  providerChangeLabel: OTT_LABEL,
  on: '켬',
  off: '끔',

  unknown: '알 수 없음',
} as const

/**
 * 봇 러닝타임 설명 셋 — 봇 OTT를 따른다(SPEC-FDH-409-admin §3.11, SD-30). 넷플릭스는 저장 길이(TMDB 분 +
 * 2분) 기준 글 그대로, TVING은 TVING 회차 정보의 초 값(SD-16) 기준 글이다. 봇 기본값은 OTT와 상관없이
 * 그대로이고 알맞은 값은 어드민이 고른다(SD-25).
 */
export const RUNTIME_BASIS_TEXT: Record<
  Provider,
  {
    /** 한 바퀴 요약 카드 아래 첫 줄. */
    summaryNote: string
    /** 「대기 안내 채팅」 설명 끝 문장(`waitNoticeHelpText`). */
    waitNoticeReason: string
    /** 고급 카드 접힌 줄 끝(`advancedSummaryText`). */
    advancedHelp: string
  }
> = {
  NETFLIX: {
    summaryNote:
      '러닝타임은 TMDB에 2분을 더한 추정치예요. 실제보다 1~2분 길어서 시청자는 회차 끝에서 잠깐 기다려요.',
    waitNoticeReason:
      '저장 러닝타임이 실제보다 1~2분 길어 시청자 화면이 먼저 멈추기 때문이에요.',
    advancedHelp: '저장 러닝타임이 실제보다 길면 늘려요',
  },
  // TVING 길이는 TVING 회차 정보의 초 값이다(SD-16). 알맞은 값은 어드민이 고른다(SD-25·SD-30).
  TVING: {
    summaryNote: '러닝타임은 TVING 회차 정보의 초 값이에요.',
    waitNoticeReason:
      'TVING 러닝타임은 TVING 회차 정보의 초 값이라 실제보다 길지 않아요.',
    advancedHelp: 'TVING은 보통 앞당김을 0초로 둬요',
  },
  // 쿠팡플레이 길이도 회차 정보의 초 값이다(TVING과 같은 꼴, cowatch-extension#66).
  COUPANG_PLAY: {
    summaryNote: '러닝타임은 쿠팡플레이 회차 정보의 초 값이에요.',
    waitNoticeReason:
      '쿠팡플레이 러닝타임은 쿠팡플레이 회차 정보의 초 값이라 실제보다 길지 않아요.',
    advancedHelp: '쿠팡플레이는 보통 앞당김을 0초로 둬요',
  },
}

/* ─────────────── 문구 함수 ─────────────── */

export function countChipText(total: number, running: number | null): string {
  return total === 0 ? '봇 0개' : `운영 중 ${running ?? 0}`
}

export function toolbarText(total: number, running: number | null): string {
  return `봇 ${total}개 · 운영 중 ${running ?? 0}`
}

export function botServerStartedText(shortTime: string): string {
  return `봇 서버 ${shortTime} 시작`
}

/** 작품 칸 도움말 — 링크 수는 고른 OTT 기준(「… · TVING 링크 45 / 47」). */
export function titleHelpText(
  seasons: number,
  episodes: number,
  links: number,
  provider: Provider,
): string {
  return `같이보기에 공개된 작품만 고를 수 있어요 · ${seasons}시즌 ${episodes}화 · ${linkName(provider)} ${links} / ${episodes}`
}

/** 회차 범위 도움말 — 봇 추가는 「실행할 수」, 설정 바꾸기는 「저장할 수」. */
export function rangeHelpText(
  mode: 'add' | 'edit',
  provider: Provider,
): string {
  const action = mode === 'add' ? '실행할' : '저장할'
  return `${linkName(provider)}가 없는 회차는 서버와 같이 건너뛰어요. 시작 회차에 링크가 없으면 ${action} 수 없어요.`
}

/** 시작 회차 칸 오류 — 화면 검사와 422 `START_EPISODE_UNLINKED`가 같은 글이다. */
export function startUnlinkedText(provider: Provider): string {
  return `시작 회차에 ${linkName(provider)}가 없어요.`
}

export function advancedSummaryText(
  endTrimSec: number,
  provider: Provider,
): string {
  return `고급 · 회차 끝 앞당기기 ${endTrimSec}초 · ${RUNTIME_BASIS_TEXT[provider].advancedHelp}`
}

/** 대기 안내 초 범위와 글 길이 상한(코드 포인트) — admin-be §3.2와 같다. */
export const MIN_WAIT_LEAD_SEC = 10
export const MAX_WAIT_LEAD_SEC = 600
export const MAX_NOTICE_TEXT_LENGTH = 200
export const MAX_ROOM_TITLE_LENGTH = 50

/** 「대기 안내 채팅」 설명 — 초 칸이 정수가 아니면(입력 중) 「몇 초」. */
export function waitNoticeHelpText(
  leadSec: number | null,
  provider: Provider,
): string {
  return `봇이 다음 화로 넘기기 ${leadSec === null ? '몇 ' : leadSec}초 전에 방 채팅으로 보내요. ${RUNTIME_BASIS_TEXT[provider].waitNoticeReason}`
}

export function noticeCounterText(length: number): string {
  return `${length} / ${MAX_NOTICE_TEXT_LENGTH}`
}

export function roomTitleCounterText(length: number): string {
  return `${length} / ${MAX_ROOM_TITLE_LENGTH}`
}

/**
 * 대기 안내 기본 문구 — 다음 화·켬 문구는 서버 기본값과 같은 글(admin-be §3.3), 끔 문구는 화면 전용.
 * 마지막 화 문구는 「다시 열기」에 따라 둘 중 하나다(`settings-draft.ts` `withReopen`).
 */
export const WAIT_NOTICE_DEFAULTS = {
  leadSec: 120,
  nextEpisodeText: '곧 다음 화가 시작돼요. 잠시만 기다려 주세요!',
  finalEpisodeTextReopen:
    '마지막 화예요. 곧 방이 닫히고 로비에 처음부터 새 방이 열려요.',
  finalEpisodeTextClose:
    '마지막 화예요. 곧 방이 닫혀요. 함께 봐 주셔서 고마워요!',
} as const

export function missingRuntimeText(count: number): string {
  return `러닝타임 없는 회차 ${count}화는 24분으로 쳐요`
}

/** ① 목록 머리 개수 줄 — 「6개 · 고를 수 있는 계정 2」. */
export function pickerCountText(total: number, pickable: number): string {
  return `${total}개 · 고를 수 있는 계정 ${pickable}`
}

/** ① 행 아래 줄 — 「{쓰는 봇 글} · 만든 날 {MM-DD}」. */
export function pickerRowDescription(usingBot: string, made: string): string {
  return `${usingBot} · 만든 날 ${made}`
}

export function staleReportText(minutes: number): string {
  return `봇 상태 보고가 1분 넘게 없어요 · 마지막 보고 ${minutes}분 전`
}

export function stopConfirmTitle(nameWithParticle: string): string {
  return `${nameWithParticle} 중지할까요?`
}

/** 중지 확인 작은 줄 — `RUNNING`+`progress`만. */
export function stopConfirmRoomLine(
  roomTitle: string,
  episode: string,
  viewers: number,
): string {
  return `지금 「${roomTitle}」 ${episode} · 시청 ${viewers}명(봇 포함)`
}

export function deleteConfirmTitle(nameWithParticle: string): string {
  return `${nameWithParticle} 지울까요?`
}

/** 실행 창 제목 — 「체인소봇을 실행할까요?」(SPEC-FDH-336-admin-fe §3.6). */
export function runDialogTitle(nameWithParticle: string): string {
  return `${nameWithParticle} 실행할까요?`
}

export function runDialogSubtitle(
  account: string,
  title: string,
  range: string,
): string {
  return `${account} · ${title} ${range}`
}

export function endBannerTitle(reasonName: string | null): string {
  return reasonName === null ? '봇이 끝났어요' : `봇이 끝났어요 · ${reasonName}`
}

export function nextEpisodeRemainingText(
  episode: string,
  remaining: string,
): string {
  return `다음 화 ${episode}까지 ${remaining}`
}

export function finalEpisodeRemainingText(remaining: string): string {
  return `마지막 화 · 끝까지 ${remaining}`
}

export function roomMetaText(openedAt: string, roomId: string): string {
  return `공개방 · ${openedAt}에 열림 · 방 ${roomId}`
}

export function roundSubText(openedAt: string): string {
  return `이번 바퀴 ${openedAt}부터`
}

export function lastReportText(relative: string): string {
  return `마지막 보고 ${relative}`
}

export function disconnectsTodayText(count: number): string {
  return count === 0 ? BOT_MESSAGES.noDisconnectToday : `오늘 끊김 ${count}번`
}

export function runTimeText(isRunning: boolean, at: string): string {
  return isRunning ? `이번 실행 ${at}` : `마지막 실행 ${at}`
}

export function settingsDescriptionText(
  account: string,
  room: { roomTitle: string; episode: string } | null,
): string {
  return room === null
    ? account
    : `${account} · 지금 방 「${room.roomTitle}」 ${room.episode}. 바뀐 설정을 언제부터 쓸지 골라요.`
}

export function applyNextRoundHelp(currentEnd: string): string {
  return `지금 방은 ${currentEnd}까지 그대로 가요. 바뀐 설정은 새로 여는 방부터 써요.`
}

/**
 * 「지금 방을 닫고 새로 열기」 설명 — 시청자 문장은 봇을 뺀 수(`viewerCount − 1`)로 고른다. `progress`가
 * 없으면 문장 없음. 끝 문장 「봇 프로세스는 그대로예요.」는 늘 붙는다.
 */
export function applyRestartNowHelp(viewerCount: number | null): string {
  const parts: string[] = [BOT_MESSAGES.applyRestartNowLead]
  if (viewerCount !== null) {
    const others = Math.max(0, viewerCount - 1)
    parts.push(
      others === 0
        ? BOT_MESSAGES.noOtherViewers
        : `지금 시청자 ${others}명에게는 방장이 넘어가요.`,
    )
  }
  parts.push(BOT_MESSAGES.applyRestartNowTail)
  return parts.join(' ')
}

export function roomTitleChangeText(before: string, after: string): string {
  return `방 제목: ${before} → ${after}`
}

export function receivedText(seconds: number): string {
  const unit =
    seconds > 60 ? `${Math.floor(seconds / 60)}분` : `${Math.max(0, seconds)}초`
  return `${unit} 전 받음 · 20초마다 자동`
}

/* ─────────────── 오류 → 표시 (§3.7) ─────────────── */

/** 배너 한 칸 — 제목과 본문. */
export interface BotNotice {
  title: string
  body?: string
}

export function slugOf(error: unknown): string | null {
  return error instanceof ApiError ? error.type : null
}

export function extensionOf(error: unknown, key: string): unknown {
  return error instanceof ApiError ? error.body?.[key] : undefined
}

/**
 * 실행 실패 글 — SPEC-FDH-307-admin-fe §3.7 실행 실패 표와 SPEC-FDH-336-admin-fe §3.6 거절 표(계정 오류·503).
 * `run-errors.ts`가 어느 글을 어디에 둘지 정한다. 봇 추가 ②는 바닥 배너, 실행 창은 창 안 배너다.
 *
 * 503 `bot-server-unavailable`은 감독 시간 초과를 포함해 봇이 생겼거나 돌 수 있다 — 그래서 「만들지
 * 않았어요」·「실행하지 않았어요」를 쓰지 않는다(ARCH-FDH-307 §5 ① 503 행·§7).
 */
export const RUN_NOTICES = {
  accountDeletedAdd: {
    title: '계정이 지워졌어요',
    body: '고른 계정이 「봇 계정」에서 지워져 봇을 만들지 않았어요. 「이전」으로 돌아가 다른 계정을 골라 주세요.',
  },
  accountDeletedDialog: {
    title: '계정이 지워졌어요',
    body: '이 봇의 계정이 「봇 계정」에서 지워져 실행하지 않았어요. 이 봇을 지우고 다른 계정으로 봇 추가를 해 주세요.',
  },
  upstreamAdd: {
    title: '지금 처리할 수 없어요',
    body: '계정·작품 정보나 토큰을 받지 못해 봇을 만들지 않았어요. 설정은 그대로예요. 잠시 뒤 「실행」을 다시 눌러 주세요. 자동으로 다시 시도하지 않아요.',
  },
  upstreamDialog: {
    title: '지금 처리할 수 없어요',
    body: '계정 정보나 토큰을 받지 못해 실행하지 않았어요. 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
  },
  botServerAdd: {
    title: '봇 서버에 연결할 수 없어요',
    body: '봇이 만들어졌는지 알 수 없어요. 목록에 이 봇이 생겼는지 먼저 확인하고, 없으면 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
  },
  botServerDialog: {
    title: '봇 서버에 연결할 수 없어요',
    body: '봇이 실행됐는지 알 수 없어요. 상세에서 확인하고, 꺼져 있으면 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
  },
  invalidRequest: { title: '입력값을 확인해 주세요' },
  running: { title: '이미 실행 중이에요' },
  notFound: {
    title: '봇을 찾을 수 없어요',
    body: '지웠거나 봇 서버가 다시 시작됐어요.',
  },
  unknownAdd: {
    title: '실행 결과를 확인하지 못했어요',
    body: '목록에 이 봇이 생겼는지 먼저 확인하고, 없으면 다시 실행해 주세요.',
  },
  unknownDialog: {
    title: '실행 결과를 확인하지 못했어요',
    body: '봇이 실행됐는지 상세에서 확인하고, 꺼져 있으면 다시 실행해 주세요.',
  },
} as const satisfies Record<string, BotNotice>

/* ─────────────── 명령 실패 (중지·설정 바꾸기·지우기) ─────────────── */

export type CommandKind = 'stop' | 'settings' | 'delete'

const UNAVAILABLE_TEXT: Record<CommandKind, string> = {
  stop: '봇 서버에 연결할 수 없어 중지하지 못했어요. 잠시 뒤 다시 시도해 주세요.',
  settings:
    '봇 서버에 연결할 수 없어 바꾸지 못했어요. 잠시 뒤 다시 시도해 주세요.',
  delete:
    '봇 서버에 연결할 수 없어 지우지 못했어요. 잠시 뒤 다시 시도해 주세요.',
}

export type CommandFailure =
  /** 배너 한 줄. `refetch`면 그 봇·목록을 다시 받는다. */
  | { place: 'banner'; text: string; refetch: boolean }
  /** 설정 바꾸기 404 — 404 안내 화면. */
  | { place: 'not-found' }
  /** 설정 바꾸기 422 — 칸 오류(칸을 모르면 폼 위 배너). */
  | { place: 'field'; field: SettingsField; text: string }

const UNKNOWN_RESULT =
  '처리 결과를 확인하지 못했어요. 다시 받은 상태를 확인해 주세요.'

/**
 * §3.7 명령 실패 표. 표의 「오지 않음」 칸은 「그 밖」 행으로 떨어진다. `provider`는 설정 바꾸기 422 글
 * (「시작 회차에 {OTT} 링크가 없어요.」)에만 쓴다 — 중지·지우기는 넘기지 않는다.
 */
export function classifyCommandFailure(
  error: unknown,
  kind: CommandKind,
  provider: Provider = DEFAULT_PROVIDER,
): CommandFailure {
  switch (slugOf(error)) {
    case 'bot-server-unavailable':
      return { place: 'banner', text: UNAVAILABLE_TEXT[kind], refetch: false }
    case 'upstream-unavailable':
      return {
        place: 'banner',
        text: '지금 처리할 수 없어요. 잠시 뒤 다시 시도해 주세요.',
        refetch: false,
      }
    case 'cowatch-bot-not-found':
      return kind === 'settings'
        ? { place: 'not-found' }
        : { place: 'banner', text: BOT_MESSAGES.botNotFound, refetch: true }
    case 'cowatch-bot-running':
      if (kind === 'delete') {
        return {
          place: 'banner',
          text: '돌고 있는 봇은 지울 수 없어요. 먼저 중지해 주세요.',
          refetch: true,
        }
      }
      break
    case 'cowatch-bot-settings-invalid':
      if (kind === 'settings') return settingsInvalidFailure(error, provider)
      break
    case 'invalid-request':
      return { place: 'banner', text: FORM_CHECK, refetch: false }
  }
  return { place: 'banner', text: UNKNOWN_RESULT, refetch: true }
}

/* ─────────────── `field`·`reason` 매핑 ─────────────── */

/** 설정 칸 — 서버 `field` 이름과 같다. */
export type SettingsField =
  | 'cowatchTitleId'
  | 'startCowatchEpisodeId'
  | 'endCowatchEpisodeId'
  | 'roomTitle'
  | 'endTrimSec'
  | 'waitNotice.leadSec'
  | 'waitNotice.nextEpisodeText'
  | 'waitNotice.finalEpisodeText'

const SETTINGS_FIELDS: readonly string[] = [
  'cowatchTitleId',
  'startCowatchEpisodeId',
  'endCowatchEpisodeId',
  'roomTitle',
  'endTrimSec',
  'waitNotice.leadSec',
  'waitNotice.nextEpisodeText',
  'waitNotice.finalEpisodeText',
] satisfies readonly SettingsField[]

export function isSettingsField(value: unknown): value is SettingsField {
  return typeof value === 'string' && SETTINGS_FIELDS.includes(value)
}

/**
 * 422 `reason` → 글(§3.7). 위에 없는 사유는 「이 값은 쓸 수 없어요.」. `START_EPISODE_UNLINKED`는 고른 OTT
 * 이름이 들어가 `reasonText`가 따로 만든다.
 */
const REASON_TEXT: Record<string, string> = {
  TITLE_NOT_PUBLISHED: '공개되지 않은 작품이에요. 다른 작품을 골라 주세요.',
  EPISODE_NOT_IN_TITLE: '이 작품의 회차가 아니에요. 작품을 다시 골라 주세요.',
  RANGE_REVERSED: BOT_MESSAGES.rangeReversed,
  ROOM_TITLE_LENGTH: BOT_MESSAGES.roomTitleLength,
  ROOM_TITLE_CHARS: BOT_MESSAGES.badChars,
  NOTICE_TEXT_CHARS: BOT_MESSAGES.badChars,
  ROOM_TITLE_REJECTED: '쓸 수 없는 표현이 있어요.',
  NOTICE_TEXT_REJECTED: '쓸 수 없는 표현이 있어요.',
  NOTICE_TEXT_LENGTH: BOT_MESSAGES.noticeTooLong,
  END_TRIM_RANGE: BOT_MESSAGES.endTrimInvalid,
  NOTICE_LEAD_RANGE: BOT_MESSAGES.waitLeadInvalid,
}

/** `provider`는 보낸 설정의 OTT다(시작 회차 링크 글). */
export function reasonText(reason: unknown, provider: Provider): string {
  if (reason === 'START_EPISODE_UNLINKED') return startUnlinkedText(provider)
  return (
    (typeof reason === 'string' ? REASON_TEXT[reason] : undefined) ??
    '이 값은 쓸 수 없어요.'
  )
}

/** 「그 밖·없음」 `field`의 폼 위 배너, 400의 글. */
export const FORM_CHECK = '입력값을 확인해 주세요.'

export type SettingsInvalidFailure =
  | { place: 'field'; field: SettingsField; text: string }
  | { place: 'banner'; text: string; refetch: false }

/** 422 `cowatch-bot-settings-invalid` → 칸 오류, 칸을 모르면 폼 위 배너. `provider`는 보낸 설정의 OTT다. */
export function settingsInvalidFailure(
  error: unknown,
  provider: Provider,
): SettingsInvalidFailure {
  const field = extensionOf(error, 'field')
  if (!isSettingsField(field)) {
    return { place: 'banner', text: FORM_CHECK, refetch: false }
  }
  return {
    place: 'field',
    field,
    text: reasonText(extensionOf(error, 'reason'), provider),
  }
}
