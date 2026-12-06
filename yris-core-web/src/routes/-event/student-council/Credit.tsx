import { useTranslation } from 'react-i18next'
import { TMDB_LOGO_SRC, TMDB_NOTICE } from '@/components/Footer'
import { BODY_FONT } from './sc-theme'

/** 출처 글자 — 흐리게 둔다. TMDB 로고에는 걸지 않는다(받은 원본 색 그대로 보이게). */
const DIM = 'm-0 opacity-65'

/**
 * 출처 줄 — 화면 맨 아래. 이 이벤트는 사이트 바닥줄이 없어 작품 그림(TMDB)·캐릭터 그림 출처와 TMDB 고지를
 * 여기에 적는다. TMDB 로고·고지 원문은 사이트 바닥줄(`Footer`)의 것을 그대로 쓴다 — 고지는 TMDB가 정한
 * 영어 원문이라 번역하지 않는다. 로고는 바닥줄과 같은 높이(12px)로, 구석 Yris 로고보다 눈에 덜 띄게 둔다
 * (TMDB 규정).
 *
 * 휴대폰은 로고를 고지 위에 쌓고, PC는 고지 왼쪽에 둔다. 로고 칸 높이가 글줄 높이(1.5em)라 고지가 두 줄로
 * 넘어가도 로고는 첫 줄에 붙는다.
 *
 * 맨 끝에 Yris가 이 작품의 원작자·제작사·권리사와 관계없다는 고지를 단다(언어별 문구). 이 글자도 이 페이지
 * 글꼴(Gothic A1 Medium subset)로 그리므로, 문구를 바꾸면 `scripts/event-fonts/subset-student-council.py`를
 * 다시 돌린다.
 */
export function Credit() {
  const { t } = useTranslation()

  return (
    <div
      className={`mt-auto flex flex-col gap-0.5 text-[11px] leading-[1.5] font-medium text-(--sc-ink) ${BODY_FONT}`}
    >
      <p className={DIM}>{t('event.studentCouncil.credit.artwork')}</p>
      <p className={DIM}>{t('event.studentCouncil.credit.characters')}</p>
      <div className="mt-1 flex flex-col items-start gap-1 lg:flex-row lg:gap-2">
        <span className="flex h-[1.5em] shrink-0 items-center">
          <img
            src={TMDB_LOGO_SRC}
            alt="TMDB"
            width={92}
            height={12}
            loading="lazy"
            draggable={false}
            className="h-3 w-auto"
          />
        </span>
        <p lang="en" className={`min-w-0 ${DIM}`}>
          {TMDB_NOTICE}
        </p>
      </div>
      <p className={`mt-1 ${DIM}`}>
        {t('event.studentCouncil.credit.disclaimer')}
      </p>
    </div>
  )
}
