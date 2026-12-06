import type { ReactNode, SVGProps } from 'react'

/**
 * 설문 공지 스낵바 미리보기 조각 (#237) — 사용자 웹의 확정 디자인을 그대로 옮긴 그림이다.
 *
 * 정본은 사용자 웹 구현이다 — yris-core-web `src/components/notice-snackbar/NoticeSnackbarFloating.tsx`(떠 있는
 * 카드)·`NoticeSnackbarBand.tsx`(띠)의 클래스와 `src/styles.css`의 `notice-*`·`brand-violet-ink` 토큰. 여기 토큰은
 * 어드민 `styles.css`에 같은 이름·같은 값으로 옮겨 두었다. 저쪽 모양이 바뀌면 이 파일을 같이 고친다.
 *
 * 마스코트(`/images/yris-logo.png`)는 사용자 웹 `public/images/yris-logo.png`와 같은 파일이다(어드민 사이드바 워드마크가
 * 이미 같은 바이트를 쓴다 — 따로 복사하지 않았다).
 *
 * 그림일 뿐이라 누를 수 있는 것을 두지 않는다 — 「참여하기」·X는 링크·버튼이 아니다. 줄바꿈은 사용자 웹처럼 공백으로
 * 접힌다(문구를 그대로 span에 넣는다).
 */

const CTA_LABEL = '참여하기'
const EMPTY_MESSAGE = '설명 문구를 넣으면 여기에 보여요'

const MASCOT_SRC = '/images/yris-logo.png'

/** 사용자 웹 `CloseIcon`과 같은 X. */
function CloseGlyph(props: SVGProps<SVGSVGElement>) {
  return (
    <svg viewBox="0 0 18 18" fill="none" aria-hidden {...props}>
      <path
        d="M13.5 4.5L4.5 13.5M4.5 4.5L13.5 13.5"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
      />
    </svg>
  )
}

function MessageText({
  message,
  className,
}: {
  message: string
  className: string
}) {
  const isEmpty = message.trim() === ''
  return (
    <span className={`${className} ${isEmpty ? 'text-secondary' : ''}`}>
      {isEmpty ? EMPTY_MESSAGE : message}
    </span>
  )
}

function CtaPill() {
  return (
    <span className="bg-brand-violet-ink text-on-accent shrink-0 rounded-full px-3 py-1 text-sm leading-5 font-bold">
      {CTA_LABEL}
    </span>
  )
}

/**
 * 떠 있는 카드 — PC는 왼쪽 아래 폭 400, 폰은 좌우 16 띄운 폭 358(390 화면). 설명은 두 줄까지, 넘치면 말줄임이다.
 * 사용자 웹 `NoticeSnackbarFloating`과 같은 클래스다(자리·움직임 클래스만 뺐다).
 */
export function NoticeCardPreview({
  message,
  device,
}: {
  message: string
  device: 'pc' | 'phone'
}) {
  return (
    <div
      data-notice-preview={device}
      className={`bg-notice-surface ring-notice-border text-primary shadow-notice-snackbar flex items-center rounded-(--radius-element) ring-1 ring-inset ${
        device === 'pc' ? 'w-100' : 'w-[358px]'
      } max-w-full`}
    >
      <div className="flex min-w-0 flex-1 items-center gap-2.5 py-3 pl-3">
        <img
          src={MASCOT_SRC}
          alt=""
          className="size-9 shrink-0 object-contain"
        />
        <MessageText
          message={message}
          className="line-clamp-2 min-w-0 flex-1 text-base leading-5 font-medium wrap-break-word break-keep"
        />
        <CtaPill />
      </div>
      <span className="text-secondary flex shrink-0 items-center self-stretch pr-3 pl-2">
        <CloseGlyph className="size-5" />
      </span>
    </div>
  )
}

/**
 * 띠 — 회차 가이드 본문 맨 위·같이보기 폰 채팅·확장 사이드바에 끼운다. 높이 44, 설명은 한 줄 말줄임, 테두리 없음.
 * 사용자 웹 `NoticeSnackbarBand`와 같은 클래스다. 그림 폭은 확장 사이드바(380)다.
 */
export function NoticeBandPreview({ message }: { message: string }) {
  return (
    <div
      data-notice-preview="band"
      className="bg-notice-surface text-primary flex h-11 w-[380px] max-w-full items-center"
    >
      <div className="flex h-full min-w-0 flex-1 items-center gap-2.5 pl-3">
        <img
          src={MASCOT_SRC}
          alt=""
          className="size-8 shrink-0 object-contain"
        />
        <MessageText
          message={message}
          className="min-w-0 flex-1 truncate text-base leading-5 font-medium"
        />
        <CtaPill />
      </div>
      <span className="text-secondary flex h-full shrink-0 items-center pr-3 pl-2">
        <CloseGlyph className="size-5" />
      </span>
    </div>
  )
}

/** 미리보기 한 칸 — 위에 어디에 뜨는 모양인지 한 줄, 아래 그림. */
export function PreviewSlot({
  caption,
  children,
}: {
  caption: string
  children: ReactNode
}) {
  return (
    <div className="border-border flex flex-col gap-3 rounded-[12px] border px-6 py-5">
      <span className="text-secondary text-[12px]">{caption}</span>
      {children}
    </div>
  )
}
