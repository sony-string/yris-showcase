package com.yris.core.users.controller.internal;

import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.users.dto.api.internal.response.UserProfilesInternalResponse;
import com.yris.core.users.dto.interdomain.query.DisplayNamesQuery;
import com.yris.core.users.dto.interdomain.result.DisplayNameResult;
import com.yris.core.users.service.UserProfileService;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 같이보기 서버용 표시 이름 일괄 조회 — core의 첫 서비스 간 API다.
 *
 * <p>인증 인자를 두지 않는다. 내주는 값이 닉네임·코드뿐이라 공유 시크릿의 주입·회전 비용이 지키는 것보다 크고, 방어는 내부 포트 분리(이 패키지의 컨트롤러는 내부 포트로
 * 들어온 요청만 받는다 — {@link com.yris.core.common.internalapi.InternalPortGuard})와 사설 네트워크가 맡는다.
 *
 * <p>{@code ids}를 문자열 하나로 받아 직접 나눈다. Spring의 목록 변환에 맡기면 빈 토큰이 조용히 사라지고 {@code UUID.fromString}이 비정규
 * 표기({@code 1-1-1-1-1})까지 받아들여, 호출자의 버그가 400이 아니라 「없는 사용자」로 묻힌다.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class UserProfileInternalController {

  /** 한 요청의 사용자 수 상한 — 중복을 합친 뒤 센다. 호출자는 이 크기로 나눠 부른다. */
  static final int MAX_IDS = 100;

  private static final Pattern CANONICAL_UUID =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  /** 거부한 값을 싣지 않는다 — 응답이 곧 로그·추적에 남는 자리라 입력을 되비추지 않는다. */
  private static final String INVALID_IDS_DETAIL = "ids는 쉼표로 구분한 UUID 1~100개여야 합니다.";

  private final UserProfileService userProfileService;

  @GetMapping("/v1/internal/users/profiles")
  public UserProfilesInternalResponse getProfiles(
      @RequestParam(name = "ids", required = false) String ids) {
    Set<UUID> uids = parseIds(ids);
    List<DisplayNameResult> results =
        userProfileService.findDisplayNames(new DisplayNamesQuery(uids));
    // 식별자·닉네임은 싣지 않는다 — 개수만으로 호출 규모와 누락 비율을 본다.
    log.info("users.profiles.internal requested={} found={}", uids.size(), results.size());
    return new UserProfilesInternalResponse(
        results.stream()
            .map(
                result ->
                    UserProfilesInternalResponse.Item.from(
                        result.uid(), result.nickname(), result.nicknameCode()))
            .toList());
  }

  /**
   * 쉼표로 나눈 토큰을 하나씩 검사하고 순서를 지킨 채 중복을 합친다.
   *
   * <p>누락도 여기서 400으로 만든다 — {@code required = true}에 맡기면 누락만 Spring 기본 처리 경로를 타 다른 형식 오류와 응답 모양이
   * 갈린다. 끝 쉼표·연속 쉼표가 만드는 빈 토큰을 살리려고 {@code split}의 한도를 음수로 준다.
   */
  private static Set<UUID> parseIds(String ids) {
    if (ids == null) {
      throw new InvalidRequestException(INVALID_IDS_DETAIL);
    }
    Set<UUID> uids = new LinkedHashSet<>();
    for (String raw : ids.split(",", -1)) {
      String token = raw.strip();
      if (token.isEmpty() || !CANONICAL_UUID.matcher(token).matches()) {
        throw new InvalidRequestException(INVALID_IDS_DETAIL);
      }
      uids.add(UUID.fromString(token));
    }
    if (uids.size() > MAX_IDS) {
      throw new InvalidRequestException(INVALID_IDS_DETAIL);
    }
    return uids;
  }
}
