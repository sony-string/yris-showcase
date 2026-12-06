import type { Language } from '@/lib/i18n'
import { dataLayer } from '@/lib/gtm'
import { landingLayout, type LandingLayout } from '@/lib/landing-layout'

/**
 * 방문 분석 이벤트의 단일 출구 — GTM 데이터 영역에 push 하고, GA로 넘기는 일은 GTM이 한다.
 *
 * 이벤트를 보내는 곳은 이 모듈의 함수만 부른다. 보내지 않는 정보가 정해져 있어서다: 계정 식별자·
 * 이메일·닉네임·생년월일·성별·국가, 사용자가 쓴 글(챗봇 질문·답, 문의 본문, 신고 인용문, 방 제목,
 * 비밀번호), 같이보기 로비 검색어·필터 값. 아래 매개변수 타입이 그 경계다 — 새 정보를 싣으려면
 * 타입부터 고치고, GTM 이벤트 태그와 GA 맞춤 측정기준에도 같은 이름을 더한다.
 *
 * GTM은 데이터 영역의 값을 앞선 push 위에 이어 붙인다. 그래서 매번 `event_params: null`을 먼저
 * 넣어 앞 이벤트의 정보가 다음 이벤트에 묻어가지 않게 한다.
 */

export type PageType =
  | 'home'
  | 'landing'
  | 'anime_list'
  | 'guide'
  | 'cowatch_lobby'
  | 'cowatch_room'
  /** 확장 없이 참여한 웹 채팅 화면(`/cowatch/rooms/{roomId}/chat`). */
  | 'cowatch_chat'
  | 'cowatch_install'
  | 'cowatch_ended'
  | 'cowatch_unsupported'
  | 'support'
  | 'profile'
  | 'policy'
  | 'event'
  /** 이벤트 목록(`/event`) — 어드민이 고른 이벤트 카드를 모아 보이는 화면. 이벤트 화면 자체(`event`)와 가른다. */
  | 'event_list'
  | 'not_found'

/**
 * 공유를 세는 이벤트 — 시청 유형, 학생회 취향 히로인, 쿠루미(표지 `kurumi`, FX 게임 `kurumi_trade`, 투자 성향
 * `kurumi_quiz`), 원펀맨 히어로 등급 판정(`hero_rank`).
 */
export type ShareEventId =
  | 'watch_type'
  | 'student_council'
  | 'kurumi'
  | 'kurumi_trade'
  | 'kurumi_quiz'
  | 'hero_rank'

/** 공유 수단 — 기기 공유 시트·카카오톡·X·링크 복사·결과 이미지 저장. */
export type ShareMethod = 'native' | 'kakao' | 'x' | 'copy' | 'image'

/** 로그인을 시작한 안내 — 어느 안내가 로그인을 이끄는지 본다. */
export type LoginEntryPoint =
  | 'account_menu'
  | 'guide_banner'
  | 'guide_scroll'
  | 'episode_dialog'
  | 'guide_chat'
  | 'cowatch'
  /** 웹 채팅 화면 안의 로그인 — 비회원 안내 카드·잠긴 「차단」. */
  | 'cowatch_chat'
  /** 같이보기 방 모달 나이 질문의 「이미 회원이에요? 로그인」. */
  | 'cowatch_age_gate'

/** 회차 선택 창을 연 곳. 가이드를 보기 전(`home`·`anime_list`)과 보는 중을 가른다. */
export type EpisodeDialogFrom =
  | 'home'
  | 'anime_list'
  | 'guide_header'
  | 'guide_pager'
  | 'guide_banner'
  // 지금 많이 보는 가이드의 줄 — 메인 · 가이드 목록 · 가이드 페이지(SPEC-FDH-401 FR-6).
  | 'trending_main'
  | 'trending_list'
  | 'trending_guide'

export type ChatType = 'guide' | 'recall'

export type RecallResultStatus =
  'candidates' | 'need_more' | 'exhausted' | 'off_topic' | 'unsupported'

export type CowatchVisibility = 'public' | 'private'

/** 같이보기 방 OTT — `lib/cowatch-ott.ts` `gaLinkProvider()`가 만든다. 이미 등록된 맞춤 측정기준 `link_provider`다. */
export type CowatchLinkProvider = 'netflix' | 'tving' | 'coupang_play'

