package com.yris.admin.publish.controller.external;

import com.yris.admin.publish.dto.api.external.request.ListBadgeUpdateRequest;
import com.yris.admin.publish.dto.api.external.request.VisibilityUpdateRequest;
import com.yris.admin.publish.dto.api.external.response.ListBadgeResponse;
import com.yris.admin.publish.dto.api.external.response.VisibilityResponse;
import com.yris.admin.publish.dto.api.external.response.VisibilityToggleResponse;
import com.yris.admin.publish.dto.interdomain.command.UpdateAnimeVisibilityCommand;
import com.yris.admin.publish.dto.interdomain.command.UpdateEpisodeVisibilityCommand;
import com.yris.admin.publish.dto.interdomain.command.UpdateListBadgeCommand;
import com.yris.admin.publish.dto.interdomain.result.ListBadgeResult;
import com.yris.admin.publish.dto.interdomain.result.VisibilityResult;
import com.yris.admin.publish.dto.interdomain.result.VisibilityToggleResult;
import com.yris.admin.publish.service.VisibilityService;
import jakarta.validation.constraints.Positive;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「작품 게시」 탭의 공개 축 HTTP 경계 — 조회 1종과 토글 2종, 같은 패널의 목록 강조 변경 1종.
 *
 * <p>게시 축과 컨트롤러를 가른 것은 리소스가 다르기 때문이다(D-8). 게시 축은 «무엇을 내보내는가»이고 이쪽은 «내보낸 것을 지금 보이게 할 것인가»다 — 두 패널이
 * 각각 자기 축만 다시 읽으므로 응답 경계도 그렇게 갈린다.
 *
 * <p>회차 토글의 경로가 {@code /v1/anime/{animeId}/episodes/{episodeId}/visibility}인 것은 회차가 작품의
 * <strong>서브리소스</strong>이기 때문이다. 회차 식별자만으로 짚으면 남의 작품의 회차를 그 작품의 것인 양 바꾸게 된다.
 *
 * <p>두 토글 다 멱등이다. 같은 값으로 다시 불러도 결과가 같으므로 화면이 재요청을 막을 필요가 없다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}")
public class VisibilityController {

  private final VisibilityService visibilityService;

  public VisibilityController(VisibilityService visibilityService) {
    this.visibilityService = visibilityService;
  }

  /** 공개 축 한 벌 — 작품 상태와 「숨기면 사라질 게시본」 건수(작품 전체 모수), 목록 강조. */
  @GetMapping("/visibility")
  public VisibilityResponse read(@PathVariable @Positive long animeId) {
    VisibilityResult result = visibilityService.read(animeId);
    return new VisibilityResponse(result.status(), result.publishedViewCount(), result.listBadge());
  }

  /**
   * 목록 강조 변경 — 작품의 강조 칸 하나만 바꾸고 저장된 값을 돌려준다. {@code null}이면 끈다.
   *
   * <p>작품 공개 상태와 무관하게 받는다. 키 누락과 어휘 판정은 service가 진다.
   */
  @PutMapping(path = "/list-badge", consumes = MediaType.APPLICATION_JSON_VALUE)
  public ListBadgeResponse updateListBadge(
      @PathVariable @Positive long animeId, @RequestBody ListBadgeUpdateRequest request) {
    ListBadgeResult result =
        visibilityService.updateListBadge(new UpdateListBadgeCommand(animeId, request.listBadge()));
    return new ListBadgeResponse(result.listBadge());
  }

  /** 작품 공개 토글 — 회차 축으로 전파하지 않는다(FR-17 · SD-6). */
  @PutMapping(path = "/visibility", consumes = MediaType.APPLICATION_JSON_VALUE)
  public VisibilityToggleResponse updateAnime(
      @PathVariable @Positive long animeId, @RequestBody VisibilityUpdateRequest request) {
    VisibilityToggleResult result =
        visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, request.status()));
    return new VisibilityToggleResponse(result.status());
  }

  /**
   * 회차 공개 토글 — 작품 축으로 전파하지 않는다(FR-17 · SD-6).
   *
   * <p>두 입구가 이 하나를 부른다(SD-10): 게시 패널의 「이 회차 가리기」와 공개 상태 리스트의 행. 같은 값의 두 자리라 어느 쪽에서 눌러도 둘이 함께 바뀐다.
   */
  @PutMapping(
      path = "/episodes/{episodeId}/visibility",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public VisibilityToggleResponse updateEpisode(
      @PathVariable @Positive long animeId,
      @PathVariable @Positive long episodeId,
      @RequestBody VisibilityUpdateRequest request) {
    VisibilityToggleResult result =
        visibilityService.updateEpisode(
            new UpdateEpisodeVisibilityCommand(animeId, episodeId, request.status()));
    return new VisibilityToggleResponse(result.status());
  }
}
