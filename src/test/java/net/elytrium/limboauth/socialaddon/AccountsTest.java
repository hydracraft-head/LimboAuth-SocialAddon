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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.elytrium.limboauth.socialaddon.model.SocialPlayer;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.dao.Dao;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.dao.DaoManager;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.jdbc.JdbcConnectionSource;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.table.TableUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AccountsTest {
  private JdbcConnectionSource source;
  private Tokens tokens;
  private Accounts accounts;

  @BeforeEach
  void setup() throws Exception {
    this.source = new JdbcConnectionSource("jdbc:sqlite::memory:");
    TableUtils.createTable(this.source, SocialPlayer.class);
    Dao<SocialPlayer, String> dao = DaoManager.createDao(this.source, SocialPlayer.class);
    this.tokens = new Tokens(this.source);
    this.accounts = new Accounts(dao, this.tokens, null);
  }

  @AfterEach
  void close() throws Exception {
    this.source.close();
  }

  @Test
  void independentChannelsAndConsent() throws Exception {
    assertFalse(this.accounts.subscribe("alex", true));
    assertTrue(this.accounts.link("alex", false, "alex@example.org"));
    assertFalse(this.accounts.find("alex").subscribed());
    assertTrue(this.accounts.subscribe("alex", true));
    assertTrue(this.accounts.link("alex", true, "123456789012345678"));
    this.accounts.unlink("alex", true);
    assertTrue(this.accounts.find("alex").subscribed());
    assertNull(this.accounts.find("alex").getDiscordID());
    assertEquals(1, this.accounts.subscribers().size());
    this.accounts.subscribe("alex", false);
    assertTrue(this.accounts.subscribers().isEmpty());
    assertEquals("alex@example.org", this.accounts.find("alex").verifiedEmail());
    this.accounts.link("alex", true, "34");
    this.accounts.unlink("alex", false);
    assertEquals(34L, this.accounts.find("alex").getDiscordID());
    assertNull(this.accounts.find("alex").verifiedEmail());
  }

  @Test
  void rejectsReassignment() throws Exception {
    assertTrue(this.accounts.link("alex", true, "42"));
    assertFalse(this.accounts.link("alex", true, "43"));
    assertFalse(this.accounts.link("steve", true, "42"));
    assertTrue(this.accounts.link("alex", false, "alex@example.org"));
    assertFalse(this.accounts.link("steve", false, "alex@example.org"));
  }

  @Test
  void oneTimeAndExpiry() throws Exception {
    String value = this.tokens.issue("alex", Tokens.Purpose.VERIFY, "test");
    var ticket = this.tokens.peek(value);
    assertNotEquals(value, ticket.digest);
    assertNull(this.tokens.peek("bad"));
    ticket.expires = 0;
    assertFalse(this.tokens.consume(ticket));
    var other = this.tokens.peek(value);
    assertTrue(this.tokens.consume(other));
    assertFalse(this.tokens.consume(other));
    assertNull(this.tokens.peek(value));
  }

  @Test
  void revocationIsScoped() throws Exception {
    String reset = this.tokens.issue("alex", Tokens.Purpose.EMAIL_RESET, "a");
    String discord = this.tokens.issue("alex", Tokens.Purpose.DISCORD_RESET, "1");
    final String unsubscribe = this.tokens.issue("alex", Tokens.Purpose.UNSUBSCRIBE, "a");
    final String other = this.tokens.issue("other", Tokens.Purpose.EMAIL_RESET, "b");
    this.tokens.revokeRecovery("alex");
    assertNull(this.tokens.peek(reset));
    assertNull(this.tokens.peek(discord));
    assertNotNull(this.tokens.peek(unsubscribe));
    this.accounts.remove("alex");
    assertNull(this.tokens.peek(unsubscribe));
    assertNotNull(this.tokens.peek(other));
  }

  @Test
  void rejectsAddressListsAndHeaders() {
    assertTrue(Mailer.valid("a+b@example.org"));
    assertFalse(Mailer.valid("a@example.org,b@example.org"));
    assertFalse(Mailer.valid("a@example.org\r\nBcc: other@example.org"));
  }

  @Test
  void callbackNeedsBrowserCookie() throws Exception {
    try (Portal portal = new Portal("https://accounts.example.org", this.accounts, this.tokens, org.slf4j.LoggerFactory.getLogger("test"), 0)) {
      String state = this.tokens.issue("alex", Tokens.Purpose.OAUTH_RESET, null);
      String path = "http://127.0.0.1:" + portal.port() + "/discord/callback?state=" + state + "&code=test";
      var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(path)).build();
      var response = java.net.http.HttpClient.newHttpClient().send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
      assertTrue(response.body().contains("Solicitud no válida"));
      assertNotNull(this.tokens.peek(state));
      assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
    }
  }

  @Test
  void unsubscribeRequiresExplicitSameOriginPost() throws Exception {
    this.accounts.link("alex", false, "alex@example.org");
    this.accounts.subscribe("alex", true);
    try (Portal portal = new Portal("https://accounts.example.org", this.accounts, this.tokens, org.slf4j.LoggerFactory.getLogger("test"), 0)) {
      String token = this.tokens.issue("alex", Tokens.Purpose.UNSUBSCRIBE, "alex@example.org");
      String base = "http://127.0.0.1:" + portal.port();
      var client = java.net.http.HttpClient.newHttpClient();
      var get = java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + "/token?t=" + token)).build();
      assertTrue(client.send(get, java.net.http.HttpResponse.BodyHandlers.ofString()).body().contains("Cancelar suscripción"));
      var post = java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + "/ticket"))
          .POST(java.net.http.HttpRequest.BodyPublishers.ofString("t=" + token));
      client.send(post.build(), java.net.http.HttpResponse.BodyHandlers.discarding());
      assertTrue(this.accounts.find("alex").subscribed());
      client.send(post.header("Origin", "https://accounts.example.org").build(), java.net.http.HttpResponse.BodyHandlers.discarding());
      assertFalse(this.accounts.find("alex").subscribed());
      assertNull(this.tokens.peek(token));
    }
  }
}