/** 같이보기 참여를 부른 화면 — 설치 안내·끝난 방 화면의 참여는 앞서 막혔던 참여를 이어 간 것이다. */
export type CowatchJoinSource =
  'lobby' | 'room_link' | 'home' | 'install' | 'ended'

/** 같이보기에 참여한 신원 — 회원 · 비회원(나이 질문을 지나 받은 비회원 쿠키). */
export type CowatchParticipant = 'member' | 'guest'

/**
 * 같이보기 참여 방식 — 확장에 방을 넘김 · 확장을 쓸 수 없는 환경(크롬 밖·휴대폰)이라 웹 채팅으로 감 · 확장을 쓸 수
 * 있는데 「채팅방만 이용하기」를 골라 웹 채팅으로 감.
 */
export type CowatchJoinMode = 'extension' | 'chat_web' | 'chat_only'

/**
 * 방 모달 나이 질문의 흐름 — 질문이 뜸 · 「네, 만 14세 이상이에요」로 비회원 쿠키를 받음 · 「아니요」 · 쿠키 받기 실패 ·
 * 「이미 회원이에요? 로그인」.
 */
export type CowatchAgeGateResult =
  'shown' | 'confirm' | 'underage' | 'fail' | 'member_login'

/**
 * 가이드 챗봇 패널을 연 방법 — 입력바의 「챗봇 열기」 · 질문을 쓰고 보냄 · 빈 채로 보냄 · 랜딩 데모의 끝
 * 갈래(그 작품 다른 화 · 작품 검색을 거친 첫 가이드) · 첫 강조의 질문 칩.
 */
export type ChatOpenMethod =
  | 'open_button'
  | 'question_submit'
  | 'empty_submit'
  | 'landing_demo'
  | 'nudge_question'

/** 챗봇 첫 강조가 뜬 블록 — 회차 공통 질문(둘 다 없음)이면 없다. */
export type ChatNudgeBlock = 'character-graph' | 'world-memo'

/** 로그인 창이 닫힐 때 보이던 화면. */
export type AuthModalStage = 'login' | 'consent' | 'reconsent' | 'error'

export type SignupConsentFailReason =
  | 'underage'
  | 'consent_incomplete'
  | 'already_registered'
  | 'ticket_invalid'
  | 'session'
  | 'temporary'

export type SignupProfileStep = 'intro' | 'gender' | 'nickname'

/**
 * 프로필 저장이 막힌 이유 — 금지 닉네임(금칙어·AI 판정 거절) · 쓸 수 없는 글자 · 거절이 쌓여 잠시 막힘 · 닉네임 변경 대기
 * 시간 · 닉네임 검사를 못 함(503) · 그 밖.
 */
export type SignupProfileFailReason =
  | 'nickname_blocked'
  | 'invalid_chars'
  | 'attempts_exceeded'
  | 'cooldown'
  | 'check_unavailable'
  | 'temporary'

/** 문의 폼까지 온 길 — 작품 목록 버튼 · 고객센터에서 창구 고름 · 창구가 정해진 주소로 바로 옴. */
export type InquiryViewFrom = 'anime_list' | 'category_pick' | 'direct'

export type LandingSection = 'hero' | 'guide' | 'cowatch' | 'closing'

export type LandingCta =
  | 'hero_guide'
  /** 표지 가이드 그림의 회차 칸 — 경계 데모로 내려가 그 회차까지 연다. */
  | 'hero_guide_episode'
  | 'hero_cowatch'
  | 'hero_cowatch_note'
  | 'chapter_cowatch'
  | 'closing_guide'
  | 'closing_cowatch'
  | 'bonus_cowatch'
  | 'catalog_poster'
  | 'catalog_scene'
  /** 가이드 챗봇 데모 — 작품 고르기(넷 · 더 찾아보기) · 질문 둘 · 저장 답의 근거 칩 · 끝 갈래 둘. */
  | 'chat_pick_frieren'
  | 'chat_pick_chainsaw-man'
  | 'chat_pick_jujutsu-kaisen'
  | 'chat_pick_edgerunners'
  | 'chat_pick_more'
  | 'chat_who'
  | 'chat_spoiler'
  | 'chat_evidence'
  | 'chat_more_episodes'
  | 'chat_find_anime'

