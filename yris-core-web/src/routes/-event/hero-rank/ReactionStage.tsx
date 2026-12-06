import { useTranslation } from 'react-i18next'

export type RoundState = 'waiting' | 'go' | 'early' | 'hit'

interface ReactionStageProps {
  round: RoundState
  /** 방금 잰 반응 시간 — 맞혔을 때만 보인다. */
  lastMs: number | undefined
}

/** 『원펀맨』 1화의 괴인(공식 스틸, TMDB). 출처는 화면 맨 아래 출처 줄에 있다. */
const MONSTER_SRC = '/images/event/hero-rank/monster.webp'

/** 기다리는 동안의 도시 실루엣 — 직접 그린 장식. */
function CitySkyline() {
  return (
    <svg
      viewBox="0 0 320 90"
      preserveAspectRatio="none"
      aria-hidden="true"
      className="absolute inset-x-0 bottom-0 h-24 w-full"
    >
      <path
        d="M0 90V52h22V30h18v22h14V18h26v34h12V40h20v50h8V24h30v40h10V36h18v54h12V12h24v44h14V34h22v56h10V46h20v44Z"
        fill="var(--hr-ink)"
        opacity="0.85"
      />
    </svg>
  )
}

/** 노랑·먹 경고 띠 — 「괴인 출현!」 때 무대 위아래에서 흘러간다. */
const CAUTION_BAND =
  'absolute inset-x-0 h-5 animate-[hr-stripes_0.5s_linear_infinite] bg-[repeating-linear-gradient(-45deg,var(--hr-yellow)_0_12px,var(--hr-ink)_12px_24px)] bg-size-[34px_34px] motion-reduce:animate-none'

/**
 * 반응 속도 시험의 무대 — 기다리는 동안은 하늘과 도시 실루엣, 「괴인 출현!」이면 한 장면 안에 괴인·빨간 경보 깜빡임·
 * 경고 띠·집중선·글자가 한꺼번에 뜬다(서서히 나타나는 움직임이 없다 — 보이는 순간이 늦어지면 반응 시간에 섞인다).
 * 맞히면 「격파!」와 반응 시간, 일찍 누르면 어두운 화면에 실격을 띄운다.
 *
 * 괴인 그림은 늘 깔아 두고 보일 때만 켠다 — 출현 순간에 그림을 받거나 푸느라 늦게 뜨지 않게.
 */
export function ReactionStage({ round, lastMs }: ReactionStageProps) {
  const { t } = useTranslation()
  const isGo = round === 'go'

  return (
    <span
      className={`relative flex size-full items-center justify-center overflow-hidden ${
        round === 'hit' ? 'bg-(--hr-yellow)' : 'bg-(--hr-ink)'
      } ${isGo ? 'animate-[hr-shake_0.25s_ease-out] motion-reduce:animate-none' : ''}`}
    >
      <img
        src={MONSTER_SRC}
        alt=""
        width={248}
        height={216}
        className={`absolute inset-0 size-full object-cover object-[50%_35%] ${
          isGo
            ? 'opacity-100'
            : round === 'hit'
              ? 'opacity-50 grayscale'
              : 'opacity-0'
        }`}
      />

      {round === 'waiting' && (
        <span className="absolute inset-0 flex flex-col items-center justify-center gap-2 bg-[linear-gradient(#bfe3ff,#eaf6ff)]">
          <span className="flex items-center gap-2 text-xl font-black text-(--hr-ink)">
            <span
              aria-hidden="true"
              className="size-3 animate-[hr-blink_1s_ease-in-out_infinite] rounded-full bg-(--hr-red) motion-reduce:animate-none"
            />
            {t('event.heroRank.reaction.wait')}
          </span>
          <CitySkyline />
        </span>
      )}

      {round === 'early' && (
        <span className="relative animate-[hr-shake_0.3s_ease-out] text-2xl font-black text-white motion-reduce:animate-none">
          {t('event.heroRank.reaction.early')}
        </span>
      )}

      {/* 빨간 경보는 0.5초에 한 번 — 1초에 세 번 넘게 번쩍이지 않게(광과민 기준). */}
      {isGo && (
        <>
          <span className="absolute inset-0 animate-[hr-alarm_0.5s_steps(2,start)_infinite] bg-(--hr-red) opacity-40 motion-reduce:animate-none" />
          <span className="absolute -inset-1/2 animate-[hr-spin_5s_linear_infinite] bg-[repeating-conic-gradient(rgba(255,255,255,0.4)_0deg_3deg,transparent_3deg_12deg)] mix-blend-overlay motion-reduce:animate-none" />
          <span className={`${CAUTION_BAND} top-0`} />
          <span className={`${CAUTION_BAND} bottom-0`} />
        </>
      )}

      {(isGo || round === 'hit') && (
        <span
          className={`relative rounded-xl border-[3px] border-(--hr-ink) bg-white px-4 py-1 text-3xl font-black text-(--hr-red) shadow-[4px_4px_0_var(--hr-ink)] ${
            isGo
              ? 'animate-[hr-slam_0.2s_ease-out_both] motion-reduce:animate-none'
              : ''
          }`}
        >
          {isGo
            ? t('event.heroRank.reaction.go')
            : t('event.heroRank.reaction.hit', { ms: lastMs ?? 0 })}
        </span>
      )}
    </span>
  )
}
