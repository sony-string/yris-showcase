package com.yris.cowatch.chat.service;

import com.yris.cowatch.common.event.ChatDelivery;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 받는 서버의 100ms 묶음. 방별로 원소를 받은 순서대로 쌓아 두고, 100ms마다 한 번 모든 방을 비워 {@code /topic/rooms/{roomId}/chat}로
 * 배열 하나씩 보낸다.
 *
 * <p>방마다 타이머를 두지 않고 전 방 공통 주기 하나로 비운다 — 더해지는 지연은 0~100ms다. 한 방 전송이 실패해도 다른 방과 다음 주기는 계속한다.
 */
@Slf4j
@Component
public class ChatFrameBatcher implements ChatDelivery {

  static final long WINDOW_MS = 100;

  private final SimpMessageSendingOperations messaging;
  private final Map<String, List<JsonNode>> pending = new ConcurrentHashMap<>();
  private final Object sending = new Object();
  private final ScheduledExecutorService ticker =
      Executors.newSingleThreadScheduledExecutor(
          Thread.ofPlatform().name("chat-batch").daemon().factory());

  public ChatFrameBatcher(SimpMessageSendingOperations messaging) {
    this.messaging = messaging;
  }

  @PostConstruct
  void start() {
    ticker.scheduleAtFixedRate(this::flush, WINDOW_MS, WINDOW_MS, TimeUnit.MILLISECONDS);
  }

  /** 서버 종료 — 남은 원소를 한 번 내보낸다(최선 노력). */
  @PreDestroy
  void shutdown() {
    ticker.shutdown();
    flush();
  }

  @Override
  public void deliver(String roomId, JsonNode element) {
    // compute와 remove는 같은 키에서 원자적이다 — 비우는 도중에 들어온 원소는 다음 주기의 새 목록에 쌓인다.
    pending.compute(
        roomId,
        (id, elements) -> {
          List<JsonNode> list = elements == null ? new ArrayList<>() : elements;
          list.add(element);
          return list;
        });
  }

  /** 방 종료 알림 직전 — 그 방에 쌓인 것을 지금 보낸다. 주기 비우기가 그 방을 보내던 중이면 끝나기를 기다린다. */
  @Override
  public void flushRoom(String roomId) {
    send(roomId);
  }

  /** 쌓인 방을 전부 비워 보낸다. 예외를 밖으로 내지 않는다 — 주기 작업은 예외 한 번에 멈춘다. */
  void flush() {
    for (String roomId : pending.keySet()) {
      send(roomId);
    }
  }

  /** 한 방을 비워 보낸다. 꺼내기와 보내기를 한 잠금으로 묶는다 — 방 종료 직전 비우기가 돌아온 뒤에는 그 방의 꺼낸 묶음이 남아 있지 않다. */
  private void send(String roomId) {
    synchronized (sending) {
      List<JsonNode> batch = pending.remove(roomId);
      if (batch == null) {
        return;
      }
      try {
        messaging.convertAndSend("/topic/rooms/" + roomId + "/chat", batch);
      } catch (RuntimeException e) {
        log.warn(
            "chat batch send failed roomId={} elements={} cause={}",
            roomId,
            batch.size(),
            e.toString());
      }
    }
  }
}
