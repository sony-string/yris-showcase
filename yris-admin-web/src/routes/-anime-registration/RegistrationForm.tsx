import { useState } from 'react'
import { Button } from '@astryxdesign/core'
import { useQueryClient } from '@tanstack/react-query'
import {
  animePresentationQueryOptions,
  deleteAnime,
  registerAnime,
  saveAnimeTitles,
  updateAnimeRegistration,
  uploadAnimeCover,
} from '@/api/anime'
import { ApiError } from '@/lib/fetch-client'
import {
  BLOCK_LABELS,
  MUSIC_SOURCE_LABELS,
  groupAnilistBySeason,
} from '@/schemas/anime'
import type { PlotBasisEpisode } from '@/schemas/anime'
import { useConfirm } from '@/components/confirm/use-confirm'
import { AnimeTitleFields } from './AnimeTitleFields'
import { CandidatePicker } from './CandidatePicker'
import { CoverField } from './CoverField'
import { PlotBasisEpisodeList } from './PlotBasisEpisodeList'
import { SourceToggleList } from './SourceToggleList'
import {
  SELECTABLE_BLOCKS,
  SELECTABLE_MUSIC_SOURCES,
  SUBTITLE_REQUIRES_SUBS,
  emptyFormValues,
  fieldForSlug,
  droppedIdentifiers,
  isUnchanged,
  toRequestBody,
  validate,
} from './registration-form-state'
import type {
  RegistrationFormErrors,
  RegistrationFormValues,
} from './registration-form-state'
import {
  TITLE_LANGS,
  firstAnilistMediaId,
  tmdbSeriesIdForTitles,
  useAnimeTitles,
  validateTitles,
} from './use-anime-titles'
import type { TitleErrors, TitleValues } from './use-anime-titles'
import type { AutoCoverNotice } from './use-auto-cover'

/**
 * 등록·설정 편집 폼 (SPEC-FDH-135-form).
 *
 * **한 컴포넌트를 모드로 가른다**(ARCH §6 D-6) — 두 화면의 차이가 «어느 메서드로 저장하나»와
 * 커버·후보 검색의 노출 여부뿐이라, 화면을 둘로 복제하면 검증 5종이 두 벌이 된다.
 *
 * 라우터를 쓰지 않는다 — 등록 성공 후 어디로 가는지는 **라우트가 정한다**(`onRegistered`).
 * 폼이 `useNavigate`를 부르면 이 컴포넌트를 라우터 없이 세울 수 없다.
 *
 * 작품 제목은 등록 설정과 **다른 요청으로** 저장한다(ARCH §6 D-10) — 저장 때 둘이 바뀌었는지를 따로
 * 본다. 제목만 고친 저장은 등록 설정을 다시 덮어쓰지 않는다.
 */

interface RegistrationFormProps {
  mode: 'create' | 'edit'
  /** 편집 모드에서만 있다 — 저장 경로와 커버 업로드 대상이다. */
  animeId?: number
  initialValues?: RegistrationFormValues
  /**
   * 편집 모드 — 회차별 줄거리 원천(회차 목록의 칸). 등록 화면은 회차가 없어 끝 줄 「1화 이후」만
   * 있다(SPEC-FDH-135-plot-basis-ui §2).
   */
  plotBasisEpisodes?: readonly PlotBasisEpisode[]
  coverAssetUrl?: string | null
  /** 편집 모드 — 저장된 작품 제목(표시 정보). */
  initialTitles?: TitleValues
  /** 편집 모드 — 등록 직후 저장하지 못해 들고 온 제목. 있으면 그 값으로 열고 실패 안내를 띄운다. */
  unsavedTitles?: TitleValues
  /** 편집 모드 — 영어 제목이 파이프라인 수집값과 갈렸을 때만 있다(서버 판정). */
  titleDivergence?: { collectedTitleEn: string } | null
  /**
   * 등록이 성공하면 발급된 식별자를 올린다. 이동은 라우트 몫이다. 제목 저장이 실패했으면 못 저장한
   * 제목을 같이 올린다 — 편집 화면이 그 값으로 열려야 사람이 다시 넣지 않는다(§2).
   */
  onRegistered?: (animeId: number, unsavedTitles?: TitleValues) => void
  /** 편집 모드 — 등록 직후 기본 커버를 만드는 중인지와 그 결과 안내(SD-4). 만드는 일은 라우트가 한다. */
  autoCover?: { isRunning: boolean; notice: AutoCoverNotice | null }
}

