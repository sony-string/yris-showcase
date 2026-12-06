package com.yris.core.users.entity;

import com.yris.core.common.Gender;
import com.yris.core.common.Language;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 사용자 프로필 (ARCH §4 ⑨ · §6 D-11) — {@link User}와 1:1.
 *
 * <p>수집 목적이 셋으로 갈린다: <b>법률</b>({@code birthDate}) / <b>내부 지표</b>({@code countryCode}·{@code
 * gender}) / <b>편의</b>(닉네임·이미지). 회원은 성별·국가를 가입이 채우고 저장 계약이 빈 값을 거부한다(ARCH-FDH-209 LD-7).
 *
 * <p>{@code birthDate}는 <b>회원은 가입 경로 앱 검사로 필수, 시스템 계정은 NULL</b>이다(ARCH-FDH-336 LD-1). 어드민이 만드는 시스템
 * 계정(봇)에는 생년월일이 없고 없는 값을 지어내지 않는다 — 그래서 DB 제약이 아니라 가입 요청 검증이 회원의 필수를 지킨다. 시스템 계정 행은 admin-api가 직접
 * 쓰며 닉네임·코드만 채우고 성별·국가도 비워 둔다.
 *
 * <p>수정 경로는 <b>일괄 교체 하나</b>다(FR-19 — {@code PUT /v1/users/me/profile}). 필드별 setter가 없는 것은 그 계약을
 * 코드에서도 유지하기 위해서다 — 부분 수정 API가 생기면 그때 열 일이다.
 *
 * <p>닉네임과 {@code nicknameCode}는 <b>NOT NULL</b>이다 — 표시 이름에 폴백이 없어 비는 순간 화면이 이름을 잃는다. 가입 트랜잭션이 언제나
 * 발급하고 저장 계약은 닉네임을 필수로 받으므로 비는 경로가 없고, DB 제약이 그 사실을 지킨다.
 *
 * <p>{@code nicknameCode}는 서버 발급 전용이라 사용자 입력을 받지 않으며 닉네임을 저장·변경할 때 서비스가 (재)발급해 넘긴다. 저장은 숫자고 화면에 나가는
 * 0 채움 문자열은 응답을 만드는 자리에서 붙인다.
 *
 * <p>표시 언어 칸이 없다 — 표시 언어는 브라우저 로컬 전용이라 서버가 저장하지 않는다({@code V22}가 컬럼을 지웠다 · SD-3).
 *
 * <p>{@code profileImageUrl}은 1차에 항상 NULL이다 — 커스텀 업로드가 없고, 프로필 응답도 이미지를 싣지 않는다(SD-3).
 *
 * <p>닉네임 변경 12시간 제한의 상태({@code nicknameChangeCount}·{@code nicknameChangedAt})도 이 행에 둔다. 세는 것은 닉네임이
 * 실제로 바뀐 교체뿐이고, 셈은 {@link #replace} 하나가 한다 — 판정에 걸린 시도는 교체까지 오지 않으므로 세지 않는다. 어드민 변경은 이 칸을 모르는 다른
 * 서버가 닉네임만 직접 UPDATE 하므로 세지 않는다.
 */
@Entity
@Table(name = "user_profiles")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserProfile {

  /** 변경 제한 간격 — 마지막 변경 뒤 이만큼 지나야 다음 변경이 된다. 정확히 이만큼 지난 순간은 허용이다. */
  static final Duration NICKNAME_CHANGE_COOLDOWN = Duration.ofHours(12);

  /**
   * 제한을 받기 시작하는 변경 전 횟수.
   *
   * <p>2인 이유: 서버가 발급한 이름에서 처음 바꾸는 변경(변경 전 0)은 제한을 남기지 않는다. 그래서 두 번째 변경(변경 전 1)은 곧바로 되고, 세 번째 변경(변경
   * 전 2)부터 직전 변경 시각을 본다. 발급 이름은 사용자가 고른 이름이 아니라서, 처음 고른 이름을 다시 고칠 기회 한 번을 제한 밖에 둔다.
   */
  static final int COOLDOWN_FROM_COUNT = 2;

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @OneToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "user_id", nullable = false, unique = true)
  private User user;

  private LocalDate birthDate;

  @Column(length = 2)
  private String countryCode;

  @Enumerated(EnumType.STRING)
  @Column(length = 20)
  private Gender gender;

  @Column(nullable = false, length = 50)
  private String nickname;

  @Column(nullable = false)
  private Long nicknameCode;

  private String profileImageUrl;

  /** 닉네임이 실제로 바뀐 교체 횟수. 가입은 0에서 시작한다. */
  @Column(nullable = false)
  private int nicknameChangeCount;

  /** 마지막 닉네임 변경 시각(초 단위로 내림) — 한 번도 바꾸지 않았으면 {@code null}. */
  private Instant nicknameChangedAt;

  @Column(nullable = false)
  private Instant createdAt;

  @Column(nullable = false)
  private Instant updatedAt;

  private UserProfile(User user, Values values, String nickname, Long nicknameCode, Instant now) {
    this.user = user;
    this.birthDate = values.birthDate();
    this.countryCode = values.countryCode();
    this.gender = values.gender();
    this.nickname = nickname;
    this.nicknameCode = nicknameCode;
    this.createdAt = now;
    this.updatedAt = now;
  }

  public static UserProfile create(
      User user, Values values, String nickname, Long nicknameCode, Instant now) {
    return new UserProfile(user, values, nickname, nicknameCode, now);
  }

  /**
   * 지금 닉네임을 바꿀 수 없으면 바꿀 수 있게 되는 시각, 바꿀 수 있으면 비어 있다.
   *
   * <p>규칙: 변경 전 횟수가 {@value #COOLDOWN_FROM_COUNT} 이상이고 {@code now}가 마지막 변경 + 12시간보다 앞이면 막힌다. 같은
   * 닉네임을 다시 보내는 저장은 변경이 아니므로 이 판정을 부르지 않는 것이 호출자 몫이다.
   */
  public Optional<Instant> nicknameChangeBlockedUntil(Instant now) {
    if (nicknameChangeCount < COOLDOWN_FROM_COUNT || nicknameChangedAt == null) {
      return Optional.empty();
    }
    Instant next = nicknameChangedAt.plus(NICKNAME_CHANGE_COOLDOWN);
    return now.isBefore(next) ? Optional.of(next) : Optional.empty();
  }

  /**
   * 저장 계약의 일괄 교체 — 세 항목을 통째로 바꾼다(부분 수정이 아니다 · 멱등).
   *
   * <p>생년월일을 건드리지 않는 것이 {@link Values}와 갈라 둔 이유다. 생년월일은 가입 시점 값이 계정 수명 동안 유지된다(정정은 고객센터).
   *
   * <p>닉네임이 실제로 바뀔 때만 변경 횟수를 올리고 변경 시각을 남긴다. 같은 본문을 다시 보내도 셈이 늘지 않아야 멱등이 지켜진다. 변경 시각을 초 단위로 내리는 이유는
   * 거절 응답의 {@code nextChangeAt}이 초 단위 문자열이기 때문이다 — 판정 기준과 응답 값이 같은 수여야 "그 시각에 다시 보내면 된다"가 성립한다.
   */
  public void replace(Replacement values, Long nicknameCode, Instant now) {
    if (!Objects.equals(this.nickname, values.nickname())) {
      this.nicknameChangeCount++;
      this.nicknameChangedAt = now.truncatedTo(ChronoUnit.SECONDS);
    }
    this.nickname = values.nickname();
    this.nicknameCode = nicknameCode;
    this.gender = values.gender();
    this.countryCode = values.countryCode();
    this.updatedAt = now;
  }

  /**
   * 가입 트랜잭션이 채우는 값 묶음.
   *
   * <p>닉네임·코드가 여기 없는 것이 요점이다 — 둘 다 서버 발급 값이라 입력 묶음과 같은 자리에 두면 "받을 수도 있는 값"으로 읽힌다. {@code
   * nicknameLanguage}는 저장되지 않고 발급 언어를 고르는 데만 쓰인다.
   */
  public record Values(
      LocalDate birthDate, String countryCode, Gender gender, Language nicknameLanguage) {}

  /** 저장 계약이 전체 교체하는 세 항목. 셋 다 필수다 — 웹 경계가 빈 값을 400으로 끊는다(ARCH-FDH-209 LD-7). */
  public record Replacement(String nickname, Gender gender, String countryCode) {}
}
