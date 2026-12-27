/*
 * Copyright (C) 2022 - 2025 Elytrium
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package net.elytrium.limboauth.socialaddon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InteractionsTest {
  private final MobileLinks links = new MobileLinks(Clock.systemUTC());
  private final List<MobileLinks.Prompt> approved = new ArrayList<>();
  private final HttpClient client = HttpClient.newHttpClient();
  private KeyPair keys;
  private HttpServer server;

  @BeforeEach
  void start() throws Exception {
    this.keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    byte[] encoded = this.keys.getPublic().getEncoded();
    String key = HexFormat.of().formatHex(encoded, encoded.length - 32, encoded.length);
    this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
    this.server.createContext(Interactions.PATH, new Interactions("11", "22", key, this.links, this.approved::add));
    this.server.start();
  }

  @AfterEach
  void close() {
    this.server.stop(0);
  }

  private HttpResponse<String> send(String body, int age, boolean tamper) throws Exception {
    String timestamp = Long.toString(Instant.now().getEpochSecond() - age);
    Signature signer = Signature.getInstance("Ed25519");
    signer.initSign(this.keys.getPrivate());
    signer.update((timestamp + body).getBytes(StandardCharsets.UTF_8));
    String signature = HexFormat.of().formatHex(signer.sign());
    URI uri = URI.create("http://127.0.0.1:" + this.server.getAddress().getPort() + Interactions.PATH);
    var request = HttpRequest.newBuilder(uri).header("X-Signature-Timestamp", timestamp)
        .header("X-Signature-Ed25519", signature).POST(HttpRequest.BodyPublishers.ofString(tamper ? body + " " : body)).build();
    return this.client.send(request, HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void signedPingAndAuthenticationFailures() throws Exception {
    String ping = "{\"type\":1}";
    assertEquals(ping, this.send(ping, 0, false).body());
    assertEquals(401, this.send(ping, 301, false).statusCode());
    assertEquals(401, this.send(ping, 0, true).statusCode());
  }

  @Test
  void discordApprovalStillRequiresMinecraft() throws Exception {
    var owner = new MobileLinks.Owner(UUID.randomUUID(), "123", ".alex");
    String code = this.links.start(owner).code();
    String common = """
        "application_id":"11","guild_id":"22","member":{"user":{"id":"99","username":"player"}},
        """;
    String command = "{" + common + """
        "type":2,"data":{"name":"vincular","options":[{"name":"codigo","value":"%s"}]}}
        """.replace("%s", code);
    assertFalse(this.send(command.replace("22\"", "21\""), 0, false).body().contains(".alex"));
    var data = JsonParser.parseString(this.send(command, 0, false).body()).getAsJsonObject().getAsJsonObject("data");
    assertEquals(64, data.get("flags").getAsInt());
    assertTrue(data.get("content").getAsString().contains(".alex"));
    assertNull(this.links.pending(owner));
    var buttons = data.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("components");
    String id = buttons.get(0).getAsJsonObject().get("custom_id").getAsString();
    String click = "{" + common + "\"type\":3,\"data\":{\"custom_id\":\"" + id + "\"}}";
    assertTrue(this.send(click, 0, false).body().contains("Minecraft"));
    this.send(click, 0, false);
    assertEquals(1, this.approved.size());
    assertTrue(this.links.consume(owner, this.approved.get(0)));
  }
}