/**
 * 저장 뒤의 화면 상태.
 *
 * 실패를 한 덩어리로 두지 않는 것이 이 스토리의 요점이다(PRD NFR-2) — «작품은 만들어졌는데
 * 등록 설정이 안 실린» 상태와 «커버만 실패»는 **성공도 실패도 아닌 상태**라, 사람이 다음에
 * 할 일이 서로 다르다.
 */
type SaveOutcome =
  | { kind: 'idle' }
  | { kind: 'saved' }
  /** 작품은 남았고 등록 설정만 안 실렸다(ARCH §6 D-2). 재시도는 그 작품에 대한 갱신이다. */
  | { kind: 'registration-missing'; animeId: number; titlesUnsaved: boolean }
  /** 계약이 값을 거부했다 — 같은 값으로 다시 보내면 같은 결과라 회수만 준다. */
  | { kind: 'contract-rejected'; animeId: number }
  | { kind: 'cover-failed'; animeId: number }
  /** 제목만 저장되지 않았다 — 고친 제목은 칸에 남아 있고 저장이 켜져 있다. */
  | { kind: 'titles-failed' }
  /** 등록 화면이 제목 저장에 실패하고 넘어왔다 — 편집 화면이 연 직후 한 번 보인다. */
  | { kind: 'titles-unsaved-after-register' }
  | { kind: 'error'; message: string }

const FALLBACK_ERROR = '저장하지 못했습니다. 잠시 후 다시 시도해 주세요.'

const NO_EPISODES: readonly PlotBasisEpisode[] = []

