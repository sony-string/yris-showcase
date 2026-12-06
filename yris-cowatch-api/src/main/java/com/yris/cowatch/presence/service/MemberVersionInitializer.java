package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 새 방 — 사건을 낸 스레드에서 동기로 목록 버전 0과 방장 버전을 적는다. 있으면 덮지 않는다. */
@Component
public class MemberVersionInitializer {

  private final PresenceRedisRepository repository;

  public MemberVersionInitializer(PresenceRedisRepository repository) {
    this.repository = repository;
  }

  @EventListener
  void onRoomCreated(RoomCreated created) {
    repository.memberInit(created.room().roomId(), created.room().hostVersion());
  }
}
