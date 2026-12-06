import { useId } from 'react'
import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Field } from '@astryxdesign/core/Field'
import {
  SegmentedControl,
  SegmentedControlItem,
} from '@astryxdesign/core/SegmentedControl'
import { Selector } from '@astryxdesign/core/Selector'
import { Text } from '@astryxdesign/core/Text'
import { TextInput } from '@astryxdesign/core/TextInput'
import { NicknameField } from '@/components/NicknameField'
import { useLanguage } from '@/hooks/use-language'
import { toBirthDateText } from '@/lib/birth-date'
import { countryOptionsWithUnknown } from '@/lib/country-options'
import type { ProfileSaveError } from '@/lib/profile-save-errors'
import { GENDERS, type ProfileUpdate } from '@/schemas/user-profile'

/**
 * 프로필 수정 폼 (SPEC-FDH-209-web §3.3 · 시안 `ProfileCard`).
 *
 * 항목 순서는 가입 퍼널이 받는 순서다 — 생년월일 → 성별 → 닉네임 → 국가. 칸마다 아래에 그 값을
 * 어디에 쓰는지 한 줄을 붙인다(퍼널 문구 승계).
 *
 * **가입 동의 모달과 공유하지 않는다.** 가입은 생년월일 하나만 받고(ARCH-FDH-128 §6 D-11) 저장은
 * 세 항목을 전체 교체하므로(§6 D-12) 두 화면의 필드 구성이 갈렸다.
 *
 * 닉네임은 퍼널 2/2와 **같은 `NicknameField`**다. 검증 규칙이 한 곳이라야 "가입에선 통과했는데
 * 수정에선 막힌다"가 생기지 않는다. 이 화면에선 식별 코드를 입력칸 안 오른쪽에 붙인다.
 *
 * 생년월일은 **표시 전용**이다(ARCH-FDH-128 §6 D-14 · SD-29) — 저장 계약에 수정 수단이 없고
 * 정정은 고객센터다.
 */

interface ProfileFormProps {
  value: ProfileUpdate
  onChange: (next: ProfileUpdate) => void
  /** 표시 전용 ISO 날짜. 계약에 수정 수단이 없으므로 잠근 칸으로 보인다. */
  birthDate: string
  /** 서버 발급 식별 코드. 닉네임 입력칸 안에 `#`을 붙여 보인다. */
  nicknameCode: string
  /** 저장이 돌려준 닉네임 사유(422·400·429·503). `NicknameField` 밴드로 내려간다(SPEC-FDH-128-fe §3.4). */
  nicknameError?: ProfileSaveError
}

export function ProfileForm({
  value,
  onChange,
  birthDate,
  nicknameCode,
  nicknameError,
}: ProfileFormProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const genderFieldId = useId()

  function update(patch: Partial<ProfileUpdate>) {
    onChange({ ...value, ...patch })
  }

  return (
    <div className="flex flex-col gap-5">
      <FieldBlock hint={t('profile.field.birthDateLocked')}>
        <TextInput
          label={t('profile.field.birthDateLabel')}
          size="lg"
          value={toBirthDateText(birthDate)}
          isDisabled
          onChange={() => undefined}
        />
      </FieldBlock>

      {/* 성별은 셋뿐이라 펼쳐 둔다 — 선택란에 접으면 한 번 더 눌러야 고를 수 있다. 비울 수 없으므로
          (FDH-209 SD-7) 지우기 수단도 없다. `Field`는 다른 칸과 같은 모양의 라벨만 준다. */}
      <FieldBlock hint={t('profile.field.statsHint')}>
        <Field label={t('profile.field.gender')} inputID={genderFieldId}>
          <SegmentedControl
            label={t('profile.field.gender')}
            layout="fill"
            size="lg"
            value={value.gender ?? ''}
            onChange={(next) => update({ gender: toGender(next) })}
          >
            {GENDERS.map((gender) => (
              <SegmentedControlItem
                key={gender}
                value={gender}
                label={t(`profile.gender.${gender.toLowerCase()}`)}
              />
            ))}
          </SegmentedControl>
        </Field>
      </FieldBlock>

      <FieldBlock hint={t('profile.field.nicknameCodeNote')}>
        <NicknameField
          value={value.nickname}
          error={nicknameError}
          codeSuffix={nicknameCode}
          onChange={(next) => update({ nickname: next })}
        />
      </FieldBlock>

      <FieldBlock hint={t('profile.field.statsHint')}>
        <Selector
          label={t('profile.field.country')}
          size="lg"
          // 250개가 넘는 목록이라 검색 없이는 고를 수 없다.
          hasSearch
          placeholder={t('common.notSelected')}
          options={countryOptionsWithUnknown(
            language,
            t('profile.country.unknown'),
          )}
          // 비울 수 없는 칸이다(SD-7) — 지우기가 없는 선택란은 `null`을 받지 않는다.
          value={value.countryCode ?? undefined}
          onChange={(next) => update({ countryCode: next || null })}
        />
      </FieldBlock>

      <Text size="sm" color="secondary">
        {t('profile.note.choices')}
      </Text>
      <Text size="sm" color="secondary">
        {t('profile.note.language')}
      </Text>
    </div>
  )
}

/** 칸 하나 + 그 아래 안내 한 줄(시안 `field / *`의 `hint`). */
function FieldBlock({ hint, children }: { hint: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-2">
      {children}
      <Text size="sm" color="secondary">
        {hint}
      </Text>
    </div>
  )
}

/**
 * 선택 값(`string`)을 계약값으로 좁힌다. 계약값이 아닌 입력을 걸러 내는 방어라 남긴다
 * (SPEC-FDH-209-web §3.3).
 */
function toGender(value: string): ProfileUpdate['gender'] {
  return GENDERS.find((gender) => gender === value) ?? null
}