/**
 * 랜딩 가이드 데모가 회차를 옮긴 방법 — 저절로 연 회차(처음 닿았을 때의 2·3화 · 표지 그림 칸을 눌러 내려온 뒤
 * 1화부터 연 회차) · 띠를 직접 옮김.
 */
export type LandingDemoMethod = 'auto' | 'manual'

/** 작품 목록 스크롤 단계 — 페이지 길이의 몇 %까지 화면에 들어왔나. */
export type ListScrollPercent = 25 | 50 | 75 | 100

/** 티어표 홍보 띠가 권한 것 — 가이드 · 같이보기 방. */
export type TierPromoType = 'guide' | 'cowatch'

/** 티어표 홍보 띠를 띄운 손짓 — 작품을 누름 · 옮겨 놓음. */
export type TierPromoTrigger = 'tap' | 'drop'

interface EventParams {
  page_view: { page_type: PageType; page_location: string; page_title: string }
  login_start: { entry_point?: LoginEntryPoint }
  sign_up: { method: 'google'; entry_point?: LoginEntryPoint }
  login: { method: 'google'; entry_point?: LoginEntryPoint }
  /** 값 자체는 보내지 않고 건너뛰었는지만 싣는다. */
  signup_profile_complete: {
    skipped_gender: boolean
    skipped_nickname: boolean
  }
  account_delete: Record<string, never>
  login_modal_open: { entry_point?: LoginEntryPoint }
  login_modal_close: { modal_stage: AuthModalStage }
  login_fail: Record<string, never>
  signup_consent_view: { entry_point?: LoginEntryPoint }
  signup_consent_fail: { fail_reason: SignupConsentFailReason }
  signup_profile_step: { step: SignupProfileStep }
  signup_profile_dismiss: { step: SignupProfileStep }
  signup_profile_fail: { fail_reason: SignupProfileFailReason }
  guide_view: {
    anime_id: number
    anime_title: string
    season: number
    episode: number
    guide_state: 'ready' | 'not_ready'
  }
  progress_declare: { anime_id: number; season: number; episode: number }
  song_link_click: {
    anime_id?: number
    link_provider: 'youtube' | 'spotify'
    link_kind: 'approved' | 'search'
  }
  guide_report_submit: {
    anime_id: number
    season: number
    episode: number
    block_type?: string
  }
  episode_dialog_open: { anime_id: number; open_from: EpisodeDialogFrom }
  episode_select: {
    anime_id: number
    season: number
    episode: number
    select_method: 'list' | 'recall'
    /** 추론으로 골랐을 때만 — 몇 번째 답에서 골랐는가. */
    turn?: number
  }
  /** 여는 방법 · 질문 글자 수는 가이드 챗봇만 싣는다 — 원문은 보내지 않는다. */
  chat_open: {
    chat_type: ChatType
    anime_id: number
    open_method?: ChatOpenMethod
    question_length?: number
  }
  chat_send: { chat_type: ChatType; anime_id: number }
  chat_nudge_show: {
    chat_type: 'guide'
    anime_id: number
    block_type?: ChatNudgeBlock
  }
  /** 회원은 한도를 넘는 질문이 거절됐을 때, 비회원은 질문 하나를 다 써서 로그인 안내가 보일 때. */
  chat_quota_exhausted: { chat_type: ChatType }
  chat_answer_fail: {
    chat_type: 'guide'
    anime_id: number
    fail_reason: 'aborted' | 'unsent' | 'refused'
  }
  /** 미지원 작품 답(`unsupported`)에는 몇 번째 답인지가 없다. */
  recall_result: { result_status: RecallResultStatus; turn?: number }
  search: {
    search_term: string
    result_count: number
    search_from: 'header' | 'anime_list'
  }
  cowatch_room_create: {
    cowatch_title_id: number
    anime_id?: number
    visibility: CowatchVisibility
    episode_count: number
    /** 만든 방의 OTT — 모르는 OTT면 칸을 뺀다(SPEC-FDH-409-web §3.9). */
    link_provider?: CowatchLinkProvider
  }
  cowatch_room_join: {
    cowatch_title_id: number
    anime_id?: number
    visibility: CowatchVisibility
    join_from: CowatchJoinSource
    is_host: boolean
    participant: CowatchParticipant
    join_mode: CowatchJoinMode
    /** 들어간 방의 OTT — 모르는 OTT면 칸을 뺀다. */
    link_provider?: CowatchLinkProvider
  }
  cowatch_age_gate: { result_status: CowatchAgeGateResult }
  /** 웹 채팅 화면에 들어올 때 뜨는 영상 동기화 안내 — 「확인」·「뒤로」. */
  cowatch_sync_notice: { result_status: 'confirm' | 'back' }
  /** 웹 채팅 메시지가 입력 검사를 지나 보내졌을 때. 글은 싣지 않는다. */
  cowatch_chat_send: { participant: CowatchParticipant }
  /** 웹 채팅의 「<방 OTT>에서 열기」 — 방장이 보는 회차를 방 OTT로 연다. 모르는 OTT면 칸을 뺀다. */
  cowatch_ott_open: { link_provider?: CowatchLinkProvider }
  /** 웹 채팅 띄우기 — PiP · 새 창. 브라우저가 막으면 `blocked`다. */
  cowatch_chat_popout: {
    open_method: 'pip' | 'window'
    open_result: 'opened' | 'blocked'
  }
  /** 웹 채팅 메시지 신고가 접수됐을 때. */
  cowatch_chat_report: Record<string, never>
  /** 웹 채팅에서 사용자를 차단했을 때. */
  cowatch_chat_block: Record<string, never>
  /** 웹은 확장에 요청을 보낸 것까지만 안다 — 확장이 실제로 열었는지는 알 수 없다. */
  cowatch_extension_open: { open_result: 'sent' | 'expired' }
  extension_install_complete: { install_reason: 'missing' | 'update' }
  extension_store_click: { click_from: 'install' | 'landing' }
  cowatch_create_open: { open_from: 'lobby' | 'home' | 'install' }
  anime_request_click: { click_from: 'list_header' | 'search_empty' }
  anime_list_scroll: { percent_scrolled: ListScrollPercent }
  /** 채널톡 메신저가 열렸을 때 — 상담 버튼으로 열었든 채널톡 안내 메시지로 열었든 가리지 않는다. */
  support_chat_open: { page_type: PageType }
  /** 채널톡에서 새 상담이 만들어졌을 때. 상담 내용은 싣지 않는다. */
  support_chat_start: { page_type: PageType }
  inquiry_category_select: { inquiry_category: string }
  inquiry_form_view: {
    inquiry_category: string
    view_from: InquiryViewFrom
    title_prefilled: boolean
  }
  inquiry_submit: {
    inquiry_category: string
    view_from?: InquiryViewFrom
    title_prefilled?: boolean
  }
  /** 이벤트 콘텐츠 — `event_id`는 이벤트 종류(`watch_type`), `result_type`은 유형 슬러그(`afterglow-keeper` 등). */
  event_start: { event_id: 'watch_type' | 'hero_rank' }
  event_complete: { event_id: 'watch_type' | 'hero_rank'; result_type: string }
  /** 결과 화면을 봄 — 내 결과인지(`is_mine`)와 궁합 상대(`with_type`)로 공유 유입을 가른다. */
  event_result_view: {
    event_id: 'watch_type'
    result_type: string
    is_mine: boolean
    with_type?: string
  }
  /**
   * 공유 수단을 고름 — 시청 유형 밖의 이벤트도 싣는다(`ShareEventId`). 결과 전 화면(표지·시작 화면)의 공유는
   * `result_type`이 없다.
   */
  event_share: {
    event_id: ShareEventId
    result_type?: string
    share_method: ShareMethod
  }
  /** 결과의 1화 가이드 링크를 누름 — 추천작(`result`)·궁합 카드의 같이 볼 애니(`compat`)·닮은 캐릭터(`character`). 같이보기 방 만들기 안내(`cowatch`)도 여기에 센다. */
  event_rec_click: {
    event_id: 'watch_type' | 'hero_rank'
    result_type: string
    anime_id: number
    click_from: 'result' | 'compat' | 'character' | 'cowatch'
  }
  /** 이벤트 화면 바닥 출처 줄의 사이트 링크 — 콘텐츠에서 사이트로 넘어온 수. */
  event_site_click: { event_id: 'watch_type'; click_from: 'credit' }
  inquiry_submit_fail: {
    inquiry_category: string
    fail_reason: 'validation' | 'server'
  }
  guide_request: { anime_id: number; request_action: 'request' | 'cancel' }
  /**
   * `anime_id`는 그 열람의 가이드 데모 작품(디시 출발 갤러리로 고름 — 기본 프리렌 6). 랜딩 이벤트 셋에는 `track`이
   * 화면 구성 `layout`을 붙인다(`LANDING_EVENTS`).
   */
  landing_section_view: { section: LandingSection; anime_id: number }
  landing_cta_click: { cta_id: LandingCta }
  landing_demo_step: {
    episode: number
    select_method: LandingDemoMethod
    anime_id: number
  }
  home_card_click: {
    card_type:
      'curation' | 'recent_guide' | 'main_banner_cowatch' | 'main_banner_image'
    anime_id?: number
    /** 사진 배너(`main_banner_image`)의 배너 id — 어느 배너가 눌렸는지 가른다. */
    banner_id?: number
    /** 그 줄에서 몇 번째 카드인가 — 1부터. 메인 배너는 지금 보이는 장 순서다. */
    position: number
  }
  /**
   * 이벤트 목록(`/event`, #179)의 카드를 눌렀을 때 — 카드 하나가 메인 공지 배너의 사진 배너 하나라 `banner_id`로
   * 어느 카드인지 가르고, `position`은 목록에서 몇 번째 카드인가(1부터)다. 정보 이름은 `home_card_click`과 같이 쓴다.
   */
  event_list_click: { banner_id: number; position: number }
  /**
   * 디스코드 링크 — 새 탭으로 엶(SPEC-FDH-404). `header`는 헤더 아이콘(초대 링크), `schedule`은 편성표 블록의
   * 종·내 편성 화면의 「디스코드로 알림 받기」(그 편성의 이벤트 링크)다. `week_strip`은 로비 「이번 주 편성」 띠의
   * 카드 「알림 받기」(그 편성의 이벤트 링크)와 빈 띠의 「디스코드에서 새 편성 소식 받기」(초대 링크)다.
   */
  discord_click: { click_from: 'header' | 'schedule' | 'week_strip' }
  language_change: { language_from: Language; language_to: Language }
  /** 티어표 작품 홍보 띠(ARCH-FDH-392 R-14) — 보임 · 누름. */
  tier_promo_show: {
    promo_type: TierPromoType
    trigger: TierPromoTrigger
    anime_id: number
  }
  tier_promo_click: {
    promo_type: TierPromoType
    trigger: TierPromoTrigger
    anime_id: number
  }
}

