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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import net.elytrium.limboauth.socialaddon.MobileLinks.Owner;
import org.junit.jupiter.api.Test;

class MobileLinksTest {
  private long now;
  private final Owner owner = new Owner(UUID.randomUUID(), "123", ".alex");
  private final MobileLinks links = new MobileLinks(new Clock() {
    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return Instant.ofEpochMilli(MobileLinksTest.this.now);
    }
  });

  @Test
  void reconnectUsesIdentityAndApprovalCanOnlyBeConsumedOnce() {
    var request = this.links.start(this.owner);
    this.now = 450000;
    var reconnect = new Owner(this.owner.uuid(), "123", ".alex");
    assertSame(request, this.links.start(reconnect));
    var prompt = this.links.propose(request.code(), "77", "alex");
    assertNull(this.links.answer(prompt.nonce(), "88", true));
    assertSame(prompt, this.links.answer(prompt.nonce(), "77", true));
    assertNull(this.links.answer(prompt.nonce(), "77", true));
    assertNull(this.links.start(reconnect));
    assertFalse(this.links.consume(new Owner(this.owner.uuid(), "999", ".alex"), prompt));
    assertFalse(this.links.consume(new Owner(UUID.randomUUID(), "123", ".alex"), prompt));
    assertSame(prompt, this.links.pending(reconnect));
    assertTrue(this.links.consume(reconnect, prompt));
    assertFalse(this.links.consume(reconnect, prompt));
  }

  @Test
  void allStagesExpireAtOriginalDeadline() {
    var request = this.links.start(this.owner);
    var email = this.links.issueEmail(this.owner, "a@example.org");
    this.now = 599999;
    var prompt = this.links.propose(request.code(), "42", "alex");
    assertNotNull(this.links.answer(prompt.nonce(), "42", true));
    assertSame(email, this.links.email(this.owner));
    this.now = 600000;
    assertFalse(this.links.consume(this.owner, prompt));
    assertFalse(this.links.verify(this.owner, email, email.code()));
    this.links.cleanup();
    assertNull(this.links.pending(this.owner));
    assertEquals(1200000, this.links.start(this.owner).expires());
  }

  @Test
  void noLateDiscordConfirmationOrReuseAfterCancellation() {
    var request = this.links.start(this.owner);
    var prompt = this.links.propose(request.code(), "77", "alex");
    this.links.drop(request);
    assertNull(this.links.answer(prompt.nonce(), "77", true));
    var fresh = this.links.start(this.owner);
    var other = this.links.propose(fresh.code(), "78", "other");
    this.now = 600000;
    assertNull(this.links.answer(other.nonce(), "78", true));
    assertNull(this.links.propose(fresh.code(), "79", "other"));
  }

  @Test
  void emailAttemptsAreLimitedAndBoundToTheOwner() {
    var email = this.links.issueEmail(this.owner, "a@example.org");
    assertFalse(this.links.verify(new Owner(UUID.randomUUID(), "456", ".alex"), email, email.code()));
    for (int i = 0; i < 5; i++) {
      assertFalse(this.links.verify(this.owner, this.links.email(this.owner), "wrong"));
    }
    assertNull(this.links.email(this.owner));
    var next = this.links.issueEmail(this.owner, "a@example.org");
    assertTrue(this.links.verify(this.owner, next, next.code()));
    assertFalse(this.links.verify(this.owner, next, next.code()));
  }
}
