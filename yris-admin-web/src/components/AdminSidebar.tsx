import { Link } from '@tanstack/react-router'
import { SessionPanel } from '@/components/SessionPanel'

/**
 * 어드민 전역 사이드바 (SPEC-FDH-131-shell §3).
 *
 * 조형 정본은 Figma `Admin / Sidebar / Desktop`(node 881:2) 실측이고, 색은 FDH-155가 선언한
 * 네비 전용 토큰(`--color-nav-*`)만 쓴다. 활성 표시의 유일한 원천은 현재 URL이다 — 클릭 이력이나
 * 컴포넌트 상태를 두지 않는다(ARCH-FDH-131 §4).
 */

interface MenuItem {
  label: string
  /** 괄호 부연이 있는 메뉴만 설명 줄을 가진다 — 티켓에 없는 문구를 새로 만들지 않는다(§3). */
  description?: string
  to: string
  /**
   * `/anime`는 `/anime/manage`·`/anime/generate`의 접두사다. 링크 기본 판정(접두사 일치)을
   * 그대로 두면 그 두 경로에서 메뉴가 동시에 둘 활성이 되어 PRD SC-1이 깨진다.
   * 나머지 셋이 접두사 일치인 것은 의도다 — 후속 스토리가 하위 경로를 붙여도 부모 메뉴가
   * 활성으로 남는 게 맞다.
   */
  exact?: boolean
}

interface MenuGroup {
  label: string
  items: MenuItem[]
}

const MENU_GROUPS: MenuGroup[] = [
  {
    label: '파이프라인',
    items: [
      {
        label: '작품 대시보드',
        description: '파이프라인 모니터링',
        to: '/anime',
        exact: true,
      },
      {
        label: '작품 관리',
        description: '등록 / 설정 / 수정',
        to: '/anime/manage',
      },
      {
        label: '작품 가이드 생성',
        description: '파이프라인 실행',
        to: '/anime/generate',
      },
    ],
  },
  {
    label: '편성',
    items: [
      { label: '메인화면 큐레이션 설정', to: '/curation' },
      // 메인 공지 배너(FDH-391) — 큐레이션 아래, 설명 줄 없음(SPEC-FDH-391 §5). 접두사 일치라 편집·순서 설정
      // (`/main-banners/*`)에서도 이 메뉴가 활성이다.
      { label: '메인 배너', to: '/main-banners' },
      // 이벤트 목록(#179) — 「메인 배너」 바로 다음, 설명 줄 없음. 사진 배너를 골라 사용자 웹 /event 목록 순서·NEW를
      // 정한다. `/main-banners`와 접두가 겹치지 않아 두 메뉴가 함께 켜지지 않는다.
      { label: '이벤트 목록', to: '/event-list' },
      // 공지 스낵바(#237) — 「이벤트 목록」 바로 다음, 설명 줄 없음. 사용자 화면 전체에 뜨는 설문 공지 하나의 문구·URL·
      // 켜기/끄기. 다른 메뉴와 접두가 겹치지 않는다.
      { label: '공지 스낵바', to: '/notice-snackbar' },
    ],
  },
  {
    label: '운영',
    items: [
      { label: '문의', description: '접수 · 신고 처리', to: '/inquiries' },
      // 사용자 웹에서 들어온 가이드 요청을 작품별로 센다 — 문의 바로 아래.
      {
        label: '가이드 요청',
        description: '준비 중 작품 수요',
        to: '/guide-requests',
      },
      // 약관·처리방침(FDH-289) — 「문의」 아래, 설명 줄 없음(SPEC-FDH-289-admin-fe §2 메뉴).
      // 접두사 일치라 버전 화면(`/policies/$slug/$version`)에서도 이 메뉴가 활성이다.
      { label: '약관·처리방침', to: '/policies' },
      // Slack 알림(FDH-300) — 같이보기 채팅·방 생성·종료·방 참여 알림과 회원가입 알림 스위치를 한 화면에 둔다.
      { label: 'Slack 알림', to: '/slack-notify' },
      // 디스코드(FDH-404) — 「Slack 알림」 아래, 설명 줄 없음. 초대 링크와 편성 → 디스코드 이벤트 스위치.
      { label: '디스코드', to: '/discord' },
      // 회원(FDH-294) — 「Slack 알림」 아래, 설명 줄 없음(SPEC-FDH-294-admin-fe §2 메뉴).
      // 접두사 일치라 상세(`/members/$uid`)에서도 이 메뉴가 활성이다.
      { label: '회원', to: '/members' },
      // 닉네임 검토 — 「회원」 바로 아래, 설명 줄 없음. `/members` 밖 경로라 두 메뉴가 함께 켜지지 않는다.
      // 행을 눌러 회원 상세로 가면 그때는 「회원」이 활성이다.
      { label: '닉네임 검토', to: '/nickname-reviews' },
      // 닉네임 판정 설정 — 「닉네임 검토」 바로 아래, 설명 줄 없음. 검토 목록이 보이는 점수의 기준값을 여기서 바꾼다.
      { label: '닉네임 판정 설정', to: '/nickname-ai-settings' },
      // 챗봇 기록(FDH-356) — 「운영」 묶음 끝, 설명 줄 없음(SPEC-FDH-356-admin-web §2 메뉴와 탭).
      // 접두사 일치라 대화 화면(`/chatbot/conversations/$conversationId`)에서도 이 메뉴가 활성이다.
      { label: '챗봇 기록', to: '/chatbot' },
    ],
  },
  // 같이보기(FDH-230) — 「운영」 뒤에 둔다. 설명 줄은 시안 `Admin / Sidebar / Desktop · 같이보기`
  // 값이다. 접두사 일치라 작품 추가·작품 화면·변경 이력(`/cowatch/titles/*`)에서도 「같이보기 작품」이
  // 활성이다. 「정기 갱신」(SD-41, 시안 230.7)은 `/cowatch/titles` 밖에 둬서 두 메뉴가 함께 켜지지 않는다.
  {
    label: '같이보기',
    items: [
      // 편성표 — 「같이보기」 묶음 맨 앞. 이번 주 시간표를 보고 운영 편성을 넣고 지운다. 다른 메뉴와 접두가
      // 겹치지 않는다.
      {
        label: '편성표',
        description: '이번 주 시간표 · 운영 편성',
        to: '/cowatch/schedule',
      },
      {
        label: '같이보기 작품',
        description: '넷플릭스 링크 · 러닝타임',
        to: '/cowatch/titles',
      },
      {
        label: '정기 갱신',
        description: '방영 중 작품 일괄 업데이트',
        to: '/cowatch/refresh',
      },
      // 봇 방(FDH-307) — 「정기 갱신」 다음(SPEC-FDH-307-admin-fe §2 메뉴). 접두사 일치라 봇 추가·상세·
      // 설정 바꾸기(`/cowatch/bots/*`)에서도 이 메뉴만 활성이다 — 「같이보기 작품」과 접두가 겹치지 않는다.
      {
        label: '봇 방',
        description: '로비 공개방 상시 운영',
        to: '/cowatch/bots',
      },
      // 봇 계정(FDH-336) — 「봇 방」 다음(SPEC-FDH-336-admin-fe §2 메뉴). `/cowatch/bots`와 세그먼트가 달라
      // 두 메뉴가 함께 켜지지 않는다(봇 추가 `/cowatch/bots/new`에서는 「봇 방」만 활성).
      {
        label: '봇 계정',
        description: '시계 봇 시스템 계정',
        to: '/cowatch/bot-accounts',
      },
    ],
  },
  // 콘텐츠 관리(FDH-392) — 「같이보기」 뒤 새 묶음, 설명 줄 없음(SPEC-FDH-392-admin-web §2 메뉴와 탭).
  // 접두사 일치라 댓글·신고 탭(`/contents/tier-list/comments`·`/contents/tier-list/reports`)에서도 이 메뉴가 활성이다.
  {
    label: '콘텐츠 관리',
    items: [{ label: '티어리스트 설정', to: '/contents/tier-list' }],
  },
]