export function RegistrationForm({
  mode,
  animeId,
  initialValues,
  plotBasisEpisodes = NO_EPISODES,
  coverAssetUrl = null,
  initialTitles,
  unsavedTitles,
  titleDivergence = null,
  onRegistered,
  autoCover,
}: RegistrationFormProps) {
  const queryClient = useQueryClient()
  // 저장이 성공하면 그 값이 새 기준이 된다 — 그래야 저장 직후 «변경 없음»으로 돌아간다.
  const [initial, setInitial] = useState(
    () => initialValues ?? emptyFormValues(),
  )
  const [values, setValues] = useState(initial)
  const [errors, setErrors] = useState<RegistrationFormErrors>({})
  const [titleErrors, setTitleErrors] = useState<TitleErrors>({})
  const [outcome, setOutcome] = useState<SaveOutcome>(() =>
    unsavedTitles === undefined
      ? { kind: 'idle' }
      : { kind: 'titles-unsaved-after-register' },
  )
  const [coverFile, setCoverFile] = useState<File | null>(null)
  const [saving, setSaving] = useState(false)
  const confirm = useConfirm()
  const titles = useAnimeTitles({
    mode,
    baseline: initialTitles ?? { ko: '', en: '' },
    draft: unsavedTitles,
    anilistMediaId: firstAnilistMediaId(values.anilistMediaIds),
    tmdbSeriesId: tmdbSeriesIdForTitles(values.tmdbSeriesId),
  })

  const registrationChanged = !isUnchanged(values, initial)
  const unchanged = !registrationChanged && coverFile === null && !titles.dirty

  function patch(next: Partial<RegistrationFormValues>) {
    setValues((current) => ({ ...current, ...next }))
    // 식별자를 바꾼 동작이면 그 쪽 제목을 불러온다(§3.4) — 다른 항목 변경은 제목과 무관하다.
    if ('anilistMediaIds' in next || 'tmdbSeriesId' in next) {
      titles.syncSources({
        anilistMediaId: firstAnilistMediaId(
          next.anilistMediaIds ?? values.anilistMediaIds,
        ),
        tmdbSeriesId: tmdbSeriesIdForTitles(
          next.tmdbSeriesId ?? values.tmdbSeriesId,
        ),
      })
    }
  }

  function toggleBlock(block: string) {
    patch({
      blockSelection: values.blockSelection.includes(block)
        ? values.blockSelection.filter((entry) => entry !== block)
        : [...values.blockSelection, block],
    })
  }

  /**
   * 서버가 낸 실패를 화면에 배치한다.
   *
   * 분기의 유일한 기준은 `type` 슬러그다(§6) — 상태 코드로 가르면 같은 400 안에서 항목별
   * 사유와 폴백이 뒤섞인다. 항목을 특정한 4xx만 인라인이고 나머지는 배너다(§3.3).
   */
  function placeFailure(error: unknown): SaveOutcome {
    if (!(error instanceof ApiError))
      return { kind: 'error', message: FALLBACK_ERROR }

    if (error.type === 'registration-contract-rejected') {
      const recovered = error.body?.animeId
      // 확장 필드가 빠져 오면 회수 경로를 만들 수 없다 — 그때만 배너로 떨어진다.
      if (typeof recovered === 'number') {
        return { kind: 'contract-rejected', animeId: recovered }
      }
      return { kind: 'error', message: FALLBACK_ERROR }
    }

    const field = fieldForSlug(error.type, error.body?.detail)
    if (field !== null) {
      setErrors({
        [field]:
          SERVER_FIELD_MESSAGES[error.type ?? ''] ??
          '서버가 이 항목을 거부했습니다.',
      })
      return { kind: 'idle' }
    }

    return { kind: 'error', message: FALLBACK_ERROR }
  }

  /**
   * 등록 설정을 저장한 뒤 그 값을 읽는 조회를 새로 읽힌다 — 같은 등록 설정 조회가 편집 프리필과 개요
   * 카드 두 키에 있고, 회차 목록·잡 실행 카드는 회차 원천 조회의 지정으로 칸을 칠한다.
   */
  async function invalidateRegistration(target: number) {
    await Promise.all([
      queryClient.invalidateQueries({
        queryKey: ['anime-registration', target],
      }),
      queryClient.invalidateQueries({
        queryKey: ['anime', String(target), 'registration'],
      }),
      queryClient.invalidateQueries({
        queryKey: ['anime-plot-basis', target],
      }),
    ])
  }

  /**
   * 커버는 등록 설정이 저장된 **뒤에** 올린다.
   *
   * 둘을 한 요청으로 묶지 않는 이유가 그대로 화면에 나온다 — 커버만 실패해도 나머지 설정은
   * 이미 저장돼 있으므로, 그 상태를 «저장 실패»로 그리면 사람이 멀쩡한 설정을 다시 넣는다.
   */
  async function uploadCover(targetAnimeId: number): Promise<SaveOutcome> {
    if (coverFile === null) return { kind: 'saved' }
    try {
      await uploadAnimeCover(targetAnimeId, coverFile)
      setCoverFile(null)
      await Promise.all([
        queryClient.invalidateQueries({
          queryKey: ['anime-registration', targetAnimeId],
        }),
        // 편집 화면의 현재 커버는 표시 정보에서 그린다.
        queryClient.invalidateQueries({
          queryKey: animePresentationQueryOptions(targetAnimeId).queryKey,
        }),
      ])
      return { kind: 'saved' }
    } catch {
      return { kind: 'cover-failed', animeId: targetAnimeId }
    }
  }

  /**
   * 바뀐 제목을 저장한다. 실을 것이 없으면 부르지 않고 성공으로 친다.
   *
   * 실패를 던지지 않고 `false`로 돌려준다 — 제목 실패는 «저장 실패»가 아니라 앞 단계(등록 설정)가 이미
   * 저장된 부분 성공이라, 부르는 쪽이 모드마다 다른 화면으로 그린다(§2).
   */
  async function saveTitles(target: number): Promise<boolean> {
    const input = titles.payload()
    if (input === null) {
      // 빈 칸만 바뀌었다 — 서버 값이 남으므로 칸을 저장값으로 되돌린다(지우는 경로가 없다).
      titles.revert()
      return true
    }
    try {
      titles.commit(await saveAnimeTitles(target, input))
      // 한국어 저장은 헤더가 읽는 파이프라인 대표 행도 바꾸고, 목록·「작품·회차 메타」도 제목을 보인다.
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['anime'] }),
        queryClient.invalidateQueries({ queryKey: ['anime-manage'] }),
      ])
      return true
    } catch (error) {
      if (error instanceof ApiError && error.type === 'invalid-request') {
        setTitleErrors(titleErrorsFromDetail(error.body?.detail))
      }
      return false
    }
  }

  /**
   * 편집 화면의 제목 저장 실패 뒤 표시 정보를 다시 읽는다 — 한국어만 저장되고 영어가 실패했을 수 있어,
   * 저장된 값을 기준으로 다시 잡아야 «바뀐 칸»과 갈림이 맞는다.
   */
  async function refreshTitlesAfterFailure(target: number) {
    try {
      titles.rebase(
        await queryClient.fetchQuery({
          ...animePresentationQueryOptions(target),
          staleTime: 0,
        }),
      )
    } catch {
      // 다시 읽기까지 실패하면 기준을 그대로 둔다 — 칸의 고친 값은 어차피 남아 있다.
    }
  }

  async function handleSave(event: React.FormEvent) {
    event.preventDefault()
    setOutcome({ kind: 'idle' })

    // 제목만 고친 저장은 등록 설정을 보내지도 검증하지도 않는다 — 보내지 않는 값이다. 커버만 고친
    // 저장은 지금처럼 등록 설정을 함께 보낸다(케이스 13).
    const sendsRegistration =
      mode === 'create' || registrationChanged || !titles.dirty
    const found = sendsRegistration ? validate(values) : {}
    const foundTitles = validateTitles(titles.values)
    setErrors(found)
    setTitleErrors(foundTitles)
    // 검증에 걸리면 서버를 부르지 않는다(FR-2). 입력값은 그대로 남는다 — 여기서 아무것도 지우지 않는다.
    if (Object.keys(found).length > 0 || Object.keys(foundTitles).length > 0)
      return

    if (mode === 'edit' && sendsRegistration) {
      // 기존 식별자를 빼거나 바꾸는 저장만 한 번 더 묻는다 — 추가는 그대로 간다(SD-15).
      const dropped = droppedIdentifiers(initial, values)
      if (dropped.length > 0) {
        const accepted = await confirm({
          title: '외부 식별자를 빼거나 바꿉니다',
          description: `${dropped.join(', ')} — 이 식별자로 이미 수집된 자막·인물 산출물은 자동으로 정리되지 않습니다. 다음 잡부터 새 목록 기준으로 수집합니다.`,
          confirmLabel: '그래도 저장',
          destructive: true,
        })
        if (!accepted) return
      }
    }

    setSaving(true)
    try {
      if (mode === 'create') {
        const response = await registerAnime(toRequestBody(values))
        // 등록 설정이 실렸는지와 무관하게 작품 행은 생겼다 — 제목은 곧바로 그 작품에 쓴다(§2).
        const titlesSaved = await saveTitles(response.animeId)
        if (!response.registrationPersisted) {
          // 여기서 편집 화면으로 넘기면 방금 만든 «미완성 등록» 표시가 이동에 쓸려 사라진다.
          setOutcome({
            kind: 'registration-missing',
            animeId: response.animeId,
            titlesUnsaved: !titlesSaved,
          })
          return
        }
        setOutcome({ kind: 'saved' })
        if (titlesSaved) onRegistered?.(response.animeId)
        else onRegistered?.(response.animeId, titles.values)
        return
      }

      // 편집 저장 순서 — 등록 설정 → 제목 → 커버. 앞 단계가 실패하면 뒤 단계를 부르지 않는다(§3.4).
      const target = animeId as number
      if (sendsRegistration) {
        const response = await updateAnimeRegistration(
          target,
          toRequestBody(values),
        )
        await invalidateRegistration(target)
        if (!response.registrationPersisted) {
          setOutcome({
            kind: 'registration-missing',
            animeId: target,
            titlesUnsaved: titles.dirty,
          })
          return
        }
        setInitial(values)
      }
      if (titles.dirty && !(await saveTitles(target))) {
        await refreshTitlesAfterFailure(target)
        setOutcome({ kind: 'titles-failed' })
        return
      }
      setOutcome(await uploadCover(target))
    } catch (error) {
      setOutcome(placeFailure(error))
    } finally {
      setSaving(false)
    }
  }

  /** 미완성 등록의 재시도 — 작품은 이미 있으므로 등록이 아니라 갱신이다. 못 저장한 제목도 이어서 쓴다. */
  async function retryRegistration(target: number) {
    setSaving(true)
    try {
      const response = await updateAnimeRegistration(
        target,
        toRequestBody(values),
      )
      await invalidateRegistration(target)
      if (!response.registrationPersisted) {
        setOutcome({
          kind: 'registration-missing',
          animeId: target,
          titlesUnsaved: titles.dirty,
        })
        return
      }
      if (mode === 'edit') setInitial(values)
      const titlesSaved = !titles.dirty || (await saveTitles(target))
      if (mode === 'create') {
        setOutcome({ kind: 'saved' })
        // 등록 도중 미완성이 됐던 경우다 — 이제 온전해졌으니 원래 가려던 편집 화면으로 보낸다.
        if (titlesSaved) onRegistered?.(target)
        else onRegistered?.(target, titles.values)
        return
      }
      if (!titlesSaved) {
        await refreshTitlesAfterFailure(target)
        setOutcome({ kind: 'titles-failed' })
        return
      }
      setOutcome({ kind: 'saved' })
    } catch (error) {
      setOutcome(placeFailure(error))
    } finally {
      setSaving(false)
    }
  }

  async function retryCover(target: number) {
    setSaving(true)
    setOutcome(await uploadCover(target))
    setSaving(false)
  }

  async function discard(target: number) {
    setSaving(true)
    try {
      await deleteAnime(target)
      setOutcome({ kind: 'idle' })
    } catch (error) {
      setOutcome(placeFailure(error))
    } finally {
      setSaving(false)
    }
  }

  return (
    <form
      className="flex max-w-3xl flex-col gap-6"
      onSubmit={handleSave}
      noValidate
    >
      {/* 제목은 폼 위쪽이다 — 아래에서 고른 식별자로 불러온 값이 여기 바로 적용된다(§2). */}
      <AnimeTitleFields
        fields={titles.fields}
        errors={titleErrors}
        canReload={titles.canReload}
        divergence={titleDivergence}
        onChange={titles.change}
        onAdopt={titles.adopt}
        onReload={titles.reload}
      />

      <Field label="위키 진입점" error={errors.wikiEntrypoint}>
        <input
          type="text"
          value={values.wikiEntrypoint}
          // placeholder도 호스트만이다(§3.2) — 스킴이 붙은 예시를 두면 그대로 따라 넣는다.
          placeholder="onepiece.fandom.com"
          onChange={(event) => patch({ wikiEntrypoint: event.target.value })}
          className="border-border text-primary rounded-sm border px-3 py-2 text-[13px]"
        />
      </Field>

      {/* 등록된 식별자는 검색 결과와 무관하게 여기 전부 보인다 — 검색 열의 체크는 결과에 있는 것만 표시한다. */}
      <CurrentAnilistIdentifiers
        values={values}
        onChange={patch}
        disabled={saving}
      />
      {/* 편집 모드도 같은 UI로 식별자를 고친다(SD-15) — 빼거나 바꾸는 저장은 handleSave가 경고한다. */}
      <CandidatePicker
        value={{
          anilistMediaIds: values.anilistMediaIds,
          tmdbSeriesId:
            values.tmdbSeriesId === '' ? null : Number(values.tmdbSeriesId),
        }}
        onChange={(next) =>
          patch({
            anilistMediaIds: next.anilistMediaIds,
            tmdbSeriesId:
              next.tmdbSeriesId === null ? '' : String(next.tmdbSeriesId),
          })
        }
        disabled={saving}
      />
      {/* 후보 조회가 전부 실패해도 폼은 저장까지 간다(PRD NFR-1 · §8). */}
      <ManualIdentifiers
        values={values}
        errors={errors}
        onChange={patch}
        disabled={saving}
      />

      <fieldset className="border-border flex flex-col gap-2 rounded-sm border p-3">
        <legend className="text-primary text-[13px] font-bold">
          생성 블록
        </legend>
        <div className="grid grid-cols-2 gap-1">
          {SELECTABLE_BLOCKS.map((block) => (
            <label key={block} className="flex items-center gap-2">
              <input
                type="checkbox"
                checked={values.blockSelection.includes(block)}
                onChange={() => toggleBlock(block)}
              />
              <span className="text-primary text-[13px]">
                {BLOCK_LABELS[block]}
              </span>
            </label>
          ))}
        </div>
        <FieldError message={errors.blockSelection} />
      </fieldset>

      {/* 삽입곡 원천은 소스 토글과 다른 축이다(SD-5) — 같은 목록에 섞지 않는다. */}
      <Field label="삽입곡 원천" error={errors.musicSource}>
        <select
          value={values.musicSource}
          onChange={(event) => patch({ musicSource: event.target.value })}
          className="border-border text-primary rounded-sm border px-3 py-2 text-[13px]"
        >
          {SELECTABLE_MUSIC_SOURCES.map((source) => (
            <option key={source} value={source}>
              {MUSIC_SOURCE_LABELS[source]}
            </option>
          ))}
        </select>
      </Field>

      <SourceToggleList
        value={values.sourceToggles}
        onChange={(next) => patch({ sourceToggles: next })}
        disabled={saving}
        useSubtitle={values.useSubtitle}
        onUseSubtitleChange={(next) => patch({ useSubtitle: next })}
        useSubtitleError={errors.useSubtitle}
      >
        {/* 자막 보충을 꺼도 지정은 폼에 남는다 — 다시 켜면 그대로 보인다(SD-19). */}
        <PlotBasisEpisodeList
          episodes={plotBasisEpisodes}
          value={values.subtitleBasis}
          onChange={(next) => patch({ subtitleBasis: next })}
          disabled={saving || !values.sourceToggles.subs}
        />
        <FieldError message={errors.subtitleBasis} />
      </SourceToggleList>

      {/* 커버는 편집 모드에만 있다 — 등록 시점에는 작품 식별자가 없어 올릴 곳이 없다(D-6). */}
      {mode === 'edit' && animeId !== undefined && (
        // 버튼이 여럿인 칸이라 <label>로 감싸지 않는다 — 감싸면 칸 아무 데나 눌러도 첫 입력(파일)이 열린다.
        <div className="flex flex-col gap-1">
          <span className="text-secondary text-[12px] font-medium">
            커버 이미지
          </span>
          <CoverField
            animeId={animeId}
            coverAssetUrl={coverAssetUrl}
            pendingFile={coverFile}
            onPick={setCoverFile}
            disabled={saving}
            isAutoCoverRunning={autoCover?.isRunning}
            autoCoverNotice={autoCover?.notice}
          />
        </div>
      )}

      <div className="flex items-center gap-3">
        <Button
          type="submit"
          variant="primary"
          label={saving ? '저장 중…' : '저장'}
          // 저장 중에도 입력은 잠그지 않는다(§3.3) — 실패하면 그 값에서 이어서 고친다.
          isDisabled={saving || unchanged}
        />
        {unchanged && (
          <span className="text-secondary text-[12px]">
            변경된 항목이 없습니다.
          </span>
        )}
      </div>

      <SaveOutcomeView
        outcome={outcome}
        busy={saving}
        onRetryRegistration={retryRegistration}
        onRetryCover={retryCover}
        onDiscard={discard}
      />
    </form>
  )
}

