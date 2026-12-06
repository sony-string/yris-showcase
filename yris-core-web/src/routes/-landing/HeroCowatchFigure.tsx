import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import {
  FRIEREN_SCENE_WIDTH,
  FRIEREN_SCENES,
  tmdbImageUrl,
  tmdbSceneSrcSet,
} from './frieren-episodes'

const STILL = FRIEREN_SCENES.playerStill

/** 패널 조각에 놓는 채팅 — 줄거리와 상관없는 반응만. 좁은 화면은 뒤의 두 줄만 보인다. */
const CHATS = ['host', 'friend', 'me'] as const

interface HeroCowatchFigureProps {
  /** 먼저 받을 그림인가(표지 LCP). 끄면 화면에 다가올 때 받는다. */
  isPriority?: boolean
}

/**
 * 표지 같이보기 문의 그림 — 프리렌 2화 재생 화면과 그 옆에 붙은 같이보기 패널 조각(정적).
 *
 * 문 오른쪽(좁은 화면은 아래)을 여백 없이 채운다 — 「화면」이 문 끝까지 이어진다. 재생 화면은 중립 회색
 * 조작부 없이 그림과 얇은 재생 막대만 두고(넷플릭스 모양을 흉내 내지 않는다, C-3), 구석에 「예시 화면」 표식을 둔다.
 * 코랄은 패널의 「재생 중 · 방장 기준」 점 하나뿐이다.
 *
 * 표지의 가장 큰 그림(LCP)이라 이 그림만 미루지 않고 먼저 받는다. 못 불러오면 어두운 면만 남는다.
 * 모바일 랜딩은 이 그림을 페이지 맨 끝 같이보기 카드에 쓰므로 `isPriority`를 끄고 다른 그림처럼 미룬다.
 */
export function HeroCowatchFigure({
  isPriority = true,
}: HeroCowatchFigureProps) {
  const { t } = useTranslation()
  const [hasFailed, setHasFailed] = useState(false)

  return (
    <figure className="border-landing-screen-line flex aspect-[4/3] size-full border-t sm:aspect-auto sm:min-h-64 lg:border-t-0 lg:border-l">
      <figcaption className="sr-only">
        {t('landing.hero.cowatch.figure')}
      </figcaption>
      <div aria-hidden className="relative min-w-0 flex-1 overflow-hidden">
        {!hasFailed && (
          <img
            src={tmdbImageUrl(STILL, 'w780')}
            srcSet={tmdbSceneSrcSet(STILL, FRIEREN_SCENE_WIDTH.playerStill)}
            sizes="(min-width: 1024px) 40vw, 70vw"
            alt=""
            loading={isPriority ? 'eager' : 'lazy'}
            fetchPriority={isPriority ? 'high' : 'auto'}
            draggable={false}
            onError={() => setHasFailed(true)}
            className="absolute inset-0 size-full object-cover object-[50%_40%]"
          />
        )}
        <span className="bg-landing-screen/70 absolute top-3 left-3 rounded-sm px-2 py-0.5 text-base font-bold">
          {t('landing.hero.cowatch.caption')}
        </span>
        <span className="bg-landing-screen/70 text-on-landing-screen-muted absolute top-3 right-3 rounded-sm px-1.5 py-0.5 text-sm">
          {t('landing.hero.cowatch.sample')}
        </span>
        <span className="bg-on-landing-screen/25 absolute inset-x-3 bottom-2.5 h-1 rounded-full">
          <span className="bg-on-landing-screen block h-full w-2/5 rounded-full" />
        </span>
      </div>
      <div
        aria-hidden
        className="bg-landing-screen border-landing-screen-line flex w-32 shrink-0 flex-col gap-3 overflow-hidden border-l p-3 sm:w-44 lg:w-52 lg:p-4"
      >
        <p className="text-on-landing-screen-muted text-landing-ui flex items-center gap-1.5 font-bold">
          <img
            src="/images/yris-logo.png"
            alt=""
            loading="lazy"
            className="size-4 rounded-sm object-contain"
          />
          <span className="truncate">{t('landing.hero.cowatch.brand')}</span>
        </p>
        <div className="flex flex-col gap-1">
          <p className="font-heading text-base leading-tight font-bold break-keep">
            {t('landing.hero.cowatch.room')}
          </p>
          <p className="text-on-landing-screen text-landing-ui inline-flex items-center gap-1.5 font-bold">
            <span className="bg-landing-screen-coral size-1.5 shrink-0 rounded-full" />
            <span className="truncate">{t('landing.hero.cowatch.status')}</span>
          </p>
        </div>
        <ul className="border-landing-screen-line flex flex-col gap-2 border-t pt-3">
          {CHATS.map((id) => (
            <li
              key={id}
              className={`text-landing-ui flex-col gap-0.5 leading-snug break-keep ${id === 'host' ? 'hidden sm:flex' : 'flex'}`}
            >
              <span className="text-on-landing-screen-muted font-bold">
                {t(`landing.hero.cowatch.chat.${id}.name`)}
              </span>
              <span>{t(`landing.hero.cowatch.chat.${id}.text`)}</span>
            </li>
          ))}
        </ul>
        <p className="bg-landing-screen-raised text-on-landing-screen-muted text-landing-ui mt-auto hidden h-9 items-center rounded-full px-3 sm:flex">
          {t('landing.hero.cowatch.placeholder')}
        </p>
      </div>
    </figure>
  )
}
