import { useTranslation } from 'react-i18next'
import { GradeLabel } from './GradeLabel'
import { memberNumberOf, rankOf } from './hero-rank-data'
import type { Grade, Strengths } from './hero-rank-data'
import { portraitOf } from './license-portrait'
import { Barcode, Emblem, Portrait } from './LicenseParts'
import { FOCUS_RING } from './hr-theme'

interface LicenseFrontProps {
  grade: Grade
  total: number
  strengths: Strengths | null
  name: string
  onNameChange: (name: string) => void
  /** 이름 칸에서 손을 뗐을 때 — 방문 기록의 결과에 이름을 담는다. */
  onNameCommit: () => void
}

/** 이름 칸 최대 글자 수 — 댓글 이름 칸(2~12자)과 같다. */
export const LICENSE_NAME_MAX = 12

/** 등급마다 회원증 아래에 적힌 활동 조건 — 원작 협회 규칙을 놀이로 옮긴 것. */
const DUTY_KEY: Record<Grade, string> = {
  S: 'event.heroRank.license.dutyS',
  A: 'event.heroRank.license.dutyA',
  B: 'event.heroRank.license.dutyB',
  C: 'event.heroRank.license.dutyC',
  fail: 'event.heroRank.license.dutyFail',
}

/** 회원증 결 — 지폐처럼 가는 물결 줄을 옅게 깐다. */
const GUILLOCHE = {
  backgroundImage:
    'repeating-radial-gradient(circle at 100% 0%, rgba(230, 57, 70, 0.07) 0 2px, transparent 2px 9px)',
} as const

/**
 * 회원증 앞면 — 빨간 머리띠(협회 문장·「히어로 협회 회원증」), 사진 칸, 이름(직접 적는 칸, 안 적어도 된다)·등급과
 * 순위·회원 번호·발급일, 특기·보완 과제, 바코드와 등급의 활동 조건, 등급 도장. 위로 홀로그램 빛이 지나간다.
 */
export function LicenseFront({
  grade,
  total,
  strengths,
  name,
  onNameChange,
  onNameCommit,
}: LicenseFrontProps) {
  const { t, i18n } = useTranslation()
  const isPass = grade !== 'fail'
  const number = memberNumberOf(total)
  const issued = new Date().toLocaleDateString(i18n.language)
  const best = strengths === null ? 'Even' : capitalize(strengths.best)
  const worst = strengths === null ? 'Even' : capitalize(strengths.worst)

  return (
    <div className="relative overflow-hidden rounded-[22px] border-[3px] border-(--hr-ink) bg-(--hr-card) shadow-[6px_6px_0_var(--hr-ink)]">
      <div className="flex items-center gap-2.5 bg-(--hr-red) px-4 py-2 text-white">
        <Emblem className="h-8 w-7 shrink-0" />
        <p className="flex flex-col leading-tight">
          <span className="text-[10px] font-black tracking-[0.2em] opacity-90">
            HERO ASSOCIATION
          </span>
          <span className="text-base font-black">
            {t('event.heroRank.license.title')}
          </span>
        </p>
        <span className="ml-auto rounded-md border-2 border-white/70 px-1.5 text-[10px] font-black tracking-widest">
          MEMBER
        </span>
      </div>

      <div style={GUILLOCHE} className="flex flex-col gap-3 px-4 pt-4 pb-4">
        <div className="flex gap-3.5">
          <Portrait grade={grade} hero={portraitOf(grade)} />
          <div className="flex min-w-0 flex-1 flex-col gap-1.5">
            <label className="flex flex-col">
              <span className="text-[11px] font-black text-(--hr-ink-soft)">
                {t('event.heroRank.license.name')}
              </span>
              <input
                value={name}
                onChange={(event) => onNameChange(event.target.value)}
                onBlur={onNameCommit}
                maxLength={LICENSE_NAME_MAX}
                placeholder={t('event.heroRank.license.namePlaceholder')}
                className={`w-full min-w-0 border-b-2 border-dashed border-(--hr-ink)/40 bg-transparent pb-0.5 text-xl font-black placeholder:text-(--hr-ink-soft)/60 ${FOCUS_RING}`}
              />
            </label>
            <h1
              id="hero-rank-result-title"
              className="text-[28px] leading-tight font-black text-(--hr-red)"
            >
              <GradeLabel grade={grade} rank={rankOf(total)} />
            </h1>
            <dl className="grid grid-cols-2 gap-x-3 text-[11px] font-bold">
              <dt className="text-(--hr-ink-soft)">
                {t('event.heroRank.license.number')}
              </dt>
              <dt className="text-(--hr-ink-soft)">
                {t('event.heroRank.license.issued')}
              </dt>
              <dd
                className={`text-sm font-black ${number === null ? '' : 'font-mono'}`}
              >
                {number ?? t('event.heroRank.license.pending')}
              </dd>
              <dd className="text-sm font-black">{issued}</dd>
            </dl>
          </div>
        </div>

        <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-3 gap-y-1 rounded-xl border-2 border-(--hr-ink) bg-(--hr-paper) px-3 py-2 text-sm">
          <dt className="text-xs font-black text-(--hr-red)">
            {t('event.heroRank.license.best')}
          </dt>
          <dd className="font-bold break-keep">
            {t(`event.heroRank.license.best${best}`)}
          </dd>
          <dt className="text-xs font-black text-(--hr-ink-soft)">
            {t('event.heroRank.license.worst')}
          </dt>
          <dd className="font-bold break-keep">
            {t(`event.heroRank.license.worst${worst}`)}
          </dd>
        </dl>

        <div className="flex items-end justify-between gap-3">
          <div className="flex min-w-0 flex-col gap-1">
            <Barcode code={number ?? '0000'} />
            <p className="text-[11px] font-bold break-keep text-(--hr-ink-soft)">
              {t(DUTY_KEY[grade])}
            </p>
          </div>
          <span
            aria-hidden="true"
            className={`flex size-20 shrink-0 animate-[hr-stamp_0.5s_ease-out_0.2s_both] flex-col items-center justify-center rounded-full border-[5px] bg-white/80 font-black motion-reduce:animate-none ${
              isPass
                ? 'border-(--hr-red) text-(--hr-red)'
                : 'border-(--hr-ink) text-(--hr-ink)'
            }`}
          >
            {isPass ? (
              <>
                <span className="text-3xl leading-none">{grade}</span>
                <span className="text-[10px]">CLASS</span>
              </>
            ) : (
              <span className="text-base">
                {t('event.heroRank.grade.fail')}
              </span>
            )}
          </span>
        </div>
      </div>

      {/* 홀로그램 — 빛 한 줄기가 카드 위를 비스듬히 지나간다. */}
      <span
        aria-hidden="true"
        className="pointer-events-none absolute inset-0 animate-[hr-shine_4s_ease-in-out_infinite] bg-[linear-gradient(115deg,transparent_38%,rgba(255,255,255,0.7)_48%,rgba(255,210,63,0.45)_52%,transparent_62%)] bg-size-[250%_100%] mix-blend-soft-light motion-reduce:hidden"
      />
    </div>
  )
}

function capitalize(value: string): string {
  return value.charAt(0).toUpperCase() + value.slice(1)
}