/** 4xx 슬러그별 항목 문면. 서버 `detail`은 진단용 영문이라 그리지 않는다(§6). */
const SERVER_FIELD_MESSAGES: Record<string, string> = {
  'invalid-wiki-entrypoint': '위키 진입점 형식이 올바르지 않습니다.',
  'invalid-anilist-media-ids': 'AniList 식별자 구성이 올바르지 않습니다.',
  'music-source-block-conflict':
    '삽입곡 원천이 «없음»이면 삽입곡 블록을 고를 수 없습니다.',
  'missing-required-field': '필수 항목입니다.',
  'subtitle-basis-requires-subs': SUBTITLE_REQUIRES_SUBS,
  'invalid-subtitle-basis': '회차 지정이 올바르지 않습니다.',
}

/** 제목 저장 `invalid-request`의 `detail`은 거부된 항목 이름 목록이다(`titleKo,titleEn`). */
function titleErrorsFromDetail(detail: unknown): TitleErrors {
  const names = typeof detail === 'string' ? detail.split(',') : []
  const errors: TitleErrors = {}
  for (const lang of TITLE_LANGS) {
    if (names.includes(lang === 'ko' ? 'titleKo' : 'titleEn')) {
      errors[lang] = '서버가 이 제목을 거부했습니다.'
    }
  }
  return errors
}

