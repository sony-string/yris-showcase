package com.yris.core.animelike.controller.external;

import com.yris.core.animelike.dto.api.external.response.AnimeLikeResponse;
import com.yris.core.animelike.dto.interdomain.command.AnimeLikeCommand;
import com.yris.core.animelike.dto.interdomain.query.AnimeLikeQuery;
import com.yris.core.animelike.service.AnimeLikeService;
import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.web.YrisHeaders;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 비회원 좋아요 경계 — 누른 사람은 방문자 번호 필터가 정한 번호다(쿠키 → 헤더 → 새 번호).
 *
 * <p>번호는 사람을 증명하지 않는다. 쿠키를 지우면 다시 누를 수 있는 느슨한 중복 방지이고(SD-5), 넣기·취소의 남용은 IP 단위 한도가 막는다. 예전 번호의 좋아요를
 * 넘겨받지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class VisitorAnimeLikeController {

  private final AnimeLikeService animeLikeService;

  @GetMapping("/v1/visitors/anime/{animeId}/like")
  AnimeLikeResponse get(
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @PathVariable long animeId) {
    return new AnimeLikeResponse(
        animeLikeService.isLiked(new AnimeLikeQuery(null, visitorId, animeId)));
  }

  @PutMapping("/v1/visitors/anime/{animeId}/like")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void like(
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @PathVariable long animeId) {
    animeLikeService.like(new AnimeLikeCommand(null, visitorId, animeId));
    UsageEvents.record(UsageEvent.of(UsageEventType.ANIME_LIKE).with("anime_id", animeId));
  }

  @DeleteMapping("/v1/visitors/anime/{animeId}/like")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void unlike(
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @PathVariable long animeId) {
    animeLikeService.unlike(new AnimeLikeCommand(null, visitorId, animeId));
    UsageEvents.record(UsageEvent.of(UsageEventType.ANIME_UNLIKE).with("anime_id", animeId));
  }
}
