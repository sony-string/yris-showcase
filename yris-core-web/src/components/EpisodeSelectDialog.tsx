import { useCallback, useId, useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Dialog } from '@astryxdesign/core/Dialog'
import { Icon } from '@astryxdesign/core/Icon'
import { Spinner } from '@astryxdesign/core/Spinner'
import { useTranslation } from 'react-i18next'
import { episodesQueryOptions } from '@/api/episodes'
import { AnimeCover } from '@/components/AnimeCover'
import {
  EpisodeModeTabs,
  type EpisodeDialogView,
} from '@/components/EpisodeModeTabs'
import { RecallPanel } from '@/components/RecallPanel'
import { useDismissedOnce } from '@/hooks/use-dismissed-once'
import { itemDisplayNumber } from '@/hooks/use-display-episode'
import { useLanguage } from '@/hooks/use-language'
import { useRecallChat } from '@/hooks/use-recall-chat'
import { readRecallMemo } from '@/lib/recall-session'
import { STORAGE_KEYS } from '@/lib/storage'
import { track, type EpisodeDialogFrom } from '@/lib/analytics'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import type { EpisodeRef } from '@/lib/reading-history'

/**
 * 회차 선택 모달 (FDH-100 · SPEC-FDH-26-episode-dialog ED-g — Figma `EpisodeModal` 21:21 정합).
 *
 * 시안 구조 그대로: 좌측 cover-slot + 우측 폼("가이드 기준 위치" 라벨 · 작품 제목 · 안내문 ·
 * 시즌/회차 셀렉트 2단 · CTA "이 회차 기준으로 가이드 보기" · 우상단 닫기 칩). 확정은 CTA가
 * 한다 — 항목 클릭 즉시 이동이 아니다. **회차 셀렉터는 번호만 노출한다**(Figma 컴포넌트 설명 —
 * C-1 스포일러-세이프: 회차 제목 미표시. API `title`은 계약 유지·표시만 안 한다).
 *
 * 라우팅하지 않는다(ED-c) — 선택은 `onSelect(ref)` resolve로 끝나고 navigate는 소비자 몫(LD-3).
 * 셀렉트의 펼침 목록은 네이티브 `<select>`에 위임한다(닫힌 상태만 시안 스킨 — ED-g).
 *
 * **회차 추론 패널 자리(FDH-257 · SPEC-FDH-112-web §2.1 · core-web #244)** — 오른쪽 칸 맨 위 두 갈래 탭
 * [회차 직접 고르기 | 장면으로 찾기]가 칸을 폼과 챗봇 패널로 바꾼다. 탭은 로그인·회차 목록 상태와 무관하게 늘
 * 보이고, 두 상태에서 같은 자리에 선다. 활성 대화는 이 모달이 보관(`useRecallChat`)해 폼에 다녀와도 이어지고
 * (SD-5), 대화 메모에 복구 정보가 있으면 패널로 열린다. 후보 이동도 같은 `onSelect`다(진행도 쓰기 없음 — SD-3).
 * 폭은 패널 때문에 720px로 넓어졌다(SPEC-FDH-26-episode-dialog 역반영 필요).
 *
 * 「장면으로 찾기」를 한 번도 열지 않은 브라우저에는 그 탭을 가리키는 첫 방문 안내가 뜬다(core-web #244). 닫기 또는
 * 「장면으로 찾기」 열기(탭 · 복구 정보로 바로 열림)로 다시 뜨지 않고, 로그아웃해도 기록이 남는다.
 */
