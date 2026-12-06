import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import type { EventCommentResultInput } from '@/schemas/event-kurumi'
import { CommentForm } from './CommentForm'
import { CommentList } from './CommentList'
import { useKurumiName } from './kurumi-name'
import { BODY_FONT, CARD, HEAVY_FONT } from './kurumi-theme'
import { useKurumiAuthScope } from './use-kurumi-comments'
import { useKurumiNotify } from './use-kurumi-snackbar'

interface KurumiCommentsProps {
  /** 이 화면의 내 게임 결과 — 게임 1 인트로·친구 결과 화면이면 null. */
  result: EventCommentResultInput | null
}

/**
 * 훈수 댓글 — 두 게임 결과(내 결과·친구 결과)와 게임 1 인트로 맨 아래에 바로 이어 붙는 구역. 제목 · 쓰기 칸 ·
 * 최신순 목록 · 더 보기다. 읽기는 누구나, 쓰기는 회원·비회원 모두(비회원은 이름을 적는다). 이 구역이 보일 때만
 * 그려지므로 목록 요청도 그때 나간다(표지·문항·거래 중에는 부르지 않는다).
 *
 * 두 게임 훈수가 한 목록에 모인다. 쓴 사람의 게임 결과(`result` — 내 결과 화면의 결과, 인트로·친구 결과 화면이면
 * null)가 훈수에 함께 남고 목록에서 게임 이름 꼬리표와 함께 보인다.
 *
 * 스코프가 바뀌면(로그인·로그아웃) 쓰기 칸을 새로 그려 비회원 이름 칸이 들고 나게 한다.
 */
export function KurumiComments({ result }: KurumiCommentsProps) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const notify = useKurumiNotify()
  const authScope = useKurumiAuthScope()
  const titleId = useId()

  return (
    <section
      aria-labelledby={titleId}
      className={`mt-3 flex flex-col gap-4 p-4 md:p-6 ${CARD} ${BODY_FONT}`}
    >
      <div className="flex flex-col gap-1">
        <h2
          id={titleId}
          className={`m-0 text-xl leading-[1.3] break-keep text-(--ku-ink) md:text-2xl ${HEAVY_FONT}`}
        >
          {t('event.kurumi.comments.title', { name })}
        </h2>
        <p className="m-0 text-sm leading-normal font-medium break-keep text-(--ku-ink-soft)">
          {t('event.kurumi.comments.lead', { name })}
        </p>
      </div>
      <CommentForm
        key={authScope}
        isMember={authScope === 'member'}
        result={result}
      />
      <CommentList authScope={authScope} onNotify={notify} />
    </section>
  )
}