export type AnalyticsEvent = keyof EventParams

/**
 * 화면 구성(`layout`)을 붙여 보내는 랜딩 이벤트 — PC와 모바일 랜딩은 섹션 순서가 달라(같이보기 카드가 모바일은 맨
 * 끝) 같은 `section`·`cta_id`라도 자리가 다르다. 모바일 구성은 폭이나 터치 전용 기기로 정해 GA 기기 분류와 어긋나서,
 * 랜딩이 실제로 그린 구성을 보낼 때 함께 싣는다.
 */
const LANDING_EVENTS: ReadonlySet<AnalyticsEvent> = new Set([
  'landing_section_view',
  'landing_cta_click',
  'landing_demo_step',
])

/** 첫 페이지 조회 전에 생긴 이벤트 — 조회를 보낸 직후에 보낸다. 붙잡지 않는 동안은 `null`이다. */
let heldEvents: (() => void)[] | null = null

/**
 * 첫 페이지 조회까지 다른 이벤트를 붙잡는다. 페이지 조회 추적을 시작할 때 한 번 부른다.
 *
 * GA는 세션의 유입 경로를 세션 첫 이벤트의 주소로 정한다. 첫 진입 광고 꼬리표는 페이지 조회에만
 * 되살려 싣는데(넘김 경로가 주소에서 지운다), 가이드 열람처럼 화면이 그려지며 나는 이벤트는 라우터의
 * 렌더 완료 신호보다 먼저 나서 꼬리표 없는 주소로 세션을 열고 광고 유입을 「직접」으로 만든다.
 */