function Field({
  label,
  error,
  children,
}: {
  label: string
  error?: string
  children: React.ReactNode
}) {
  return (
    <label className="flex flex-col gap-1">
      <span className="text-secondary text-[12px] font-medium">{label}</span>
      {children}
      <FieldError message={error} />
    </label>
  )
}

/** 사유는 **그 항목 옆**에 붙는다 — 배너로 올리면 어느 항목인지가 사라진다(US-1.2). */
function FieldError({ message }: { message?: string }) {
  if (message === undefined) return null
  return (
    <span role="alert" className="text-error text-[12px]">
      {message}
    </span>
  )
}

/** 후보 조회 없이도 식별자를 넣는 경로. 조회가 다 죽어도 등록이 막히지 않는다(PRD NFR-1). */
function ManualIdentifiers({
  values,
  errors,
  onChange,
  disabled,
}: {
  values: RegistrationFormValues
  errors: RegistrationFormErrors
  onChange: (next: Partial<RegistrationFormValues>) => void
  disabled: boolean
}) {
  const [mediaId, setMediaId] = useState('')
  const [season, setSeason] = useState('')

  function addAnilist() {
    if (mediaId === '' || season === '') return
    // 같은 (시즌, 식별자) 쌍은 계약이 거부한다 — 여기서 한 번만 남긴다.
    if (
      values.anilistMediaIds.some(
        (entry) =>
          entry.season === Number(season) && entry.mediaId === Number(mediaId),
      )
    ) {
      setMediaId('')
      setSeason('')
      return
    }
    onChange({
      anilistMediaIds: [
        ...values.anilistMediaIds,
        { season: Number(season), mediaId: Number(mediaId) },
      ],
    })
    setMediaId('')
    setSeason('')
  }

  return (
    <fieldset className="border-border flex flex-col gap-3 rounded-sm border p-3">
      <legend className="text-primary text-[13px] font-bold">
        식별자 직접 입력
      </legend>

      <div className="flex items-end gap-2">
        <label className="flex flex-col gap-1">
          <span className="text-secondary text-[12px]">AniList 미디어 ID</span>
          <input
            type="number"
            value={mediaId}
            disabled={disabled}
            onChange={(event) => setMediaId(event.target.value)}
            className="border-border w-32 rounded-sm border px-2 py-1 text-[13px]"
          />
        </label>
        <label className="flex flex-col gap-1">
          <span className="text-secondary text-[12px]">시즌</span>
          <input
            type="number"
            value={season}
            disabled={disabled}
            onChange={(event) => setSeason(event.target.value)}
            className="border-border w-20 rounded-sm border px-2 py-1 text-[13px]"
          />
        </label>
        <Button
          type="button"
          variant="secondary"
          label="AniList 식별자 추가"
          isDisabled={disabled}
          onClick={addAnilist}
        />
      </div>
      <FieldError message={errors.anilistMediaIds} />

      <Field label="TMDB 시리즈 ID" error={errors.tmdbSeriesId}>
        <input
          type="number"
          value={values.tmdbSeriesId}
          disabled={disabled}
          onChange={(event) => onChange({ tmdbSeriesId: event.target.value })}
          className="border-border w-32 rounded-sm border px-2 py-1 text-[13px]"
        />
      </Field>
    </fieldset>
  )
}

