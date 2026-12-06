package com.yris.cowatch.common.realtime;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** 원문 HTTP 업그레이드 요청 — 핸드셰이크 응답 코드·헤더·본문을 그대로 본다(HTTP 클라이언트는 업그레이드 헤더를 막는다). */
final class RawHandshake {

  /**
   * 응답.
   *
   * @param status 상태 코드
   * @param headers 헤더(이름 소문자)
   * @param body 101이 아니면 받은 본문
   * @param socket 101이면 열린 소켓 — 호출자가 닫는다
   */
  record Response(int status, Map<String, String> headers, String body, Socket socket) {}

  private RawHandshake() {}

  static Response upgrade(int port, Map<String, String> extraHeaders) throws Exception {
    Socket socket = new Socket("localhost", port);
    socket.setSoTimeout(5000);
    StringBuilder request =
        new StringBuilder("GET /ws HTTP/1.1\r\n")
            .append("Host: localhost:")
            .append(port)
            .append("\r\n")
            .append("Upgrade: websocket\r\n")
            .append("Connection: Upgrade\r\n")
            .append("Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n")
            .append("Sec-WebSocket-Version: 13\r\n");
    extraHeaders.forEach(
        (name, value) -> request.append(name).append(": ").append(value).append("\r\n"));
    request.append("\r\n");
    OutputStream out = socket.getOutputStream();
    out.write(request.toString().getBytes(StandardCharsets.US_ASCII));
    out.flush();
    InputStream in = socket.getInputStream();
    String head = readHead(in);
    String[] lines = head.split("\r\n");
    int status = Integer.parseInt(lines[0].split(" ")[1]);
    Map<String, String> headers = new LinkedHashMap<>();
    for (int i = 1; i < lines.length; i++) {
      int colon = lines[i].indexOf(':');
      if (colon > 0) {
        headers.put(
            lines[i].substring(0, colon).trim().toLowerCase(),
            lines[i].substring(colon + 1).trim());
      }
    }
    if (status == 101) {
      return new Response(status, headers, "", socket);
    }
    int length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
    byte[] body = in.readNBytes(length);
    socket.close();
    return new Response(status, headers, new String(body, StandardCharsets.UTF_8), null);
  }

  private static String readHead(InputStream in) throws Exception {
    ByteArrayOutputStream head = new ByteArrayOutputStream();
    int matched = 0;
    byte[] end = {'\r', '\n', '\r', '\n'};
    while (matched < 4) {
      int b = in.read();
      if (b < 0) {
        break;
      }
      head.write(b);
      matched = b == end[matched] ? matched + 1 : (b == '\r' ? 1 : 0);
    }
    return head.toString(StandardCharsets.US_ASCII);
  }
}
