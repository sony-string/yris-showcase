import type { ReactNode, RefObject } from 'react'
import { useTranslation } from 'react-i18next'
import { FriendResultCard } from './FriendResultCard'
import { HexFrame } from './HexFrame'
import { ScreenHeader } from './ScreenHeader'
import { HEROINES } from './quiz-data'
import type { Heroine } from './quiz-data'
import { BODY_FONT, BUTTON } from './sc-theme'

interface QuizStartProps {
  /** 공유 카드 — 페이지가 공유 상태를 들고 그려 내려 준다. */
  shareCard: ReactNode
  /** 공유 주소로 들어왔을 때 친구가 받은 히로인 — 있으면 「친구의 결과」와 「나도 해 보기」를 보인다. */
  friend?: Heroine
  /** 「시작하기」 — 설문 공지가 이 버튼을 덮지 않게 페이지가 자리를 잰다. */
  startButtonRef?: RefObject<HTMLButtonElement | null>
  onStart: () => void
}

/** 공식 키 비주얼(TMDB, 글자 없는 가로 그림) — 출처는 화면 맨 아래 출처 줄. */
const KEY_VISUAL_DIR = '/images/event/student-council'

/**
 * 시작 화면 — 작품 이름·제목·설명·개그 한 줄과 복선 한 줄(「히로인이 전부 여자라고는 안 했습니다」), 공식 키
 * 비주얼, 결과 후보 5명 육각형 판, 「시작하기」, 공유 카드.
 * 친구의 공유 주소로 들어오면 키 비주얼 자리에 「친구의 결과」를 두고 버튼을 「나도 해 보기」로 바꾼다.
 *
 * 휴대폰은 위 순서대로 한 줄로 쌓는다. PC는 두 칸이다 — 키 비주얼(또는 친구의 결과)과 히로인 판만 오른쪽 칸 맨
 * 위로 옮기고 나머지는 왼쪽 칸에 그대로 쌓는다. 마지막 줄(공유 카드)이 남는 높이를 받아, 오른쪽 칸이 왼쪽 줄
 * 사이를 벌리지 않는다. 판의 이름은 그림 대체 텍스트로만 둔다.
 */
export function QuizStart({
  shareCard,
  friend,
  startButtonRef,
  onStart,
}: QuizStartProps) {
  const { t } = useTranslation()

  return (
    <div className="flex flex-col gap-5 lg:grid lg:grid-cols-[minmax(0,520fr)_minmax(0,506fr)] lg:grid-rows-[auto_auto_auto_1fr] lg:items-start lg:gap-x-16 lg:gap-y-6 lg:pt-18">
      <ScreenHeader size="start" className="lg:gap-6" />
      <div className={`flex flex-col gap-2.5 ${BODY_FONT}`}>
        <p className="m-0 text-[16px] leading-[1.6] font-bold break-keep lg:text-[19px] [&:lang(ko)]:max-w-[19em]">
          {t('event.studentCouncil.description')}
        </p>
        <p className="m-0 w-fit -rotate-1 rounded-[8px] border-2 border-(--sc-ink) bg-(--sc-yellow) px-2.5 py-1 text-[14px] leading-[1.4] font-black break-keep lg:text-[16px]">
          {t('event.studentCouncil.kicker')}
        </p>
        <p className="m-0 text-[13px] leading-[1.4] font-bold break-keep lg:text-[15px]">
          {t('event.studentCouncil.hint')}
        </p>
      </div>
      <div className="flex flex-col gap-5 lg:col-start-2 lg:row-span-4 lg:row-start-1 lg:gap-6">
        {friend === undefined ? (
          <img
            src={`${KEY_VISUAL_DIR}/key-visual-1280.webp`}
            srcSet={`${KEY_VISUAL_DIR}/key-visual-640.webp 640w, ${KEY_VISUAL_DIR}/key-visual-1280.webp 1280w`}
            // 휴대폰은 본문 폭(최대 560 − 좌우 여백 40), PC는 오른쪽 칸(최대 506)이다.
            sizes="(min-width: 1024px) 506px, (min-width: 560px) 520px, calc(100vw - 40px)"
            alt={t('event.studentCouncil.keyVisualAlt')}
            width={1280}
            height={720}
            loading="eager"
            decoding="async"
            draggable={false}
            className="aspect-video w-full rounded-[14px] border-3 border-(--sc-ink) bg-(--sc-paper) object-cover shadow-[6px_6px_0_var(--sc-teal)]"
          />
        ) : (
          <FriendResultCard heroine={friend} />
        )}
        <ul className="m-0 grid list-none grid-cols-[repeat(5,minmax(0,84px))] justify-center justify-items-center gap-x-2 p-0 lg:grid-cols-[repeat(5,minmax(0,100px))] lg:gap-x-3 lg:rounded-[20px] lg:border-3 lg:border-(--sc-ink) lg:bg-(--sc-paper) lg:px-5 lg:py-7 lg:shadow-[8px_8px_0_var(--sc-yellow)]">
          {HEROINES.map((heroine) => (
            <li key={heroine.id} className="w-full">
              <HexFrame heroine={heroine} size="board" isEager />
            </li>
          ))}
        </ul>
      </div>
      <button
        ref={startButtonRef}
        type="button"
        onClick={onStart}
        className={`${BUTTON.primary} h-15.5 w-full px-8 lg:h-17 lg:w-fit lg:px-11`}
      >
        {t(
          friend === undefined
            ? 'event.studentCouncil.start'
            : 'event.studentCouncil.friend.start',
        )}
      </button>
      {shareCard}
    </div>
  )
}