export function EpisodeSelectDialog({
  animeId,
  title,
  coverAssetUrl,
  current,
  openFrom,
  isOpen,
  onSelect,
  onClose,
}: {
  animeId: number
  title: string
  coverAssetUrl: string | null
  /** 초기 선택 문맥(케이스 #10) — 최근 조회 판정값 또는 1화 하한. */
  current: EpisodeRef
  /** 모달을 연 곳 — 회차 목록 요청이 이용 기록용 헤더로 싣는다. */
  openFrom: EpisodeDialogFrom
  isOpen: boolean
  /** 고른 회차와 고른 방법 — 폼 CTA면 `list`, 회차 추론 후보면 `finder`. */
  onSelect: (next: EpisodeRef, method: 'list' | 'finder') => void
  onClose: () => void
}) {
  const { t } = useTranslation()
  const lang = useLanguage()
  const query = useQuery({
    ...episodesQueryOptions(animeId, lang, openFrom),
    enabled: isOpen,
  })

  // 사용자가 만진 선택만 UI 상태로 든다(서버 데이터 복사 금지) — 유효 선택은 렌더마다
  // current와 목록으로 파생한다(목록에 없는 회차면 첫 시즌·첫 회차로 하한).
  const [picked, setPicked] = useState<EpisodeRef | null>(null)
  // 오른쪽 칸이 폼인가 패널인가 — 대화 메모에 복구 정보가 있으면 패널로 연다(§2.1 5).
  const [view, setView] = useState<EpisodeDialogView>(() =>
    readRecallMemo(animeId)?.pending ? 'panel' : 'form',
  )
  // 첫 방문 안내 — 패널이 한 번이라도 열리면(어느 길이든) 닫은 것으로 친다.
  const coachmark = useDismissedOnce(
    STORAGE_KEYS.recallCoachmark,
    view === 'panel',
  )
  const tabIds = useTabIds()
  const formTabRef = useRef<HTMLButtonElement>(null)
  // 대화 상태 기계가 이 콜백을 들고 있다 — 렌더마다 바뀌면 넘겨주는 효과가 매번 다시 돈다.
  const handleRecallSelect = useCallback(
    (next: EpisodeRef) => onSelect(next, 'finder'),
    [onSelect],
  )
  const chat = useRecallChat({
    animeId,
    isPanelVisible: isOpen && view === 'panel',
    onSelect: handleRecallSelect,
  })

  const seasons = query.data?.seasons
  const base = picked ?? current
  const selectedSeason =
    seasons === undefined
      ? null
      : (seasons.find((season) => season.seasonNumber === base.season) ??
        seasons[0] ??
        null)
  const selectedEpisode =
    selectedSeason === null
      ? null
      : (selectedSeason.episodes.find(
          (episode) => episode.episodeNumber === base.episode,
        ) ??
        selectedSeason.episodes[0] ??
        null)

  function handleOpenChange(nextOpen: boolean) {
    if (!nextOpen) onClose()
  }

  function handleSeasonChange(seasonNumber: number) {
    const season = seasons?.find((s) => s.seasonNumber === seasonNumber)
    setPicked({
      season: seasonNumber,
      episode: season?.episodes[0]?.episodeNumber ?? 1,
    })
  }

  function handleViewChange(next: EpisodeDialogView) {
    if (next === view) return
    if (next === 'panel') {
      chat.enterPanel()
      track('chat_open', { chat_type: 'recall', anime_id: animeId })
    }
    setView(next)
  }

  // 패널 안의 [직접 고르기] — 그 버튼이 사라지므로 초점을 첫 탭으로 옮긴다(탭은 두 상태에 다 있다).
  function handleFormReturn() {
    setView('form')
    formTabRef.current?.focus()
  }

  function handleConfirm(next: EpisodeRef) {
    track('episode_select', {
      anime_id: animeId,
      season: next.season,
      episode: next.episode,
      select_method: 'list',
    })
    onSelect(next, 'list')
  }

  /**
   * [로그인] — 회차 모달을 **먼저 닫고** 다음 태스크에 로그인 창을 연다(§2.2 2). 두 Astryx
   * 대화상자가 겹치면 스크롤 잠금 복원이 꼬여 본문이 고정된 채 남는다(FDH-128에서 실측).
   */
  function handleLogin() {
    onClose()
    setTimeout(
      () => useAuthModalStore.getState().open({ entry: 'episode_dialog' }),
      0,
    )
  }

  return (
    <Dialog
      isOpen={isOpen}
      onOpenChange={handleOpenChange}
      width="min(720px, calc(100vw - 2rem))"
      maxHeight="calc(100dvh - 2rem)"
    >
      {/* -m-4는 Astryx Dialog 내부 래퍼의 기본 패딩(16px) 상쇄 — 시안은 커버가 모달 가장자리에
          붙는다(edge-to-edge). 모서리는 래퍼(overflow-hidden·radius)가 자른다. */}
      <div
        aria-label={t('episodeDialog.title')}
        className="bg-surface relative -m-4 flex flex-col overflow-hidden sm:flex-row"
      >
        {/* cover-slot — 시안 좌측 240px 고정(모바일은 상단 축소). 상자가 크기를 쥐고 AnimeCover가
            그림을 칸에 겹쳐 둔다 — 포스터의 원래 높이(240px 폭에서 360px)가 낮은 화면에서 모달을
            오른쪽 칸보다 키우지 않게 한다. 오른쪽 칸에 작품명이 있어 그림은 장식이다. */}
        <AnimeCover
          url={coverAssetUrl}
          animeTitle={title}
          className="h-40 w-full shrink-0 sm:h-auto sm:w-60 sm:self-stretch"
          isDecorative
        />

        {/* 오른쪽 칸 — 높이는 폼·패널 전환·대화 길이·상태 띠와 무관하게 고정이고, 넘치면 안쪽만
            스크롤한다(패널은 대화 목록만). 작은 화면은 화면 높이에 맞춰 줄어든다 — 모바일은 위 표지
            칸(10rem)만큼 더 뺀다. 모달 maxHeight(100dvh - 2rem)보다 늘 작아 잘리지 않는다. 맨 위 탭은
            두 상태에서 같은 자리이고, 아래 내용 칸만 바뀐다. */}
        <div className="flex h-[min(30rem,calc(100dvh-14rem))] min-w-0 flex-col sm:h-[min(30rem,calc(100dvh-4rem))] sm:flex-1">
          <EpisodeModeTabs
            view={view}
            ids={tabIds}
            formTabRef={formTabRef}
            onChange={handleViewChange}
            coachmark={{
              isShown: !coachmark.isDone && view === 'form',
              onDismiss: coachmark.dismiss,
            }}
            language={lang}
          />
          <div
            role="tabpanel"
            id={tabIds.tabpanel}
            aria-labelledby={view === 'panel' ? tabIds.panel : tabIds.form}
            className="flex min-h-0 flex-1 flex-col"
          >
            {view === 'panel' ? (
              <RecallPanel
                animeId={animeId}
                chat={chat}
                onBack={handleFormReturn}
                onLogin={handleLogin}
              />
            ) : (
              <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-8 pt-3 pb-8">
                <p className="text-brand-coral text-xs font-medium">
                  {t('episodeDialog.contextLabel')}
                </p>
                <h2 className="text-primary font-heading text-xl font-bold">
                  {title}
                </h2>
                <p className="text-secondary text-sm">
                  {t('episodeDialog.description')}
                </p>

                {query.isError ? (
                  <div className="py-2">
                    <p className="text-primary text-sm">
                      {t('episodeDialog.error')}
                    </p>
                    <button
                      type="button"
                      onClick={() => void query.refetch()}
                      className="border-border text-primary hover:bg-overlay-hover mt-3 rounded-md border px-4 py-2 text-sm"
                    >
                      {t('episodeDialog.retry')}
                    </button>
                  </div>
                ) : seasons === undefined ? (
                  <div
                    role="status"
                    aria-label={t('common.loading')}
                    className="flex min-h-32 items-center justify-center"
                  >
                    <Spinner />
                  </div>
                ) : selectedSeason === null || selectedEpisode === null ? (
                  <p className="text-secondary py-2 text-sm">
                    {t('episodeDialog.empty')}
                  </p>
                ) : (
                  <>
                    {/* 단일 시즌(시즌 없는 작품 default 1)이면 시즌 셀렉트를 생략한다(케이스 #4). */}
                    {seasons.length > 1 && (
                      <SelectField
                        label={t('episodeDialog.seasonLabel')}
                        value={selectedSeason.seasonNumber}
                        options={seasons.map((season) => ({
                          value: season.seasonNumber,
                          label: t('episodeDialog.season', {
                            n: season.seasonNumber,
                          }),
                        }))}
                        onChange={handleSeasonChange}
                      />
                    )}
                    {/* 회차는 번호만("N화") — 회차 제목은 표시하지 않는다(ED-g · C-1 스포일러-세이프). 글은 표시
                      번호, 값은 시즌 안 번호다(SPEC-FDH-371-core-web). */}
                    <SelectField
                      label={t('episodeDialog.episodeLabel')}
                      value={selectedEpisode.episodeNumber}
                      options={selectedSeason.episodes.map((episode) => ({
                        value: episode.episodeNumber,
                        label: t('episodeDialog.episode', {
                          n: itemDisplayNumber(episode),
                        }),
                      }))}
                      onChange={(episodeNumber) =>
                        setPicked({
                          season: selectedSeason.seasonNumber,
                          episode: episodeNumber,
                        })
                      }
                    />
                    <button
                      type="button"
                      onClick={() =>
                        handleConfirm({
                          season: selectedSeason.seasonNumber,
                          episode: selectedEpisode.episodeNumber,
                        })
                      }
                      className="bg-accent text-on-accent mt-1 flex h-12 w-full items-center justify-center rounded-full text-sm font-medium hover:opacity-90"
                    >
                      {t('episodeDialog.confirm')}
                    </button>
                  </>
                )}
              </div>
            )}
          </div>
        </div>

        {/* 닫기 칩 — 우상단 고정(시안: 인스턴스 너비 무관 항상 노출). 폼·패널 모두 같은 칩이다(core-web #244). */}
        <button
          type="button"
          aria-label={t('episodeDialog.close')}
          onClick={onClose}
          className="bg-accent text-on-accent absolute top-3.5 right-3.5 flex size-8 items-center justify-center rounded-full"
        >
          <Icon icon="close" size="sm" />
        </button>
      </div>
    </Dialog>
  )
}

/** 두 탭과 그 내용 칸의 id — 탭은 내용 칸을, 내용 칸은 고른 탭을 가리킨다. */
function useTabIds() {
  const id = useId()
  return {
    tabpanel: `${id}-tabpanel`,
    form: `${id}-tab-form`,
    panel: `${id}-tab-panel`,
  }
}

/** 시안 `select` 스킨 — 네이티브 `<select>`에 닫힌 상태 모양만 입힌다(ED-g). */
function SelectField({
  label,
  value,
  options,
  onChange,
}: {
  label: string
  value: number
  options: Array<{ value: number; label: string }>
  onChange: (value: number) => void
}) {
  return (
    <label className="flex w-full flex-col gap-1">
      <span className="text-secondary text-xs font-medium">{label}</span>
      <span className="relative block">
        <select
          value={value}
          onChange={(event) => onChange(Number(event.target.value))}
          className="bg-body border-border text-primary h-11 w-full appearance-none rounded-xl border px-3 pr-9 text-sm"
        >
          {options.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
        <span className="pointer-events-none absolute top-1/2 right-3 -translate-y-1/2">
          <Icon icon="chevronDown" size="xsm" color="secondary" />
        </span>
      </span>
    </label>
  )
}
