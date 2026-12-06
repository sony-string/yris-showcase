import { NOTICE_MESSAGE_MAX, NOTICE_URL_MAX } from '@/schemas/notice-snackbar'
import type {
  NoticeMessageError,
  NoticeUrlError,
} from '@/schemas/notice-snackbar'

/** 공지 스낵바 화면 문구 (#237 · 시안 5848:29 S4). 테스트도 이 값을 그대로 찾는다. */
export const NOTICE_SNACKBAR_MESSAGES = {
  /** 사이드바 메뉴 라벨과 h1이 이 문면이다. */
  title: '공지 스낵바',
  breadcrumb: '편성 › 공지 스낵바',
  lead: '사용자 화면 전체에 뜨는 설문 공지 하나를 고칩니다',
  loading: '공지 스낵바 설정을 불러오는 중…',
  area: '공지 스낵바 설정',

  switchLabel: '사용자 화면에 띄우기',
  switchOn: '켜고 끄면 바로 적용돼요. 아래 문구·URL 저장과는 따로 움직여요.',
  switchOff:
    '켜고 끄면 바로 적용돼요. 지금은 꺼져 있어요. 문구·URL은 그대로 남아요.',
  switchNeedsContent:
    '설명 문구와 이동 URL을 먼저 저장해야 켤 수 있어요. 켜고 끄면 바로 적용돼요.',
  switchEmpty:
    '저장된 설명 문구나 이동 URL이 없어 켤 수 없어요. 아래에서 먼저 저장해 주세요.',
  switchFailed: '켜기/끄기를 바꾸지 못했어요. 다시 시도해 주세요.',

  messageLabel: '설명 문구',
  messageHint: '폰에서는 약 26자를 넘으면 두 번째 줄 끝이 …로 줄어요.',
  // 비운 칸이 저장된 문구처럼 읽히지 않게 「예)」를 붙인다.
  messagePlaceholder: '예) Yris를 쓰면서 느낀 점을 들려주세요. 3분이면 끝나요!',
  urlLabel: '이동 URL',
  urlHint: 'https://로 시작하는 주소를 넣어요. 누르면 새 탭으로 열려요.',
  urlPlaceholder: 'https://forms.gle/…',
  ctaNote:
    '버튼 글자는 「참여하기」로 고정이에요. 카드 아무 곳을 눌러도 같은 주소로 가요.',
  reshowNote:
    '문구나 URL을 바꿔 저장하면 X로 닫았던 사용자에게도 다시 떠요. 켜기/끄기만 바꿔서는 다시 뜨지 않아요.',

  save: '저장',
  saving: '저장 중…',
  neverSaved: '아직 저장한 문구가 없어요',
  lastSaved: (at: string) => `마지막 저장 · ${at}`,
  saved: '저장했어요.',
  saveFailed: '저장하지 못했어요. 다시 시도해 주세요.',
  saveRejected: `서버가 입력을 받지 않았어요. 문구는 1~${NOTICE_MESSAGE_MAX}자, URL은 http(s)://로 시작하는 주소여야 해요.`,

  previewTitle: '미리보기',
  previewOn: '켜짐 · 지금 사용자 화면에 보이는 중',
  previewOnDirty: '켜짐 · 저장하기 전이라 사용자 화면은 그대로예요',
  previewOff: '꺼짐 · 지금은 아무 화면에도 안 보여요',
  previewInvalid: '저장 안 됨 · 칸을 고치면 미리보기가 다시 보여요',
  previewPc: 'PC 웹 · 왼쪽 아래 카드 (폭 400)',
  previewPhone: '폰 웹 · 카드 (폭 358, 2줄까지)',
  previewBand:
    '띠 · 가이드 본문 위·폰 채팅·확장 패널 (높이 44, 1줄) · 그림은 확장 폭 380',
  previewFoot:
    '입력하는 대로 바로 바뀌어요. 저장 전까지 사용자 화면에는 나가지 않아요.',
} as const

export const MESSAGE_ERRORS: Record<NoticeMessageError, string> = {
  empty: '설명 문구를 넣어 주세요.',
  'too-long': `${NOTICE_MESSAGE_MAX}자까지 넣을 수 있어요.`,
}

export const URL_ERRORS: Record<NoticeUrlError, string> = {
  empty: '이동 URL을 넣어 주세요.',
  invalid: 'https://로 시작하는 주소를 넣어 주세요.',
  'too-long': `주소는 ${NOTICE_URL_MAX}자까지 넣을 수 있어요.`,
}
