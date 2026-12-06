/**
 * `yris.` 접두 localStorage 키의 단일 정의와 안전한 접근자.
 *
 * SPEC-FDH-26-shell §5 — 셸이 지속시키는 값은 **표시 언어 하나**다. Access Token은 여기 없다
 * (토큰의 영속 저장 금지 — `context/auth.md` · `conventions.md` §8).
 *
 * 파일 모양(경로·export 이름·함수 시그니처)은 FDH-105 `src/lib/storage.ts`와 맞춘다 —
 * 두 브랜치가 같은 파일을 따로 만들어도 머지가 키 목록 한 곳으로 좁혀진다(결정 2026-07-25).
 */

export const STORAGE_KEY_PREFIX = 'yris.'

export const STORAGE_KEYS = {
  /** 표시 언어. 첫 방문 감지 결과가 아니라 **사용자가 전환한 값**만 여기 남는다(§2 FR-11). */
  language: 'yris.language',
  /**
   * 표시용 프로필 3종 캐시 — 새로고침 직후 아바타 깜빡임 제거용(SPEC-FDH-28-auth-fe §5).
   *
   * `context/auth.md`가 **토큰 영속 금지의 예외로 명시 허용**한 범위다(토큰은 탈취 시 계정 장악,
   * 프로필은 표시용이라 위협 모델이 다르다). 대가는 삭제 의무로 갚는다 — 로그아웃·탈퇴 시
   * 반드시 비운다(누락 = 공용 PC에 전 사용자의 이름·이메일·사진 잔존 = C-4 위반).
   */
  profile: 'yris.profile',
  /** 읽음 이력 2축 — 소유는 FDH-106이고 이 슬라이스는 로그아웃 시 삭제만 위임받는다(§6). */
  readingHistory: 'yris.readingHistory',
  /**
   * 비회원 방문자 번호 — core-api 쿠키의 사본이다(SD-25). 로그아웃 뒤에도 남는다: 아래 접두사 일괄
   * 삭제의 예외다(넘겨줄 예전 번호도 같다). 접근은 `lib/visitor-id.ts`만 한다.
   */
  visitorId: 'yris.visitorId',
  /** 티어표 채팅에서 차단한 사람의 `sender` 목록 — 서버는 모른다. 접근은 `use-tier-chat.ts`만 한다. */
  tierChatBlocks: 'yris.tierChatBlocks',
  /**
   * 로그인 흔적 — 이 브라우저에서 세션이 있었을 수 있는 일(OAuth 시작·재발급 성공·재동의 요구)이
   * 마지막으로 생긴 시각(ms). 토큰·개인정보가 아니다. 부팅이 재발급을 보낼지 가르는 데만 쓴다
   * (FDH-234 SD-33). 접근은 `lib/session-hint.ts`만 한다.
   */
  sessionHint: 'yris.sessionHint',
  /**
   * 넘겨줄 예전 방문자 번호 — core-api가 다른 번호를 알려 와 사본을 덮을 때 덮이기 전 값을 둔다. 다음 가이드 요청이 이 번호를
   * 실어 그 번호의 요청을 넘겨받게 하고 비운다. 방문자 번호와 같이 로그아웃 뒤에도 남는다.
   */
  previousVisitorId: 'yris.previousVisitorId',
  /**
   * 가이드 챗봇 첫 강조를 마쳤다(값 `'done'`) — 강조가 떴거나 챗봇 패널을 연 적이 있으면 남고, 있으면 다시
   * 띄우지 않는다(SPEC-FDH-306). 로그아웃 일괄 삭제에 든다.
   */
  chatNudge: 'yris.chatNudge',
  /**
   * 같이보기 로비의 편성표 안내 말풍선을 닫았다(값 `'done'`) — 있으면 다시 띄우지 않는다(core-web #180). 닫기·Esc·
   * 편성표 열기로 남는다. 접근은 `routes/-use-schedule-coachmark.ts`만 한다. 로그아웃 일괄 삭제에 든다.
   */
  scheduleCoachmark: 'yris.scheduleCoachmark',
  /**
   * 회차 선택 창의 「장면으로 찾기」 안내 말풍선을 닫았다(값 `'done'`) — 있으면 다시 띄우지 않는다(core-web #244).
   * 닫기 버튼·「장면으로 찾기」 열기(탭 · 대화 복구로 바로 열림)로 남는다. 접근은 `components/EpisodeSelectDialog.tsx`만
   * 한다. **로그아웃 일괄 삭제의 예외다**(사용자 확정 11-18) — 같은 브라우저에서는 로그아웃해도 다시 뜨지 않는다.
   */
  recallCoachmark: 'yris.recallCoachmark',
  /**
   * 같이보기 채팅 화면 테마(`light`·`dark`) — ⋯ 방 메뉴의 「다크 모드」 스위치가 고른 값이다. 없으면 기기 설정을
   * 따른다. 접근은 `lib/cowatch/theme.ts`만 한다. 로그아웃 일괄 삭제에 든다(SPEC-FDH-344-chat-web §5).
   */
  theme: 'yris.theme',
  /**
   * 랜딩을 연 적이 있다(값 `'done'`) — 있으면 헤더 로고가 랜딩 대신 메인으로 간다. 랜딩이 열릴 때 남긴다.
   * 로그아웃 일괄 삭제에 든다(로그아웃 = 처음 방문한 상태).
   */
  landingSeen: 'yris.landingSeen',
  /**
   * 이벤트 「내 애니 시청 유형」의 마지막 결과(유형 슬러그) — 친구의 공유 링크에서 궁합을 바로 보고, 결과
   * 화면이 내 것인지 가른다. 로그아웃 일괄 삭제에 든다. 이벤트 저장 키는 `yris.event.<이름>`이다.
   */
  eventWatchType: 'yris.event.watchType',
  /**
   * 온라인 애니 티어표 댓글의 비회원 이름 — core-api 기본 이름으로 처음 채우고, 댓글을 남긴 이름으로 바뀐다
   * (SPEC-FDH-392-social-web). 접근은 `routes/-tier-list/tier-identity.ts`만 한다. 로그아웃 일괄 삭제에 든다.
   */
  tierGuestName: 'yris.tierGuestName',
  /**
   * 닫은 설문 공지 스낵바의 판(`<id>:<updatedAt>`) — 이 값과 같은 공지는 다시 띄우지 않는다. 어드민이 문구·주소를
   * 고쳐 저장하면 `updatedAt`이 바뀌어 다시 뜬다(GitHub #237). 접근은 `stores/notice-snackbar-store.ts`만 한다.
   * 로그아웃 일괄 삭제에 든다(로그아웃 = 처음 방문한 상태라 다시 뜬다).
   */
  noticeSnackbarDismissed: 'yris.noticeSnackbarDismissed',
} as const

