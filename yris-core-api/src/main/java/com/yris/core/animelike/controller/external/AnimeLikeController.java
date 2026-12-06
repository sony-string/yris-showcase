package com.yris.core.animelike.controller.external;

import com.yris.core.animelike.dto.api.external.response.AnimeLikeResponse;
import com.yris.core.animelike.dto.interdomain.command.AnimeLikeCommand;
import com.yris.core.animelike.dto.interdomain.query.AnimeLikeQuery;
import com.yris.core.animelike.service.AnimeLikeService;
import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 회원 좋아요 경계 — 넣기·취소가 {@code PUT}·{@code DELETE}인 것은 둘 다 멱등이기 때문이다.
 *
 * <p>가이드 요청과 달리 그 브라우저의 비회원 좋아요를 계정으로 옮기지 않는다(SD-5) — 로그인하면 비회원 때 누른 하트는 보이지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class AnimeLikeController {

  private final AnimeLikeService animeLikeService;

  @GetMapping("/v1/anime/{animeId}/like")
  AnimeLikeResponse get(@AuthenticatedUser Long userId, @PathVariable long animeId) {
    return new AnimeLikeResponse(
        animeLikeService.isLiked(new AnimeLikeQuery(userId, null, animeId)));
  }

  @PutMapping("/v1/anime/{animeId}/like")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void like(@AuthenticatedUser Long userId, @PathVariable long animeId) {
    animeLikeService.like(new AnimeLikeCommand(userId, null, animeId));
    UsageEvents.record(UsageEvent.of(UsageEventType.ANIME_LIKE).with("anime_id", animeId));
  }

  @DeleteMapping("/v1/anime/{animeId}/like")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void unlike(@AuthenticatedUser Long userId, @PathVariable long animeId) {
    animeLikeService.unlike(new AnimeLikeCommand(userId, null, animeId));
    UsageEvents.record(UsageEvent.of(UsageEventType.ANIME_UNLIKE).with("anime_id", animeId));
  }
}
