import { useState, type ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import { track } from '@/lib/analytics'
import {
  COWATCH_SCENES,
  cowatchSceneSrcSet,
  type CowatchScene,
} from './closing-stills'
import { tmdbImageUrl } from './frieren-episodes'
import { PosterMarquee } from './PosterMarquee'

/**
 * 장면 칸 — 16:9 그림의 높이가 가이드 갈래 포스터(2:3, `MARQUEE_CELL`)의 높이와 같도록 폭을 잡았다
 * (그림 폭 = 포스터 폭 × 8/3: 268 · 352 · 428px). 오른쪽 틈은 칸 안에 넣어 두 벌 폭이 정확히 같다.
 */
const SCENE_CELL = 'w-70 shrink-0 pr-3 sm:w-91 lg:w-111 lg:pr-4'

// 위 칸의 그림 폭.
const SIZES = '(min-width: 1024px) 428px, (min-width: 640px) 352px, 268px'

/** 장면 한 칸이 흐르는 시간(초) — 포스터 칸(6초)과 같은 초당 픽셀이 되게 칸 폭 비율(약 2.5배)을 곱했다. */
const SECONDS_PER_SCENE = 15

/** 장면 칸은 넓어서 세 장이면 카드 폭을 넘는다. */
const MIN_SCENE_SET = 3

interface CowatchSceneMarqueeProps {
  /** 같이보기 목록의 우리 작품 id → 같이보기 작품 id. `null`이면 정적 장면 전부를 링크 없이 흘린다. */
  links: ReadonlyMap<number, number> | null
}

/**
 * 같이보기 갈래의 장면 줄 — 같이보기 작품 목록에 있는 작품의 회차 장면(가로 16:9)이 오른쪽으로 천천히 흐른다.
 *
 * 목록을 받으면 그 목록에 있는 작품만 남기고 칸마다 그 작품으로 거른 로비(`/cowatch?cowatchTitleId=`)로
 * 이어 준다. 받기 전·실패·이어진 작품이 없으면 정적 장면(`closing-stills.ts`) 전부를 링크 없는 장식으로
 * 흘린다 — 줄 높이가 같아 목록이 와도 카드가 출렁이지 않는다. 칸 아래 한 줄은 「작품 · N화」(14/15px)다.
 * 그림이 안 오면 그 칸을 빼고, 전부 안 오면 줄째 걷는다.
 */
export function CowatchSceneMarquee({ links }: CowatchSceneMarqueeProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const [failed, setFailed] = useState<ReadonlySet<string>>(() => new Set())

  const usable = COWATCH_SCENES.filter((scene) => !failed.has(scene.path))
  const listed = usable.filter((scene) => links?.has(scene.animeId) === true)
  const isLinked = listed.length > 0
  const scenes = isLinked ? listed : usable
  if (scenes.length === 0) return null

  function handleSceneError(path: string) {
    setFailed((previous) => new Set(previous).add(path))
  }

  return (
    <PosterMarquee
      label={isLinked ? t('landing.closing.cowatchWallLabel') : undefined}
      count={scenes.length}
      isReversed
      secondsPerItem={SECONDS_PER_SCENE}
      minSetLength={MIN_SCENE_SET}
      renderItem={(index, isClone, key) => {
        const scene = scenes[index]
        if (scene === undefined) return null
        const title = scene.title[language]
        const cowatchTitleId = links?.get(scene.animeId)
        const body = (
          <SceneBody
            scene={scene}
            caption={t('landing.closing.stillCaption', {
              title,
              n: scene.episode,
            })}
            onError={() => handleSceneError(scene.path)}
          />
        )
        return (
          <li
            key={key}
            aria-hidden={(isLinked && isClone) || undefined}
            className={`min-w-0 ${SCENE_CELL}`}
          >
            {isLinked && cowatchTitleId !== undefined ? (
              <Link
                to="/cowatch"
                search={{ cowatchTitleId }}
                tabIndex={isClone ? -1 : undefined}
                onClick={() =>
                  track('landing_cta_click', { cta_id: 'catalog_scene' })
                }
                aria-label={t('landing.closing.cowatchPosterLink', { title })}
                className="group/scene focus-visible:outline-on-landing-screen flex flex-col gap-2 rounded-md focus-visible:outline-2 focus-visible:outline-offset-4"
              >
                {body}
              </Link>
            ) : (
              <span className="flex flex-col gap-2">{body}</span>
            )}
          </li>
        )
      }}
    />
  )
}

interface SceneBodyProps {
  scene: CowatchScene
  caption: string
  onError: () => void
}

/** 16:9 그림 + 「작품 · N화」 한 줄. 올리면(링크일 때) 2px 떠오르며 테두리가 짙어진다. */
function SceneBody({ scene, caption, onError }: SceneBodyProps): ReactNode {
  return (
    <>
      <span className="border-landing-screen-line bg-landing-screen-raised group-hover/scene:border-on-landing-screen-muted relative block aspect-video w-full overflow-hidden rounded-md border transition duration-(--duration-fast) ease-out group-hover/scene:-translate-y-0.5 motion-reduce:transition-none">
        <img
          src={tmdbImageUrl(scene.path, 'w780')}
          srcSet={cowatchSceneSrcSet(scene.path)}
          sizes={SIZES}
          alt=""
          loading="lazy"
          decoding="async"
          onError={onError}
          className="absolute inset-0 size-full object-cover"
        />
      </span>
      <span className="lg:text-landing-label text-on-landing-screen truncate text-base font-medium whitespace-nowrap">
        {caption}
      </span>
    </>
  )
}
