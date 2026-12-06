import type { ReactNode } from 'react'
import type { TFunction } from 'i18next'
import { Icon } from '@astryxdesign/core/Icon'
import type { InstallView } from '@/hooks/use-install-flow'
import type { HandoffTarget } from '@/lib/cowatch-handoff-target'
import { ottContext, type OttProvider } from '@/lib/cowatch-ott'
import type { HandoffStep } from './HandoffLayout'
import { PuzzleIcon, RefreshIcon } from './HandoffIcons'

/** 설치 안내 화면 하나의 머리 — 아이콘·제목·설명·단계 셋. */
export interface InstallContent {
  icon: ReactNode
  title: string
  body: string
  steps?: HandoffStep[]
}

type TargetKind = HandoffTarget['kind']

const ICON = 'size-7'

/** 셋째 단계 제목 — 대상마다 다르다(방으로 입장 · 만들기 이어 하기 · 방 고르기). */
function thirdStepTitle(kind: TargetKind, t: TFunction): string {
  return t(`cowatch.install.step3.${kind}.title`)
}

function step(
  t: TFunction,
  titleKey: string,
  bodyKey: string,
  state: HandoffStep['state'] = 'todo',
): HandoffStep {
  return { title: t(titleKey), body: t(bodyKey), state }
}

/**
 * 화면 상태 → 머리 내용(SPEC §3.3·§3.4). 대상이 방이 아니면 「들어가려던 방」이 든 문구 대신 `…Other`를
 * 쓴다.
 *
 * @param isUpdateAcknowledged U2에서 확장이 새 버전을 받았다고 답했는가 — 앞 두 단계 설명이 바뀐다
 * @param provider 들어가려던 방의 OTT — W11 본문의 OTT 이름(모르면 두 이름, SD-3)
 */
export function installContent(
  view: InstallView,
  kind: TargetKind,
  isUpdateAcknowledged: boolean,
  t: TFunction,
  provider: OttProvider | null = null,
): InstallContent {
  const isRoom = kind === 'room'
  const thirdStep = step(
    t,
    `cowatch.install.step3.${kind}.title`,
    `cowatch.install.step3.${kind}.body`,
  )

  switch (view) {
    case 'install':
      return {
        icon: <PuzzleIcon className={ICON} />,
        title: t('cowatch.install.missing.title'),
        body: t('cowatch.install.missing.body'),
        steps: [
          step(
            t,
            'cowatch.install.missing.step1.title',
            'cowatch.install.missing.step1.body',
          ),
          step(
            t,
            'cowatch.install.missing.step2.title',
            'cowatch.install.missing.step2.body',
          ),
          thirdStep,
        ],
      }
    case 'update':
      return {
        icon: <RefreshIcon className={ICON} />,
        title: t('cowatch.install.update.title'),
        body: t(
          isRoom
            ? 'cowatch.install.update.body'
            : 'cowatch.install.update.bodyOther',
        ),
        steps: [
          step(
            t,
            'cowatch.install.update.step1.title',
            'cowatch.install.update.step1.body',
          ),
          step(
            t,
            'cowatch.install.update.step2.title',
            'cowatch.install.update.step2.body',
          ),
          thirdStep,
        ],
      }
    case 'updating': {
      const bodySuffix = isUpdateAcknowledged ? 'bodyAcknowledged' : 'body'
      return {
        icon: <RefreshIcon className={`${ICON} text-success`} />,
        title: t('cowatch.install.updating.title'),
        body: t('cowatch.install.updating.body'),
        steps: [
          step(
            t,
            'cowatch.install.updating.step1.title',
            `cowatch.install.updating.step1.${bodySuffix}`,
          ),
          step(
            t,
            'cowatch.install.updating.step2.title',
            `cowatch.install.updating.step2.${bodySuffix}`,
          ),
          {
            title: thirdStepTitle(kind, t),
            body: t('cowatch.install.updating.step3Body'),
            state: 'dim',
          },
        ],
      }
    }
    case 'update-failed':
      return {
        icon: <Icon icon="warning" color="warning" size="lg" />,
        title: t('cowatch.install.updateFailed.title'),
        body: t('cowatch.install.updateFailed.body'),
        steps: [
          step(
            t,
            'cowatch.install.updateFailed.step1.title',
            'cowatch.install.updateFailed.step1.body',
          ),
          step(
            t,
            'cowatch.install.updateFailed.step2.title',
            'cowatch.install.updateFailed.step2.body',
          ),
          step(
            t,
            'cowatch.install.updateFailed.step3.title',
            isRoom
              ? 'cowatch.install.updateFailed.step3.body'
              : 'cowatch.install.updateFailed.step3.bodyOther',
          ),
        ],
      }
    case 'reload':
      return {
        icon: <RefreshIcon className={ICON} />,
        title: t('cowatch.install.reload.title'),
        body: t(
          isRoom
            ? 'cowatch.install.reload.body'
            : 'cowatch.install.reload.bodyOther',
        ),
      }
    case 'confirmed':
      return {
        icon: <Icon icon="check" color="success" size="lg" />,
        title: t('cowatch.install.confirmed.title'),
        body: t(CONFIRMED_BODY_KEYS[kind], {
          context: kind === 'room' ? ottContext(provider) : undefined,
        }),
        steps: [
          step(
            t,
            'cowatch.install.confirmed.step1.title',
            'cowatch.install.confirmed.step1.body',
            'done',
          ),
          step(
            t,
            'cowatch.install.confirmed.step2.title',
            'cowatch.install.confirmed.step2.body',
            'done',
          ),
          {
            title: thirdStepTitle(kind, t),
            body: t('cowatch.install.confirmed.step3Body'),
            state: 'todo',
          },
        ],
      }
  }
}

const CONFIRMED_BODY_KEYS: Record<TargetKind, string> = {
  room: 'cowatch.install.confirmed.body',
  creating: 'cowatch.install.confirmed.bodyCreating',
  none: 'cowatch.install.confirmed.bodyNone',
}