export function holdEventsUntilPageView(): void {
  heldEvents = []
}

export function track<E extends AnalyticsEvent>(
  event: E,
  params: EventParams[E],
): void {
  const defined: Record<string, unknown> = Object.fromEntries(
    Object.entries(params).filter(([, value]) => value !== undefined),
  )
  if (LANDING_EVENTS.has(event)) {
    const layout: LandingLayout = landingLayout()
    defined.layout = layout
  }
  const send = () => {
    const layer = dataLayer()
    layer.push({ event_params: null })
    layer.push({ event, event_params: defined })
  }
  if (heldEvents !== null && event !== 'page_view') {
    heldEvents.push(send)
    return
  }
  send()
  if (event === 'page_view' && heldEvents !== null) {
    const held = heldEvents
    heldEvents = null
    held.forEach((sendHeld) => sendHeld())
  }
}

export interface UserProperties {
  ui_language: Language
  /** 세션이 확정되기 전에는 싣지 않는다 — 확정 전 값은 늘 비회원이라 회원을 잘못 센다. */
  login_state?: 'member' | 'visitor'
}

let lastUserProperties: string | null = null

/**
 * 사용자 속성 — 바뀔 때만 따로 넣는다. 이쪽은 비우지 않는다: GTM이 마지막 값을 기억해 이후의
 * 모든 이벤트에 붙인다.
 */