/**
 * 지금 폼에 든 AniList 식별자 전부 — 시즌으로 묶고 항목마다 제거 버튼을 둔다.
 *
 * 검색 열의 체크박스는 **검색 결과에 있는 항목만** 보여 주므로, 프리필로 들어온 식별자가 결과에 없으면
 * 거기서는 안 보인다. 현재 상태의 정본은 이 박스다.
 */
function CurrentAnilistIdentifiers({
  values,
  onChange,
  disabled,
}: {
  values: RegistrationFormValues
  onChange: (next: Partial<RegistrationFormValues>) => void
  disabled: boolean
}) {
  return (
    <fieldset className="border-border flex flex-col gap-2 rounded-sm border p-3">
      <legend className="text-primary text-[13px] font-bold">
        AniList 식별자 (현재 {values.anilistMediaIds.length}개)
      </legend>
      {values.anilistMediaIds.length === 0 ? (
        <p className="text-secondary text-[12px]">아직 없음</p>
      ) : (
        <SelectedAnilistList
          values={values}
          onChange={onChange}
          disabled={disabled}
        />
      )}
    </fieldset>
  )
}

function SelectedAnilistList({
  values,
  onChange,
  disabled,
}: {
  values: RegistrationFormValues
  onChange: (next: Partial<RegistrationFormValues>) => void
  disabled: boolean
}) {
  return (
    <ul className="flex flex-col gap-1">
      {groupAnilistBySeason(values.anilistMediaIds).map((group) => (
        <li key={group.season} className="flex flex-wrap items-center gap-2">
          <span className="text-primary text-[12px]">
            시즌 {group.season} · 미디어 {group.mediaIds.join(', ')}
          </span>
          {group.mediaIds.map((mediaId) => (
            <Button
              key={mediaId}
              type="button"
              variant="ghost"
              size="sm"
              label={`미디어 ${String(mediaId)} 제거`}
              isDisabled={disabled}
              onClick={() =>
                onChange({
                  anilistMediaIds: values.anilistMediaIds.filter(
                    (candidate) =>
                      !(
                        candidate.season === group.season &&
                        candidate.mediaId === mediaId
                      ),
                  ),
                })
              }
            />
          ))}
        </li>
      ))}
    </ul>
  )
}

