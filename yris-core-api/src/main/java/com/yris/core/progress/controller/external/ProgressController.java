package com.yris.core.progress.controller.external;

import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.progress.dto.api.external.request.ProgressDeclarationRequest;
import com.yris.core.progress.dto.interdomain.command.DeclareProgressCommand;
import com.yris.core.progress.service.ProgressService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 진행도 선언 — "여기까지 봤어요!" 버튼의 서버측 (FR-5 · US-3).
 *
 * <p>경로가 {@code /v1}인 것은 인증 쿠키를 발급·소비하지 않기 때문이다(D-36 판단 규칙) — AT는 헤더로 온다.
 */
@RestController
@RequestMapping("/v1/users/me/progress")
@RequiredArgsConstructor
public class ProgressController {

  private final ProgressService progressService;

  /**
   * 선언은 <b>204·본문 없음</b>이다.
   *
   * <p>저장된 값을 돌려주지 않는 이유: 가이드 화면에 현재 진행도를 드러내는 표시를 두지 않기로 했으므로(FR-6 · SD-2) FE가 돌려받은 값을 쓸 자리가 없다.
   * 버튼은 저장과 완료 안내만 한다.
   *
   * <p>{@code animeId}가 수치가 아니면 Spring의 타입 변환이 실패하고, 전역 advice가 그 4xx를 {@code invalid-request}로
   * 덮는다.
   */
  @PutMapping("/{animeId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void declare(
      @AuthenticatedUser Long userId,
      @PathVariable Long animeId,
      @Valid @RequestBody ProgressDeclarationRequest request) {
    progressService.declare(
        new DeclareProgressCommand(userId, animeId, request.season(), request.episode()));
    UsageEvents.record(
        UsageEvent.of(UsageEventType.GUIDE_PROGRESS_DECLARE)
            .with("anime_id", animeId)
            .with("season", request.season())
            .with("episode", request.episode()));
  }
}
