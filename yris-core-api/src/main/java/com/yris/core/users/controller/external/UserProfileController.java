package com.yris.core.users.controller.external;

import com.yris.core.common.Gender;
import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.users.dto.api.external.request.ProfileUpdateRequest;
import com.yris.core.users.dto.api.external.response.ProfileDetailResponse;
import com.yris.core.users.dto.api.external.response.ProfileSaveResponse;
import com.yris.core.users.dto.interdomain.command.UpdateProfileCommand;
import com.yris.core.users.dto.interdomain.query.ProfileDetailQuery;
import com.yris.core.users.dto.interdomain.result.ProfileDetailResult;
import com.yris.core.users.dto.interdomain.result.ProfileSaveResult;
import com.yris.core.users.nickname.NicknameCodes;
import com.yris.core.users.service.UserProfileService;
import jakarta.validation.Valid;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 프로필 일괄 조회·수정 (ARCH-FDH-209 §5).
 *
 * <p>표시 조회({@code GET /v1/users/me} — {@link UserController})와 컨트롤러를 가른 것은 계약이 다르기 때문이다: 저쪽은 프로필
 * 확장과 무관하게 <b>필드 3개로 고정</b>이고(NFR-2), 프로필 항목은 전부 이쪽 계약에만 있다.
 *
 * <p>경로가 {@code /v1}인 것은 인증 쿠키를 발급·소비하지 않기 때문이다(D-36 판단 규칙) — AT는 헤더로 온다.
 *
 * <p>응답 조립이 여기 있는 것은 레이어 규칙 때문이다 — {@code dto.api}는 {@code dto.interdomain}을 참조하지 않으므로 응답 record가
 * 결과 record를 받는 팩토리를 둘 수 없다. 식별 코드의 0 채움은 두 응답 모두 {@link NicknameCodes#format(long)} 하나를 거친다. 변환이
 * 둘이 되면 같은 코드가 응답마다 갈린다.
 */
@RestController
@RequestMapping("/v1/users/me/profile")
@RequiredArgsConstructor
public class UserProfileController {

  private final UserProfileService userProfileService;

  /** 계정 정보 3종 + 프로필 5종. {@code Accept-Language}를 읽지 않는다 — 표시 언어가 계약에서 빠졌다(SD-3). */
  @GetMapping
  public ProfileDetailResponse getMyProfile(@AuthenticatedUser Long userId) {
    ProfileDetailResult result = userProfileService.getProfile(new ProfileDetailQuery(userId));
    ProfileDetailResult.Account account = result.account();
    return new ProfileDetailResponse(
        new ProfileDetailResponse.AccountResponse(
            account.name(), account.email(), account.provider().name()),
        result.birthDate(),
        result.nickname(),
        NicknameCodes.format(result.nicknameCode()),
        result.gender() == null ? null : result.gender().code(),
        result.countryCode());
  }

  /**
   * 일괄 교체 — 200과 저장된 프로필 5종이다(LD-6). 계정 정보는 이 저장이 바꾸지 못하므로 싣지 않는다.
   *
   * <p>허용 문자·길이·필수 검증이 여기(요청 검증)에 있으므로 금칙어 판정(서비스)보다 <b>먼저</b> 돈다 — 둘 다 걸리는 입력은 400이 되고, 화면은 "쓸 수
   * 없는 문자"와 "다른 이름을 골라 주세요"를 갈라 보여 준다. 성별·국가 누락도 같은 400이라 판정까지 가지 않는다(LD-7).
   */
  @PutMapping
  public ProfileSaveResponse updateMyProfile(
      @AuthenticatedUser Long userId, @Valid @RequestBody ProfileUpdateRequest request) {
    ProfileSaveResult result =
        userProfileService.replaceProfile(
            new UpdateProfileCommand(
                userId,
                request.nickname(),
                gender(request.gender()),
                country(request.countryCode())));
    return new ProfileSaveResponse(
        result.birthDate(),
        result.nickname(),
        NicknameCodes.format(result.nicknameCode()),
        result.gender() == null ? null : result.gender().code(),
        result.countryCode());
  }

  private Gender gender(String value) {
    if (value == null) {
      return null;
    }
    return Gender.from(value)
        .orElseThrow(
            () -> new InvalidRequestException("지원하지 않는 gender입니다: gender=%s".formatted(value)));
  }

  /** 소문자로 와도 대문자로 굳혀 저장한다 — 표기가 갈리면 같은 나라가 지표에서 둘로 세어진다. */
  private String country(String value) {
    return value == null ? null : value.toUpperCase(Locale.ROOT);
  }
}