/** 저장 결과 — 성공·부분 성공·실패를 **같은 자리에서 다른 문면**으로 그린다(NFR-2). */
function SaveOutcomeView({
  outcome,
  busy,
  onRetryRegistration,
  onRetryCover,
  onDiscard,
}: {
  outcome: SaveOutcome
  busy: boolean
  onRetryRegistration: (animeId: number) => void
  onRetryCover: (animeId: number) => void
  onDiscard: (animeId: number) => void
}) {
  switch (outcome.kind) {
    case 'idle':
      return null

    case 'saved':
      return (
        <p role="status" className="text-primary text-[13px]">
          저장했습니다.
        </p>
      )

    case 'registration-missing':
      return (
        <OutcomeBox title="등록 설정이 실리지 않았습니다">
          <p>
            작품 #{outcome.animeId}은(는) 만들어졌지만 등록 설정이 저장되지
            않았습니다. 같은 값으로 다시 저장할 수 있습니다.
          </p>
          {outcome.titlesUnsaved && <p>제목도 저장되지 않았습니다.</p>}
          <Button
            type="button"
            variant="secondary"
            label="등록 설정 다시 저장"
            isDisabled={busy}
            onClick={() => onRetryRegistration(outcome.animeId)}
          />
        </OutcomeBox>
      )

    case 'contract-rejected':
      return (
        <OutcomeBox title="등록 설정이 거부됐습니다">
          {/* 같은 값을 다시 보내면 같은 거부다 — 재시도 버튼을 두지 않는 것이 이 화면의 답이다. */}
          <p>
            작품 #{outcome.animeId}이(가) 만들어진 뒤 설정이 거부됐습니다. 값을
            고쳐 편집 화면에서 저장하거나, 이 작품을 삭제해 주세요.
          </p>
          <Button
            type="button"
            variant="destructive"
            label="이 작품 삭제"
            isDisabled={busy}
            onClick={() => onDiscard(outcome.animeId)}
          />
        </OutcomeBox>
      )

    case 'cover-failed':
      return (
        <OutcomeBox title="커버만 올리지 못했습니다">
          <p>나머지 설정은 저장됐습니다. 커버만 다시 올려 주세요.</p>
          <Button
            type="button"
            variant="secondary"
            label="커버 다시 올리기"
            isDisabled={busy}
            onClick={() => onRetryCover(outcome.animeId)}
          />
        </OutcomeBox>
      )

    case 'titles-failed':
      return (
        <OutcomeBox title="제목 저장 실패">
          <p>고친 제목은 그대로 두었습니다. 저장을 눌러 다시 시도해 주세요.</p>
        </OutcomeBox>
      )

    case 'titles-unsaved-after-register':
      return (
        <OutcomeBox title="제목을 저장하지 못했습니다">
          <p>
            작품은 등록됐지만 제목을 저장하지 못했습니다 — 저장을 눌러 다시
            시도하세요.
          </p>
        </OutcomeBox>
      )

    case 'error':
      return (
        <p role="alert" className="text-error text-[13px]">
          {outcome.message}
        </p>
      )
  }
}

function OutcomeBox({
  title,
  children,
}: {
  title: string
  children: React.ReactNode
}) {
  return (
    <section
      role="status"
      className="border-border flex flex-col items-start gap-2 rounded-sm border p-3 text-[13px]"
    >
      <h2 className="text-primary font-bold">{title}</h2>
      <div className="text-secondary">{children}</div>
    </section>
  )
}
