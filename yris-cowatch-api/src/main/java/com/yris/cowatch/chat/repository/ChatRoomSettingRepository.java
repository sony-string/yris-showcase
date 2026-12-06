package com.yris.cowatch.chat.repository;

import com.yris.cowatch.chat.entity.ChatRoomSetting;
import org.springframework.data.jpa.repository.JpaRepository;

/** 채팅 방 설정 행 — 방 ID가 PK다. */
public interface ChatRoomSettingRepository extends JpaRepository<ChatRoomSetting, String> {}
