package com.yris.core.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.yris.core.common.Gender;
import com.yris.core.users.dto.api.external.request.ProfileUpdateRequest;
import com.yris.core.users.dto.api.external.response.ProfileDetailResponse;
import com.yris.core.users.dto.api.external.response.ProfileSaveResponse;
import com.yris.core.users.dto.api.external.response.UserProfileResponse;
import com.yris.core.users.dto.api.internal.response.UserProfilesInternalResponse;
import com.yris.core.users.dto.interdomain.command.RegisterAccountCommand;
import com.yris.core.users.dto.interdomain.command.UpdateProfileCommand;
import com.yris.core.users.dto.interdomain.result.DisplayNameResult;
import com.yris.core.users.dto.interdomain.result.ProfileDetailResult;
import com.yris.core.users.dto.interdomain.result.ProfileSaveResult;
import com.yris.core.users.dto.interdomain.result.UserProfileResult;
import com.yris.core.users.entity.UserProfile;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 표시 조회 계약 불변 — 케이스 35 (NFR-2 · SPEC §3 · ARCH §8).
 *
 * <p>2026-07-25 개정 전까지 이 파일이 고정하던 명제는 "{@code country_code}·{@code gender}는 스키마 선반영뿐"이었다. 두 칸은 이제
 * {@code user_profiles}의 정식 수집 항목이라(§6 D-11 · FR-18) 그 명제는 거짓이다. <b>바뀌지 않은 것</b>은 표시 계약이다: 프로필이 아무리
 * 늘어도 {@code GET /v1/users/me}는 여전히 3종이고 프로필 항목은 전용 계약({@code /v1/users/me/profile})에만 있다.
 *
 * <p>눈으로 훑는 검사가 아니라 룰로 고정하는 이유는 확장 압력의 방향이다 — 프로필 항목이 늘 때 가장 싼 선택은 "이미 쓰이는 표시 응답에 한 칸 더"이고, 그 순간
 * 계약이 둘로 갈린 이유(최소 노출 — auth.md C-4)가 조용히 사라진다. 프로필 확장이 표시 계약을 건드리지 않는 것, 그것이 NFR-2다.
 *
 * <p>구조 룰(ArchitectureTest)과 파일을 나눈 것은 근거가 다르기 때문이다 — 저기는 D-16 레이어 규범, 여기는 개인정보 노출 범위다.
 */
class PersonalDataExposureTest {

  /** 표시 조회가 주는 전부 — 개수도 순서도 계약이다. */
  private static final List<String> DISPLAY_FIELDS = List.of("nickname", "nicknameCode", "email");

  /**
   * 프로필 전용 계약에만 있어야 하는 항목.
   *
   * <p>닉네임·코드가 빠진 것은 표시 축이 그 둘로 바뀌었기 때문이다 — 프로필 계약과 표시 계약 <b>양쪽에</b> 정당하게 실린다. 나머지 셋은 여전히 프로필 계약에만
   * 있다. 표시 언어는 프로필 항목에서 빠졌다(ARCH-FDH-209 SD-3).
   */
  private static final List<String> PROFILE_ITEMS = List.of("birthDate", "gender", "countryCode");

  /** 필드 이름 <b>전체 일치</b>다 — {@code nicknameLanguage}(발급 언어)는 프로필 항목이 아니라 걸리지 않는다. */
  private static final String PROFILE_ITEM_PATTERN = String.join("|", PROFILE_ITEMS);

  private static final JavaClasses PRODUCTION_CLASSES =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages("com.yris.core");

  @Nested
  @DisplayName("표시 조회 계약")
  class DisplayContract {

    @Test
    @DisplayName("응답 DTO의 필드는 nickname·nicknameCode·email 정확히 3개다")
    void responseHasExactlyThreeFields() {
      assertThat(componentsOf(UserProfileResponse.class))
          .containsExactlyElementsOf(DISPLAY_FIELDS)
          .doesNotContainAnyElementsOf(PROFILE_ITEMS);
    }

    @Test
    @DisplayName("서비스 결과에도 표시 3종 밖의 값이 실리지 않는다")
    void resultCarriesNothingBeyondDisplayFields() {
      // 응답 DTO만 좁혀 두면 결과 record에 실린 값이 다음 확장에서 그대로 응답으로 샌다.
      assertThat(componentsOf(UserProfileResult.class))
          .containsExactlyElementsOf(DISPLAY_FIELDS)
          .doesNotContainAnyElementsOf(PROFILE_ITEMS);
    }
  }