export function AdminSidebar() {
  return (
    <nav
      aria-label="어드민 전역 메뉴"
      className="bg-nav-surface flex w-[248px] shrink-0 flex-col gap-2 self-stretch px-3 pt-6 pb-4"
    >
      <div className="flex items-center px-2.5 pt-2 pb-[18px]">
        {/* aria-label을 못 박지 않으면 접근 가능 이름이 로고 alt까지 이어붙는다(§3). */}
        <Link
          to="/anime"
          aria-label="YRIS"
          // `/anime`에서는 이 링크에도 `aria-current="page"`가 붙어 화면에 둘이 된다.
          // 걷어낼 수 없다 — TanStack이 그 속성을 props·activeProps보다 뒤에 스프레드한다
          // (react-router/dist/esm/link.js `...isActive && STATIC_ACTIVE_PROPS`). 워드마크도
          // 현재 페이지를 가리키는 링크라 표기 자체는 ARIA에 어긋나지 않아 그대로 둔다.
          className="flex items-center gap-2 rounded-md px-2 py-[7px]"
        >
          <img
            src="/images/yris-logo.png"
            alt=""
            className="size-9 object-contain"
          />
          <span className="text-nav-text text-[22px] font-medium tracking-[-0.22px]">
            YRIS
          </span>
        </Link>
      </div>

      {MENU_GROUPS.map((group, groupIndex) => (
        <div key={group.label} className="contents">
          {groupIndex > 0 && <div className="bg-nav-border h-px w-full" />}
          <p className="text-nav-text-muted px-3 pt-2 text-[10px] font-medium tracking-[0.6px]">
            {group.label}
          </p>
          {group.items.map((item) => (
            <Link
              key={item.to}
              to={item.to}
              activeOptions={item.exact ? { exact: true } : undefined}
              // 레일은 활성일 때만 코랄이지만 두께는 항상 잡아 둔다 — 활성 전환에 글자가 밀리지 않게.
              // 색은 active/inactive로 갈라 둘이 한 요소에 함께 붙지 않게 한다. 둘 다 붙으면
              // 특정성이 같아 Tailwind 유틸리티 정렬 순서가 승패를 정하고, 레일이 사라진다(실측).
              className="flex min-h-[52px] flex-col justify-center gap-0.5 rounded-md border-l-[3px] px-3 py-[9px]"
              activeProps={{ className: 'border-brand-coral' }}
              inactiveProps={{ className: 'border-transparent' }}
            >
              {({ isActive }) => (
                <>
                  <span className="text-nav-text text-[13px] font-bold">
                    {item.label}
                  </span>
                  {item.description && (
                    <span
                      className={`text-[10px] font-medium ${
                        isActive ? 'text-nav-text' : 'text-nav-text-muted'
                      }`}
                    >
                      {item.description}
                    </span>
                  )}
                </>
              )}
            </Link>
          ))}
        </div>
      ))}

      {/* 하단 계정 자리 — FDH-133이 더한다(ARCH-FDH-133 §3 Frontend). 메뉴 목록·그룹·활성
          판정은 건드리지 않는다. 패널이 링크를 두지 않는 것도 그래서다 — 링크를 더하면
          셸 테스트의 메뉴 목록 대조가 이 패널까지 세게 된다. */}
      <SessionPanel />
    </nav>
  )
}
