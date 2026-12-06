import type { ReactNode } from 'react'
import { Trans, useTranslation } from 'react-i18next'

/**
 * 고지 문장 하나 — 근거는 `temp/landing/R7-notes.md`(약관·처리방침 조항과 확장 코드).
 * - `scenes`: 장면 이미지(TMDB 스틸·배경)는 예시이고 권리는 각 권리자에게
 * - `works`: 작품명·이미지는 실제 작품의 것이고 Yris는 그 작품·제작사와 무관
 * - `activity`: 채팅·시청 인원 등 활동 수치는 예시(같이보기 목업)
 * - `extension`: 확장 프로그램이 읽는 것(재생 위치·상태)과 하는 것(재생·멈춤·위치 이동)
 * - `noStore`: 화면 글자(자막 포함)는 읽지 않고 영상·자막은 저장·제공하지 않음
 * - `contact`: 권리자 요청 메일
 *
 * Netflix·TVING·쿠팡플레이와 제휴 관계가 없다는 고지는 사이트 푸터(`footer.ottNotice`)가 늘 밝혀 여기 두지 않는다.
 */
export type LandingNoteItem =
  'scenes' | 'works' | 'activity' | 'extension' | 'noStore' | 'contact'

/** 권리자 요청을 받는 주소 — 사이트 푸터(`components/Footer.tsx`)의 문의 메일과 같다. 번역 대상이 아니다. */
const CONTACT_EMAIL = 'yris.anime@gmail.com'

interface LandingNotesProps {
  /** 그 구성에 필요한 문장만, 읽는 순서대로. */
  items: readonly LandingNoteItem[]
}

/**
 * 랜딩 고지 모음 — 실제 작품 이미지·예시 수치·확장 프로그램이 하는 일을 페이지 맨 끝(푸터 바로 위) 「참고」
 * 목록 하나에 모은다. 섹션마다 붙이지 않아 같은 문장이 한 번만 나온다. PC는 마무리, 모바일은 맨 끝 같이보기
 * 카드가 단다. 그림 위 「예시 화면」 표식과 같이보기 「OTT*」 각주는 그 자리에서 읽어야 뜻이 통해 여기로 옮기지 않는다.
 *
 * 푸터 고지와 같은 12px·줄높이 20px 회색 글씨(`text-sm leading-5`)다. 줄 길이는 읽기 좋은 폭(720px)에서 끊는다.
 */
export function LandingNotes({ items }: LandingNotesProps) {
  const { t } = useTranslation()

  return (
    <div className="border-border text-secondary mt-10 flex max-w-180 flex-col gap-1.5 border-t pt-5 break-keep">
      <p className="text-landing-ui font-bold">
        {t('landing.imageNote.title')}
      </p>
      <ul className="flex list-disc flex-col gap-1 pl-[1.1em] text-sm leading-5 text-pretty">
        {items.map((item) => (
          <li key={item}>
            {item === 'contact' ? (
              <Trans
                t={t}
                i18nKey="landing.imageNote.contact"
                values={{ email: CONTACT_EMAIL }}
                components={{ mail: <NoteMailLink /> }}
              />
            ) : (
              t(`landing.imageNote.${item}`)
            )}
          </li>
        ))}
      </ul>
    </div>
  )
}

interface NoteMailLinkProps {
  /** 링크 글자(메일 주소)는 번들 문장의 태그 안쪽을 `<Trans>`가 채운다. */
  children?: ReactNode
}

/** 고지문 안 메일 링크 — 메일 앱을 연다. 푸터 메일 링크처럼 밑줄로 링크임을 보인다. */
function NoteMailLink({ children }: NoteMailLinkProps) {
  return (
    <a
      href={`mailto:${CONTACT_EMAIL}`}
      className="focus-visible:outline-accent rounded-sm underline underline-offset-2 focus-visible:outline-2 focus-visible:outline-offset-2"
    >
      {children}
    </a>
  )
}