/** 프라이빗 모드·용량 초과에서 localStorage 접근이 throw 한다 — 실패는 삼킨다(§8). */
export function readStored(key: string): string | null {
  try {
    return window.localStorage.getItem(key)
  } catch {
    return null
  }
}

export function writeStored(key: string, value: string): void {
  try {
    window.localStorage.setItem(key, value)
  } catch {
    // 저장 실패는 "다음 방문에 언어를 다시 감지한다"로 끝난다 — 화면은 그대로 성립한다.
  }
}

export function removeStored(key: string): void {
  try {
    window.localStorage.removeItem(key)
  } catch {
    // 위와 같음.
  }
}

/**
 * `yris.` 접두 키를 전부 지운다 — 로그아웃·탈퇴의 "이 브라우저에 잔존 없음"(C-4 · 케이스 22).
 *
 * 키를 하나씩 열거하지 않는 것이 요점이다: 열거 방식은 **새 키를 추가한 사람이 삭제 목록에
 * 넣는 것을 잊는 순간** 조용히 새고, 그 누락은 공용 PC에 개인정보가 남는 형태로만 드러난다.
 * "로그아웃 = 최초 방문 상태"(D-51)라 접두사 전체가 삭제 범위다. 예외는 방문자 번호(와 넘겨줄 예전 번호)다 — 계정이
 * 아니라 브라우저의 번호이고, 정본인 쿠키가 로그아웃 뒤에도 남는다(SD-25). 지우면 다음 core-api 응답이
 * 같은 번호를 다시 적을 뿐이다. 회차 선택 창의 「장면으로 찾기」 안내를 닫은 기록도 남긴다 — 개인정보가 아니고,
 * 로그아웃할 때마다 다시 뜨지 않게 하기로 했다(core-web #244, 사용자 확정 11-18).
 */
export function storedNamespaceKeys(): string[] {
  // `Object.keys(localStorage)`가 아니라 **표준 `length`/`key()`**로 훑는다. 전자는 키가 자기
  // 속성으로 노출되는 구현에서만 동작해서, 그렇지 않은 환경에서는 조용히 빈 배열이 되고
  // 삭제가 통째로 무동작이 된다 — "잔존 0건" 단언까지 함께 공허해진다(실측 2026-07-27).
  try {
    const keys: string[] = []
    for (let index = 0; index < window.localStorage.length; index += 1) {
      const key = window.localStorage.key(index)
      if (key?.startsWith(STORAGE_KEY_PREFIX)) keys.push(key)
    }
    return keys
  } catch {
    // 접근 자체가 막힌 환경(프라이빗 모드)에서는 애초에 저장된 것이 없다.
    return []
  }
}

export function clearStoredNamespace(): void {
  storedNamespaceKeys()
    .filter(
      (key) =>
        key !== STORAGE_KEYS.visitorId &&
        key !== STORAGE_KEYS.previousVisitorId &&
        key !== STORAGE_KEYS.recallCoachmark,
    )
    .forEach((key) => removeStored(key))
}