  @Nested
  @DisplayName("서비스 간 표시 이름 계약")
  class InterServiceDisplayName {

    @Test
    @DisplayName("내부 응답 항목의 필드는 userId·nickname·nicknameCode 정확히 3개다")
    void itemHasExactlyThreeFields() {
      assertThat(componentsOf(UserProfilesInternalResponse.Item.class))
          .containsExactly("userId", "nickname", "nicknameCode")
          .doesNotContainAnyElementsOf(PROFILE_ITEMS)
          .doesNotContain("email");
    }

    @Test
    @DisplayName("서비스 결과에도 식별자·닉네임·코드 밖의 값이 실리지 않는다")
    void resultCarriesOnlyIdentifierAndDisplayName() {
      // 다른 서비스가 받은 값은 그쪽이 저장·노출할 수 있다 — 결과 record가 넓어지는 순간 다음 확장에서 응답으로 샌다.
      assertThat(componentsOf(DisplayNameResult.class))
          .containsExactly("uid", "nickname", "nicknameCode")
          .doesNotContainAnyElementsOf(PROFILE_ITEMS)
          .doesNotContain("email");
    }
  }

  @Nested
  @DisplayName("프로필 항목 격리")
  class ProfileItemIsolation {

    @Test
    @DisplayName("프로필 항목은 프로필 전용 계약에만 필드로 있다")
    void profileItemsLiveOnlyInProfileContracts() {
      fields()
          .that()
          .areDeclaredInClassesThat()
          .resideInAnyPackage("com.yris.core.users.dto..", "com.yris.core.users.entity..")
          .and()
          .haveNameMatching(PROFILE_ITEM_PATTERN)
          .should()
          .beDeclaredInClassesThat()
          // 중첩 record(가입 입력의 Profile·엔티티의 Values)까지 포함하는 "소속" 판정이다.
          .belongToAnyOf(
              ProfileDetailResponse.class,
              ProfileSaveResponse.class,
              ProfileUpdateRequest.class,
              ProfileDetailResult.class,
              ProfileSaveResult.class,
              UpdateProfileCommand.class,
              RegisterAccountCommand.class,
              UserProfile.class)
          .as("프로필 항목은 프로필 계약·엔티티에만 실린다 — 표시 계약은 확장 대상이 아니다(NFR-2)")
          .allowEmptyShould(true)
          .check(PRODUCTION_CLASSES);
    }

    @Test
    @DisplayName("프로필 조회·저장 응답이 프로필 항목의 웹 경계다")
    void profileResponseCarriesEveryItem() {
      // 표시 계약에 없다는 명제는 "어디에도 없다"가 아니다 — 갈 곳이 따로 있다는 것까지 함께 고정한다.
      assertThat(componentsOf(ProfileDetailResponse.class)).containsAll(PROFILE_ITEMS);
      assertThat(componentsOf(ProfileSaveResponse.class)).containsAll(PROFILE_ITEMS);
    }
  }

  @Nested
  @DisplayName("성별 참조 범위")
  class GenderReach {

    /** 성별을 읽어도 되는 곳 — 제출을 받는 인증, 저장·조회하는 사용자, 타입이 사는 공용뿐이다. */
    private static final String[] ALLOWED_PACKAGES = {
      "com.yris.core.users..", "com.yris.core.auth..", "com.yris.core.common.."
    };

    @Test
    @DisplayName("성별은 users·auth·common 밖에서 참조되지 않는다")
    void genderStaysInsideProfileDomains() {
      // 성별을 추천·편성에 쓰지 않는다는 약속은 문장이 아니라 참조 범위로만 지켜진다 —
      // 가이드·큐레이션이 이 타입을 한 번 집으면 그 순간 수집 목적이 조용히 넓어진다.
      noClasses()
          .that()
          .resideOutsideOfPackages(ALLOWED_PACKAGES)
          .should()
          .dependOnClassesThat()
          .belongToAnyOf(Gender.class)
          .as("성별은 프로필 계약을 다루는 도메인 안에만 있다")
          .check(PRODUCTION_CLASSES);
    }
  }

  private static List<String> componentsOf(Class<?> contract) {
    return Arrays.stream(contract.getRecordComponents()).map(RecordComponent::getName).toList();
  }
}