export function setUserProperties(properties: UserProperties): void {
  const serialized = JSON.stringify(properties)
  if (serialized === lastUserProperties) return
  lastUserProperties = serialized
  dataLayer().push({ user_properties: properties })
}

const LOGIN_START_KEY = 'yris.analytics.loginStart'

/** 시작한 안내를 모를 때 탭 저장소에 남기는 값 — 표시 자체는 있어야 로그인 완료를 센다. */
const UNKNOWN_ENTRY = 'unknown'

/**
 * 로그인 시작 — 이벤트를 보내고 시작한 안내를 탭 저장소에 남긴다.
 *
 * 앱에서 「방금 로그인함」과 「로그인한 채로 새로고침함」은 같은 신호로 보인다. Google에 다녀와
 * 돌아왔을 때 이 표시가 있을 때만 `login`을 보내서 새로고침을 로그인으로 세지 않는다.
 */
export function markLoginStart(entryPoint: LoginEntryPoint | undefined): void {
  track('login_start', { entry_point: entryPoint })
  try {
    window.sessionStorage.setItem(LOGIN_START_KEY, entryPoint ?? UNKNOWN_ENTRY)
  } catch {
    // 저장소가 막힌 브라우저는 로그인 완료를 세지 못할 뿐 로그인은 그대로 된다.
  }
}

/**
 * 로그인 시작 표시를 지우지 않고 읽는다 — 약관 동의 화면처럼 로그인이 아직 끝나지 않은 단계가 쓴다.
 * 표시가 없으면 `null`이다.
 */
export function peekLoginStart(): { entryPoint?: LoginEntryPoint } | null {
  try {
    const value = window.sessionStorage.getItem(LOGIN_START_KEY)
    if (value === null) return null
    return { entryPoint: isLoginEntryPoint(value) ? value : undefined }
  } catch {
    return null
  }
}

/**
 * 로그인 시작 표시를 읽고 지운다 — 한 번의 로그인을 한 번만 센다. 표시가 없으면 `null`이다.
 */
export function takeLoginStart(): { entryPoint?: LoginEntryPoint } | null {
  const started = peekLoginStart()
  try {
    window.sessionStorage.removeItem(LOGIN_START_KEY)
  } catch {
    // 위와 같음.
  }
  return started
}

/** 출처 전부 — 키를 빠뜨리면 타입 검사가 막는다(빠진 출처의 로그인은 돌아와도 출처 없이 센다). */
const LOGIN_ENTRY_POINTS: Record<LoginEntryPoint, true> = {
  account_menu: true,
  guide_banner: true,
  guide_scroll: true,
  episode_dialog: true,
  guide_chat: true,
  cowatch: true,
  cowatch_chat: true,
  cowatch_age_gate: true,
}

function isLoginEntryPoint(value: string): value is LoginEntryPoint {
  return Object.hasOwn(LOGIN_ENTRY_POINTS, value)
}

/** 테스트 격리용 — 모듈 상태(마지막 사용자 속성)를 비운다. */
export function resetAnalyticsForTest(): void {
  lastUserProperties = null
  heldEvents = null
  window.dataLayer = []
  try {
    window.sessionStorage.removeItem(LOGIN_START_KEY)
  } catch {
    // 위와 같음.
  }
}
